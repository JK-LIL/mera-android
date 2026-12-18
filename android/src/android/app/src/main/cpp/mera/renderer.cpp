// SPDX-License-Identifier: GPL-3.0-or-later
#include "renderer.hpp"
#include "model_generated.hpp"
#include "simulation.hpp"

#include <GLES3/gl3.h>
#include <algorithm>
#include <array>
#include <cmath>
#include <cstring>
#include <iterator>
#include <vector>
#ifdef __ANDROID__
#include <android/log.h>
#else
#include <cstdio>
#endif

namespace mera {
void Camera::fit(int w, int h) {
    width = w;
    height = h;
    if (w <= 0 || h <= 0) return;
    float left = model::bounds[0].x, top = model::bounds[0].y, right = left, bottom = top;
    for (const auto& b : model::bounds) {
        left = std::min(left, b.x);
        top = std::min(top, b.y);
        right = std::max(right, b.x + b.w);
        bottom = std::max(bottom, b.y + b.h);
    }
    const auto contain = [&](float extra) {
        scale = 0.94f * std::min(w / (right - left), h / (bottom - top + extra));
        tx = (w - (left + right) * scale) * 0.5f;
        ty = (h - (top + bottom + extra) * scale) * 0.5f;
    };
    contain(0);
    // Match the WebGL camera, including space for the paw at full extension.
    if (h - (ty + bottom * scale) < 70 * scale) contain(70);
}

std::pair<float,float> Camera::world(float x, float y, const Pose& pose) const {
    const auto axis = [&](float px, float offset, float pivot) {
        return pivot + ((px - offset) / scale - pivot) / pose.breathScale;
    };
    return {axis(x, tx, pose.pivotX), axis(y, ty, pose.pivotY)};
}

namespace {
using model::Frame;
using model::Rect;
using Affine = std::array<float, 6>;
constexpr Affine identity{1,0,0,1,0,0};
constexpr int textureCount = std::size(model::textures);
constexpr bool textureLayoutValid() {
    for (int i = 0; i < model::PartCount; ++i) {
        const int index = model::layers[i].texture;
        if (i >= model::Face && i <= model::EyesClosed) {
            if (index != -1) return false;
        } else if (index < 0 || index >= textureCount || model::textures[index].atlas) return false;
    }
    const auto trackValid = [](const auto& frames) {
        for (const auto& f : frames) {
            if (f.texture < 0 || f.texture >= textureCount || !model::textures[f.texture].atlas) return false;
            if (f.bounds.w <= 0 || f.bounds.h <= 0) return false;
        }
        return true;
    };
    return trackValid(model::faceFrames) && trackValid(model::eyeFrames) && trackValid(model::blushFrames);
}
static_assert(textureLayoutValid(), "Generated texture table does not match the renderer");

constexpr char vertexSource[] = R"(#version 300 es
layout(location=0) in vec2 position;
layout(location=1) in vec2 rest;
uniform vec4 camera;
uniform vec4 affine;
uniform vec2 translation;
uniform vec4 quad;
out highp vec2 local;
void main() {
    local = rest * quad.zw + quad.xy;
    vec2 p = mat2(affine) * (position * quad.zw + quad.xy) + translation;
    gl_Position = vec4(p * camera.xy + camera.zw, 0.0, 1.0);
})";
// Premultiplied colors are blended in a single pass per expression track. The
// four samples can live on different pages with different world-space extents.
constexpr char fragmentSource[] = R"(#version 300 es
precision highp float;
in highp vec2 local;
out vec4 color;
uniform int count;
uniform vec4 bounds[4];
uniform vec4 uv[4];
uniform vec4 weights;
uniform sampler2D page0, page1, page2, page3;
vec4 sampleFrame(sampler2D page, vec4 b, vec4 r) {
    vec2 t = (local - b.xy) * b.zw;
    vec4 value = texture(page, r.xy + clamp(t, 0.0, 1.0) * r.zw);
    return all(greaterThanEqual(t, vec2(0.0))) && all(lessThanEqual(t, vec2(1.0))) ? value : vec4(0.0);
}
void main() {
    color = sampleFrame(page0, bounds[0], uv[0]) * weights.x;
    if (count > 1) color += sampleFrame(page1, bounds[1], uv[1]) * weights.y;
    if (count > 2) color += sampleFrame(page2, bounds[2], uv[2]) * weights.z;
    if (count > 3) color += sampleFrame(page3, bounds[3], uv[3]) * weights.w;
})";

void logError(const char* message) {
#ifdef __ANDROID__
    __android_log_print(ANDROID_LOG_ERROR, "MeraEngine", "%s", message);
#else
    std::fprintf(stderr, "MeraEngine: %s\n", message);
#endif
}

GLuint compile(GLenum type, const char* source) {
    const GLuint shader = glCreateShader(type);
    if (!shader) return 0;
    glShaderSource(shader, 1, &source, nullptr);
    glCompileShader(shader);
    GLint ok = 0;
    glGetShaderiv(shader, GL_COMPILE_STATUS, &ok);
    if (ok) return shader;
    char message[1024]{};
    glGetShaderInfoLog(shader, sizeof(message), nullptr, message);
    logError(message);
    glDeleteShader(shader);
    return 0;
}

struct Geometry {
    GLuint vao = 0, buffers[3]{};
    GLsizei elements = 0;
    std::vector<float> uploaded;

    bool init(int cols, int rows, const float* rest, bool dynamic) {
        const int n = (cols + 1) * (rows + 1);
        if (n > 65535 || !rest || cols <= 0 || rows <= 0) return false;
        std::vector<GLushort> indices;
        indices.reserve(6 * cols * rows);
        for (int row = 0; row < rows; ++row) {
            for (int col = 0; col < cols; ++col) {
                int a = row * (cols + 1) + col, b = a + cols + 1;
                for (int i : {a, a+1, b, a+1, b+1, b}) indices.push_back(i);
            }
        }
        glGenVertexArrays(1, &vao);
        glBindVertexArray(vao);
        glGenBuffers(3, buffers);
        for (int i = 0; i < 2; ++i) {
            glBindBuffer(GL_ARRAY_BUFFER, buffers[i]);
            glBufferData(GL_ARRAY_BUFFER, 2 * n * sizeof(float), rest,
                         dynamic && i == 0 ? GL_DYNAMIC_DRAW : GL_STATIC_DRAW);
            glVertexAttribPointer(i, 2, GL_FLOAT, GL_FALSE, 0, nullptr);
            glEnableVertexAttribArray(i);
        }
        if (dynamic) uploaded.assign(rest, rest + n * 2);
        glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, buffers[2]);
        glBufferData(GL_ELEMENT_ARRAY_BUFFER, indices.size() * sizeof(GLushort), indices.data(), GL_STATIC_DRAW);
        elements = static_cast<GLsizei>(indices.size());
        glBindVertexArray(0);
        return vao && glGetError() == GL_NO_ERROR;
    }
    void update(const std::vector<float>& positions) {
        const size_t bytes = uploaded.size() * sizeof(float);
        if (std::memcmp(positions.data(), uploaded.data(), bytes) == 0) return;
        std::memcpy(uploaded.data(), positions.data(), bytes);
        glBindBuffer(GL_ARRAY_BUFFER, buffers[0]);
        glBufferSubData(GL_ARRAY_BUFFER, 0, bytes, uploaded.data());
    }
    ~Geometry() {
        if (vao) glDeleteVertexArrays(1, &vao);
        if (buffers[0]) glDeleteBuffers(3, buffers);
    }
};

float smooth(float t) {
    t = std::clamp(t, 0.f, 1.f);
    return t * t * (3 - 2 * t);
}
struct Interval { int i; float t; };
template<size_t N> Interval interval(const float (&axis)[N], float value) {
    const auto* hi = std::upper_bound(axis, axis + N, value);
    if (hi == axis) return {0,0};
    if (hi == axis + N) return {int(N)-1,0};
    return {int(hi - axis) - 1, (value - hi[-1]) / (hi[0] - hi[-1])};
}

struct Selection {
    const Frame* frames[4]{};
    float weights[4]{};
    int count = 0;
    void add(const Frame& f, float weight) {
        if (weight <= 0) return;
        for (int i = 0; i < count; ++i) {
            const auto& old = *frames[i];
            if (old.texture == f.texture && old.rect.x == f.rect.x && old.rect.y == f.rect.y) {
                weights[i] += weight;
                return;
            }
        }
        frames[count] = &f;
        weights[count++] = weight;
    }
};

// The same tetrahedral interpolation as lab/js/gpu-expression.js. Never form a
// reference past the end of an axis when a zero-weight corner is out of range.
Selection expression(int part, const Pose& pose) {
    Selection s;
    if (part == model::FacePout) {
        const float blush = std::clamp(pose.pawBlush, 0.f, 1.f);
        const float marks = std::clamp(pose.pawShyMarks, 0.f, 1.f);
        s.add(model::blushFrames[0], blush * (1 - marks));
        s.add(model::blushFrames[1], blush * marks);
        return s;
    }
    const auto face = interval(model::faceAxis, smooth(pose.poutFace));
    if (part == model::Face) {
        s.add(model::faceFrames[face.i], 1 - face.t);
        if (face.t > 0) s.add(model::faceFrames[face.i + 1], face.t);
        return s;
    }
    const float fast = std::clamp(pose.eyes, 0.f, 1.f), tail = smooth(pose.poutBlink);
    const float closed = std::max(fast, tail), maximum = smooth(closed / 0.4f);
    const auto closure = interval(model::closureAxis, closed);
    const auto drop = interval(model::dropAxis, maximum > 0 ? smooth((tail - fast) / 0.4f) / maximum : 0.f);
    constexpr int faces = std::size(model::faceAxis), stride = faces * std::size(model::closureAxis);
    static_assert(std::size(model::eyeFrames) == stride * std::size(model::dropAxis));
    static_assert(std::size(model::faceFrames) == faces);
    int index = face.i + closure.i * faces + drop.i * stride;
    struct Corner { float weight; int delta; };
    Corner c[] = {{face.t, 1}, {closure.t, faces}, {drop.t, stride}};
    if (c[0].weight < c[1].weight) std::swap(c[0], c[1]);
    if (c[1].weight < c[2].weight) std::swap(c[1], c[2]);
    if (c[0].weight < c[1].weight) std::swap(c[0], c[1]);
    float prev = 1;
    for (const auto& corner : c) {
        s.add(model::eyeFrames[index], prev - corner.weight);
        if (corner.weight <= 0) return s;
        index += corner.delta;
        prev = corner.weight;
    }
    s.add(model::eyeFrames[index], prev);
    return s;
}
} // namespace

struct Renderer::State {
    Geometry unit, meshes[model::PartCount];
    GLuint program = 0, textures[textureCount]{};
    int uploaded = 0;
    GLint camera = -1, affine = -1, translation = -1, quad = -1;
    GLint count = -1, bounds = -1, uv = -1, weights = -1;
    bool firstDraw = true;

    ~State() {
        if (program) glDeleteProgram(program);
        if (uploaded > 0) glDeleteTextures(textureCount, textures);
    }
    bool setup() {
        const auto vs = compile(GL_VERTEX_SHADER, vertexSource);
        if (!vs) return false;
        const auto fs = compile(GL_FRAGMENT_SHADER, fragmentSource);
        if (!fs) {
            glDeleteShader(vs);
            return false;
        }
        program = glCreateProgram();
        glAttachShader(program, vs);
        glAttachShader(program, fs);
        glLinkProgram(program);
        glDeleteShader(vs);
        glDeleteShader(fs);
        GLint ok = 0;
        glGetProgramiv(program, GL_LINK_STATUS, &ok);
        if (!ok) {
            char message[1024]{};
            glGetProgramInfoLog(program, sizeof(message), nullptr, message);
            logError(message);
            return false;
        }
        glUseProgram(program);
        camera = glGetUniformLocation(program, "camera");
        affine = glGetUniformLocation(program, "affine");
        translation = glGetUniformLocation(program, "translation");
        quad = glGetUniformLocation(program, "quad");
        count = glGetUniformLocation(program, "count");
        weights = glGetUniformLocation(program, "weights");
        bounds = glGetUniformLocation(program, "bounds[0]");
        uv = glGetUniformLocation(program, "uv[0]");
        if (std::min({camera, affine, translation, quad, count, weights, bounds, uv}) < 0) return false;
        int index = 0;
        for (auto name : {"page0", "page1", "page2", "page3"}) {
            const auto location = glGetUniformLocation(program, name);
            if (location < 0) return false;
            glUniform1i(location, index++);
        }
        glDisable(GL_DEPTH_TEST);
        glDisable(GL_CULL_FACE);
        glEnable(GL_BLEND);
        glBlendFunc(GL_ONE, GL_ONE_MINUS_SRC_ALPHA);
        glClearColor(0,0,0,0);
        constexpr float corners[] = {0,0, 1,0, 0,1, 1,1};
        return unit.init(1, 1, corners, false);
    }
    void paint(const Selection& s, const Affine& transform, const Geometry* mesh) const {
        float extents[16], coords[16];
        float x = s.frames[0]->bounds.x, y = s.frames[0]->bounds.y, right = x, bottom = y;
        for (int i = 0; i < s.count; ++i) {
            const auto& f = *s.frames[i];
            const auto& image = model::textures[f.texture];
            const auto& b = f.bounds;
            x = std::min(x, b.x);
            y = std::min(y, b.y);
            right = std::max(right, b.x + b.w);
            bottom = std::max(bottom, b.y + b.h);
            const int k = i * 4;
            extents[k] = b.x;
            extents[k+1] = b.y;
            extents[k+2] = 1.f / b.w;
            extents[k+3] = 1.f / b.h;
            coords[k] = f.rect.x / image.width;
            coords[k+1] = f.rect.y / image.height;
            coords[k+2] = f.rect.w / image.width;
            coords[k+3] = f.rect.h / image.height;
            glActiveTexture(GL_TEXTURE0 + i);
            glBindTexture(GL_TEXTURE_2D, textures[f.texture]);
        }
        const auto& g = mesh ? *mesh : unit;
        if (mesh) glUniform4f(quad, 0, 0, 1, 1);
        else glUniform4f(quad, x, y, right-x, bottom-y);
        glUniform4fv(affine, 1, transform.data());
        glUniform2fv(translation, 1, transform.data() + 4);
        glUniform1i(count, s.count);
        glUniform4fv(weights, 1, s.weights);
        glUniform4fv(bounds, s.count, extents);
        glUniform4fv(uv, s.count, coords);
        glBindVertexArray(g.vao);
        glDrawElements(GL_TRIANGLES, g.elements, GL_UNSIGNED_SHORT, nullptr);
    }
};

Renderer::Renderer() : state_(std::make_unique<State>()) {}
Renderer::~Renderer() = default;

bool Renderer::init(const Simulation& sim) {
    auto& gl = *state_;
    if (gl.program || !gl.setup()) return false;
    for (int part = 0; part < model::PartCount; ++part) {
        if (model::layers[part].texture < 0 || part == model::Shadow) continue;
        const auto& mesh = sim.mesh(part);
        if (mesh.rest.size() != size_t(2 * (mesh.cols + 1) * (mesh.rows + 1)) ||
            !gl.meshes[part].init(mesh.cols, mesh.rows, mesh.rest.data(), true)) return false;
    }
    return true;
}

bool Renderer::upload(int index, int width, int height, int stride, const void* pixels) {
    auto& gl = *state_;
    if (!gl.program || !pixels || index < 0 || index >= textureCount || gl.textures[index]) return false;
    const auto& asset = model::textures[index];
    if (width != asset.width || height != asset.height || stride < width * 4 || stride % 4 != 0) return false;
    GLuint name = 0;
    glGenTextures(1, &name);
    if (!name) return false;
    glActiveTexture(GL_TEXTURE0);
    glBindTexture(GL_TEXTURE_2D, name);
    glPixelStorei(GL_UNPACK_ROW_LENGTH, stride / 4);
    glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, width, height, 0, GL_RGBA, GL_UNSIGNED_BYTE, pixels);
    glPixelStorei(GL_UNPACK_ROW_LENGTH, 0);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
    // Mipmapping an atlas as one bitmap would leak adjacent expressions.
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, asset.atlas ? GL_LINEAR : GL_LINEAR_MIPMAP_LINEAR);
    if (!asset.atlas) glGenerateMipmap(GL_TEXTURE_2D);
    if (glGetError() != GL_NO_ERROR) {
        glDeleteTextures(1, &name);
        return false;
    }
    gl.textures[index] = name;
    ++gl.uploaded;
    return true;
}

int Renderer::draw(const Simulation& sim, const Camera& cam) {
    auto& gl = *state_;
    if (gl.uploaded != textureCount || cam.width <= 0 || cam.height <= 0) return 0;
    const auto pose = sim.pose();
    const auto scale = cam.scale * pose.breathScale;
    const auto dx = cam.tx + (cam.scale - scale) * pose.pivotX;
    const auto dy = cam.ty + (cam.scale - scale) * pose.pivotY;
    glViewport(0, 0, cam.width, cam.height);
    glClear(GL_COLOR_BUFFER_BIT);
    glUseProgram(gl.program);
    glUniform4f(gl.camera, 2 * scale / cam.width, -2 * scale / cam.height,
                2 * dx / cam.width - 1, 1 - 2 * dy / cam.height);
    int calls = 0;
    for (int part = 0; part < model::PartCount; ++part) {
        if (part == model::EyesPout || part == model::EyesClosed) continue;
        if (part == model::Face || part == model::FacePout || part == model::EyesOpen) {
            auto track = expression(part, pose);
            if (!track.count) continue;
            gl.paint(track, pose.affine, nullptr);
        } else {
            auto& geometry = gl.meshes[part];
            if (geometry.vao) {
                const auto& mesh = sim.mesh(part);
                if (mesh.positions.size() != geometry.uploaded.size()) return 0;
                geometry.update(mesh.positions);
            }
            Selection layer;
            layer.add(model::layers[part], 1);
            gl.paint(layer, identity, geometry.vao ? &geometry : nullptr);
        }
        ++calls;
    }
    glBindVertexArray(0);
    if (gl.firstDraw) {
        gl.firstDraw = false;
        if (glGetError() != GL_NO_ERROR) return 0;
    }
    return calls;
}
} // namespace mera
