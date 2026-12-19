// SPDX-License-Identifier: GPL-3.0-or-later
// Offscreen acceptance harness for the native Mera renderer.
//
// Builds a real EGL pbuffer + OpenGL ES 3 context, uploads all 15 production
// textures, drives the C++ simulation with the same CSS-pixel touch script as
// the web reference, and writes straight-alpha PNGs plus machine-checkable
// state. The web counterpart (web-reference.cjs) consumes the event/capture log
// emitted here, so both implementations receive identical input.
//
// The host in this repository is Mesa llvmpipe (software), not the Android
// Adreno GPU. The renderer string is recorded in the log and never reported as
// device performance.
//
// Build: use scripts/mera/run-native-qa.py (authoritative). The independent
// translation unit list is native-egl-qa.cpp + simulation.cpp + camera.cpp +
// renderer.cpp, linked against EGL, GLESv2, libwebp and zlib. Camera now lives
// in camera.cpp; an older command that omitted camera.cpp is out of date.

#include "renderer.hpp"
#include "simulation.hpp"
#include "model_generated.hpp"

#include <EGL/egl.h>
#include <EGL/eglext.h>
#include <GLES3/gl3.h>
#include <webp/decode.h>
#include <zlib.h>

#include <algorithm>
#include <array>
#include <cerrno>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <filesystem>
#include <fstream>
#include <iomanip>
#include <iostream>
#include <iterator>
#include <locale>
#include <map>
#include <optional>
#include <sstream>
#include <stdexcept>
#include <string>
#include <utility>
#include <vector>

namespace {

// ANGLE's platform extension values are not present in Khronos' eglext.h.
// They are kept here so the same harness can use a build with exported ANGLE
// libraries when one is available.
#ifndef EGL_PLATFORM_ANGLE_ANGLE
#define EGL_PLATFORM_ANGLE_ANGLE 0x3200
#endif
#ifndef EGL_PLATFORM_ANGLE_TYPE_ANGLE
#define EGL_PLATFORM_ANGLE_TYPE_ANGLE 0x3201
#endif
#ifndef EGL_PLATFORM_ANGLE_TYPE_VULKAN_ANGLE
#define EGL_PLATFORM_ANGLE_TYPE_VULKAN_ANGLE 0x3450
#endif
#ifndef EGL_PLATFORM_ANGLE_DEVICE_TYPE_ANGLE
#define EGL_PLATFORM_ANGLE_DEVICE_TYPE_ANGLE 0x3209
#endif
#ifndef EGL_PLATFORM_ANGLE_DEVICE_TYPE_SWIFTSHADER_ANGLE
#define EGL_PLATFORM_ANGLE_DEVICE_TYPE_SWIFTSHADER_ANGLE 0x3487
#endif
#ifndef EGL_PLATFORM_SURFACELESS_MESA
#define EGL_PLATFORM_SURFACELESS_MESA 0x31DD
#endif

constexpr int kCssWidth = 384;
constexpr int kCssHeight = 639;
// The Android host and this harness pass the effective density used for the
// draw buffer. 768 CSS-pixel backing at 384 CSS px = 2.0 effective DPR.
// The Playwright context uses deviceScaleFactor 2.8125; the page caps its own
// canvas DPR at 2, which is why its drawing buffer is also 768x1278.
constexpr int kDefaultWidth = 768;
constexpr int kDefaultHeight = 1278;
constexpr float kEffectiveDpr = 2.0f;
constexpr float kDeviceScaleFactor = 2.8125f;

std::string jsonQuote(const std::string& value) {
    std::ostringstream out;
    out << '"';
    for (unsigned char c : value) {
        switch (c) {
            case '"': out << "\\\""; break;
            case '\\': out << "\\\\"; break;
            case '\n': out << "\\n"; break;
            case '\r': out << "\\r"; break;
            case '\t': out << "\\t"; break;
            default:
                if (c < 0x20) {
                    out << "\\u" << std::hex << std::setw(4) << std::setfill('0') << int(c)
                        << std::dec << std::setfill(' ');
                } else {
                    out << char(c);
                }
        }
    }
    out << '"';
    return out.str();
}

std::string number(float value, int precision = 6) {
    if (!std::isfinite(value)) return "null";
    std::ostringstream out;
    out.imbue(std::locale::classic());
    out << std::fixed << std::setprecision(precision) << value;
    return out.str();
}

struct Event {
    int frame = 0;
    int action = 0; // 0 down, 1 up, 2 move, 3 cancel
    float cssX = 0.0f;
    float cssY = 0.0f;
};

struct Capture {
    std::string name;
    int frame = 0;
};

struct Scenario {
    std::string name;
    int frames = 0;
    std::vector<Event> events;
    std::vector<Capture> captures;
};

struct TextureData {
    int width = 0;
    int height = 0;
    std::vector<uint8_t> rgba;
};

struct GlContext {
    EGLDisplay display = EGL_NO_DISPLAY;
    EGLContext context = EGL_NO_CONTEXT;
    EGLSurface surface = EGL_NO_SURFACE;
    int width = 0;
    int height = 0;
    std::string eglVendor;
    std::string eglVersion;
    std::string glVendor;
    std::string glRenderer;
    std::string glVersion;
    std::string backend;

    ~GlContext() {
        if (display != EGL_NO_DISPLAY) {
            eglMakeCurrent(display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
            if (context != EGL_NO_CONTEXT) eglDestroyContext(display, context);
            if (surface != EGL_NO_SURFACE) eglDestroySurface(display, surface);
            eglTerminate(display);
        }
    }
};

std::string requireExtension(const char* extensions, const char* name) {
    if (!extensions) return "";
    const std::string all(extensions);
    const std::string token(name);
    size_t at = 0;
    while ((at = all.find(token, at)) != std::string::npos) {
        const bool left = at == 0 || all[at - 1] == ' ';
        const size_t end = at + token.size();
        const bool right = end == all.size() || all[end] == ' ';
        if (left && right) return token;
        at = end;
    }
    return "";
}

GlContext makeGlContext(int width, int height) {
    GlContext gl;
    gl.width = width;
    gl.height = height;
    auto getPlatformDisplay = reinterpret_cast<PFNEGLGETPLATFORMDISPLAYEXTPROC>(
        eglGetProcAddress("eglGetPlatformDisplayEXT"));
    const char* clientExtensions = eglQueryString(EGL_NO_DISPLAY, EGL_EXTENSIONS);
    std::string failure;
    auto tryDisplay = [&](EGLDisplay display, const char* label) {
        if (display == EGL_NO_DISPLAY) {
            failure += std::string(label) + ": no display; ";
            return false;
        }
        EGLint major = 0, minor = 0;
        if (!eglInitialize(display, &major, &minor)) {
            failure += std::string(label) + ": eglInitialize failed; ";
            return false;
        }
        EGLint configAttributes[] = {
            EGL_SURFACE_TYPE, EGL_PBUFFER_BIT,
            EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT,
            EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8,
            EGL_NONE
        };
        EGLConfig config = nullptr;
        EGLint count = 0;
        if (!eglChooseConfig(display, configAttributes, &config, 1, &count) || count < 1) {
            failure += std::string(label) + ": no RGBA8 ES3 pbuffer config; ";
            eglTerminate(display);
            return false;
        }
        const EGLint surfaceAttributes[] = {EGL_WIDTH, width, EGL_HEIGHT, height, EGL_NONE};
        EGLSurface surface = eglCreatePbufferSurface(display, config, surfaceAttributes);
        if (surface == EGL_NO_SURFACE) {
            failure += std::string(label) + ": eglCreatePbufferSurface failed; ";
            eglTerminate(display);
            return false;
        }
        const EGLint contextAttributes[] = {
            EGL_CONTEXT_MAJOR_VERSION, 3, EGL_CONTEXT_MINOR_VERSION, 0, EGL_NONE
        };
        EGLContext context = eglCreateContext(display, config, EGL_NO_CONTEXT, contextAttributes);
        if (context == EGL_NO_CONTEXT) {
            failure += std::string(label) + ": eglCreateContext failed; ";
            eglDestroySurface(display, surface);
            eglTerminate(display);
            return false;
        }
        if (!eglMakeCurrent(display, surface, surface, context)) {
            failure += std::string(label) + ": eglMakeCurrent failed; ";
            eglDestroyContext(display, context);
            eglDestroySurface(display, surface);
            eglTerminate(display);
            return false;
        }
        gl.display = display;
        gl.surface = surface;
        gl.context = context;
        gl.backend = label;
        gl.eglVendor = eglQueryString(display, EGL_VENDOR) ? eglQueryString(display, EGL_VENDOR) : "";
        gl.eglVersion = eglQueryString(display, EGL_VERSION) ? eglQueryString(display, EGL_VERSION) : "";
        gl.glVendor = reinterpret_cast<const char*>(glGetString(GL_VENDOR))
            ? reinterpret_cast<const char*>(glGetString(GL_VENDOR)) : "";
        gl.glRenderer = reinterpret_cast<const char*>(glGetString(GL_RENDERER))
            ? reinterpret_cast<const char*>(glGetString(GL_RENDERER)) : "";
        gl.glVersion = reinterpret_cast<const char*>(glGetString(GL_VERSION))
            ? reinterpret_cast<const char*>(glGetString(GL_VERSION)) : "";
        return true;
    };

    // The deliberately prepared dependency set in this container is Mesa
    // llvmpipe. Prefer its surfaceless display. A real ANGLE export (if one is
    // supplied) gets a Vulkan/SwiftShader device attempt next.
    if (getPlatformDisplay && requireExtension(clientExtensions, "EGL_MESA_platform_surfaceless").size()) {
        if (tryDisplay(getPlatformDisplay(EGL_PLATFORM_SURFACELESS_MESA, EGL_DEFAULT_DISPLAY, nullptr),
                       "Mesa surfaceless")) return gl;
    }
    if (getPlatformDisplay && requireExtension(clientExtensions, "EGL_ANGLE_platform_angle").size()) {
        const EGLint attributes[] = {
            EGL_PLATFORM_ANGLE_TYPE_ANGLE, EGL_PLATFORM_ANGLE_TYPE_VULKAN_ANGLE,
            EGL_PLATFORM_ANGLE_DEVICE_TYPE_ANGLE, EGL_PLATFORM_ANGLE_DEVICE_TYPE_SWIFTSHADER_ANGLE,
            EGL_NONE
        };
        if (tryDisplay(getPlatformDisplay(EGL_PLATFORM_ANGLE_ANGLE, EGL_DEFAULT_DISPLAY, attributes),
                       "ANGLE Vulkan SwiftShader")) return gl;
    }
    if (tryDisplay(eglGetDisplay(EGL_DEFAULT_DISPLAY), "default EGL display")) return gl;
    throw std::runtime_error("No usable EGL display/context: " + failure);
}

void be32(std::vector<uint8_t>& out, uint32_t value) {
    out.push_back(uint8_t(value >> 24));
    out.push_back(uint8_t(value >> 16));
    out.push_back(uint8_t(value >> 8));
    out.push_back(uint8_t(value));
}

void pngChunk(std::vector<uint8_t>& out, const char type[4], const uint8_t* data, size_t size) {
    be32(out, uint32_t(size));
    const size_t header = out.size();
    out.insert(out.end(), type, type + 4);
    if (size) out.insert(out.end(), data, data + size);
    const uint32_t checksum = uint32_t(crc32(0L, out.data() + header, uInt(4 + size)));
    be32(out, checksum);
}

std::vector<uint8_t> encodePng(int width, int height, const std::vector<uint8_t>& premultiplied) {
    if (premultiplied.size() != size_t(width) * size_t(height) * 4)
        throw std::runtime_error("PNG source has the wrong size");
    std::vector<uint8_t> rows;
    rows.reserve((size_t(width) * 4 + 1) * size_t(height));
    for (int y = 0; y < height; ++y) {
        rows.push_back(0); // filter: None
        const uint8_t* row = premultiplied.data() + size_t(y) * size_t(width) * 4;
        for (int x = 0; x < width; ++x) {
            const uint8_t* p = row + size_t(x) * 4;
            const int alpha = p[3];
            for (int c = 0; c < 3; ++c) {
                rows.push_back(alpha == 0 ? 0 : uint8_t(std::min(255, (int(p[c]) * 255 + alpha / 2) / alpha)));
            }
            rows.push_back(uint8_t(alpha));
        }
    }
    uLongf bound = compressBound(uLong(rows.size()));
    std::vector<uint8_t> compressed(bound);
    if (compress2(compressed.data(), &bound, rows.data(), uLong(rows.size()), Z_BEST_SPEED) != Z_OK)
        throw std::runtime_error("zlib compression failed");
    compressed.resize(bound);

    std::vector<uint8_t> png;
    const uint8_t signature[] = {137, 80, 78, 71, 13, 10, 26, 10};
    png.insert(png.end(), std::begin(signature), std::end(signature));
    std::vector<uint8_t> header;
    be32(header, uint32_t(width));
    be32(header, uint32_t(height));
    header.insert(header.end(), {8, 6, 0, 0, 0});
    pngChunk(png, "IHDR", header.data(), header.size());
    pngChunk(png, "IDAT", compressed.data(), compressed.size());
    pngChunk(png, "IEND", nullptr, 0);
    return png;
}

void writeFile(const std::filesystem::path& path, const void* data, size_t size) {
    std::ofstream out(path, std::ios::binary);
    if (!out) throw std::runtime_error("Cannot write " + path.string());
    out.write(reinterpret_cast<const char*>(data), std::streamsize(size));
    if (!out) throw std::runtime_error("Short write to " + path.string());
}

TextureData loadTexture(const std::filesystem::path& path) {
    std::ifstream in(path, std::ios::binary);
    if (!in) throw std::runtime_error("Cannot read texture " + path.string());
    std::vector<uint8_t> encoded((std::istreambuf_iterator<char>(in)), std::istreambuf_iterator<char>());
    int width = 0, height = 0;
    if (!WebPGetInfo(encoded.data(), encoded.size(), &width, &height) || width <= 0 || height <= 0)
        throw std::runtime_error("Invalid WebP " + path.string());
    uint8_t* decoded = WebPDecodeRGBA(encoded.data(), encoded.size(), &width, &height);
    if (!decoded) throw std::runtime_error("Cannot decode WebP " + path.string());
    TextureData result;
    result.width = width;
    result.height = height;
    result.rgba.assign(decoded, decoded + size_t(width) * size_t(height) * 4);
    WebPFree(decoded);
    // WebGL's UNPACK_PREMULTIPLY_ALPHA true and the JNI contract both supply
    // straight-alpha assets that are premultiplied before glTexImage2D.
    for (size_t i = 0; i < result.rgba.size(); i += 4) {
        const int alpha = result.rgba[i + 3];
        for (int c = 0; c < 3; ++c) {
            result.rgba[i + c] = alpha == 0
                ? 0 : uint8_t((int(result.rgba[i + c]) * alpha + 127) / 255);
        }
    }
    return result;
}

void configureSimulation(mera::Simulation& sim, const mera::Camera& camera, int width) {
    sim.setWorldPerCss(1280.0f * kEffectiveDpr / float(width));
    sim.setViewport(-camera.tx / camera.scale, -camera.ty / camera.scale,
                    (float(width) - camera.tx) / camera.scale,
                    (float(camera.height) - camera.ty) / camera.scale,
                    kEffectiveDpr / camera.scale);
}

std::array<float, 2> cssOfWorld(const mera::Camera& camera, float worldX, float worldY) {
    const float px = camera.tx + worldX * camera.scale;
    const float py = camera.ty + worldY * camera.scale;
    return {px * float(kCssWidth) / float(camera.width),
            py * float(kCssHeight) / float(camera.height)};
}

std::vector<Scenario> makeScenarios(const mera::Camera& camera) {
    std::vector<Scenario> scenarios;
    const auto head = cssOfWorld(camera, 380.0f, 300.0f);
    const auto paw = cssOfWorld(camera, 269.0f, 750.0f);
    const auto tail = cssOfWorld(camera, 790.0f, 493.0f);
    auto addDown = [](Scenario& s, int frame, float x, float y) {
        s.events.push_back({frame, 0, x, y});
    };
    auto addMove = [](Scenario& s, int frame, float x, float y) {
        s.events.push_back({frame, 2, x, y});
    };
    auto addUp = [](Scenario& s, int frame, float x, float y) {
        s.events.push_back({frame, 1, x, y});
    };

    {
        Scenario s;
        s.name = "idle";
        s.frames = 61;
        s.captures = {{"idle_initial", 0}, {"idle_breath", 40}};
        scenarios.push_back(std::move(s));
    }
    {
        Scenario s;
        s.name = "head";
        s.frames = 150;
        addDown(s, 0, head[0], head[1]);
        // Slow drag (~33 CSS px/s): remains below the 500 CSS px/s fast-pet
        // threshold even with timer jitter, so the reference exercises mesh
        // deformation rather than the expression shortcut.
        for (int i = 1; i <= 30; ++i) {
            const float t = float(i) / 30.0f;
            addMove(s, 8 + i, head[0] + 28.0f * t, head[1] + 12.0f * t);
        }
        addUp(s, 40, head[0] + 28.0f, head[1] + 12.0f);
        s.captures = {{"head_pressed", 8}, {"head_dragged", 38}, {"head_released", 90}, {"head_settled", 149}};
        scenarios.push_back(std::move(s));
    }
    {
        Scenario s;
        s.name = "fast";
        s.frames = 90;
        addDown(s, 0, head[0], head[1]);
        for (int frame = 1; frame <= 24; ++frame) {
            const float phase = float(frame - 1) * 2.0f * 3.14159265358979323846f / 12.0f;
            addMove(s, frame, head[0] + 34.0f * std::sin(phase), head[1]);
        }
        addUp(s, 26, head[0], head[1]);
        s.captures = {{"fast_rub", 24}, {"fast_after", 36}, {"fast_settled", 89}};
        scenarios.push_back(std::move(s));
    }
    {
        Scenario s;
        s.name = "paw_pet";
        s.frames = 96;
        addDown(s, 0, paw[0], paw[1]);
        for (int i = 1; i <= 30; ++i) {
            const float t = float(i) / 30.0f;
            addMove(s, 4 + i, paw[0] + 8.0f * std::sin(t * 3.14159265358979323846f * 4.0f),
                    paw[1] + 5.0f * std::sin(t * 3.14159265358979323846f * 2.0f));
        }
        addUp(s, 42, paw[0], paw[1]);
        s.captures = {{"paw_pet_shy", 33}, {"paw_pet_settled", 95}};
        scenarios.push_back(std::move(s));
    }
    {
        Scenario s;
        s.name = "paw_pull";
        s.frames = 134;
        addDown(s, 0, paw[0], paw[1]);
        for (int i = 1; i <= 28; ++i) {
            const float t = float(i) / 28.0f;
            addMove(s, 4 + i, paw[0] - 70.0f * t, paw[1] + 28.0f * t);
        }
        addUp(s, 54, paw[0] - 70.0f, paw[1] + 28.0f);
        s.captures = {{"paw_pull", 32}, {"paw_angry", 48}, {"paw_rebound", 73}, {"paw_settled", 133}};
        scenarios.push_back(std::move(s));
    }
    {
        Scenario s;
        s.name = "tail";
        s.frames = 101;
        addDown(s, 0, tail[0], tail[1]);
        addUp(s, 40, tail[0], tail[1]);
        s.captures = {{"tail_dodge", 30}, {"tail_hold", 39}, {"tail_released", 85}};
        scenarios.push_back(std::move(s));
    }
    return scenarios;
}

constexpr const char* kMeshNames[] = {
    "tail", "haunches", "ears", "body", "chest-ruff", "limbs", "face", "ahoge", "hair-wings", "hair-locks"
};
constexpr int kMeshParts[] = {
    mera::model::Tail, mera::model::Haunches, mera::model::Ears, mera::model::Body,
    mera::model::ChestRuff, mera::model::Limbs, mera::model::Face, mera::model::Ahoge,
    mera::model::HairWings, mera::model::HairLocks
};

std::string meshJson(const mera::Simulation& sim) {
    std::ostringstream out;
    out << "{";
    bool first = true;
    for (size_t i = 0; i < std::size(kMeshParts); ++i) {
        const auto& mesh = sim.mesh(kMeshParts[i]);
        if (mesh.positions.empty()) continue;
        if (!first) out << ",";
        first = false;
        out << jsonQuote(kMeshNames[i]) << ":[";
        for (size_t j = 0; j < mesh.positions.size(); ++j) {
            if (j) out << ",";
            out << number(mesh.positions[j], 5);
        }
        out << "]";
    }
    out << "}";
    return out.str();
}

std::string poseJson(const mera::Pose& pose) {
    std::ostringstream out;
    out << "{\"breathScale\":" << number(pose.breathScale)
        << ",\"pivotX\":" << number(pose.pivotX)
        << ",\"pivotY\":" << number(pose.pivotY)
        << ",\"affine\":[";
    for (size_t i = 0; i < pose.affine.size(); ++i) {
        if (i) out << ",";
        out << number(pose.affine[i]);
    }
    out << "],\"poutFace\":" << number(pose.poutFace)
        << ",\"eyes\":" << number(pose.eyes)
        << ",\"poutBlink\":" << number(pose.poutBlink)
        << ",\"pawBlush\":" << number(pose.pawBlush)
        << ",\"pawShyMarks\":" << number(pose.pawShyMarks)
        << "}";
    return out.str();
}

std::string debugJson(const mera::DebugState& d) {
    std::ostringstream out;
    out << "{\"pointerActive\":" << (d.pointerActive ? "true" : "false")
        << ",\"pointerDragging\":" << (d.pointerDragging ? "true" : "false")
        << ",\"pointerX\":" << number(d.pointerX)
        << ",\"pointerY\":" << number(d.pointerY)
        << ",\"pointerPress\":" << number(d.pointerPress)
        << ",\"pawSide\":" << d.pawSide
        << ",\"pawContact\":" << (d.pawContact ? "true" : "false")
        << ",\"pawActive\":" << (d.pawActive ? "true" : "false")
        << ",\"pawEnjoy\":" << number(d.pawEnjoy)
        << ",\"pawShy\":" << number(d.pawShy)
        << ",\"pawAnger\":" << number(d.pawAnger)
        << ",\"pawGrab\":" << number(d.pawGrab)
        << ",\"pawPull\":" << number(d.pawPull)
        << ",\"headX\":" << number(d.headX)
        << ",\"headY\":" << number(d.headY)
        << ",\"headRot\":" << number(d.headRot)
        << ",\"earL\":" << number(d.earL)
        << ",\"earR\":" << number(d.earR)
        << ",\"tailAngle\":" << number(d.tailAngle)
        << ",\"tailDown\":" << number(d.tailDown)
        << ",\"tailRoot\":" << number(d.tailRoot)
        << ",\"tailAmount\":" << number(d.tailAmount)
        << ",\"fast\":" << number(d.fast)
        << ",\"fastAmt\":" << number(d.fastAmt)
        << ",\"tail\":" << number(d.tail)
        << ",\"tailAmt\":" << number(d.tailAmt)
        << ",\"pout\":" << number(d.pout)
        << ",\"poutEyes\":" << (d.poutEyes ? "true" : "false")
        << "}";
    return out.str();
}

const char* actionName(int action) {
    switch (action) {
        case 0: return "down";
        case 1: return "up";
        case 2: return "move";
        default: return "cancel";
    }
}

void requireFinite(const mera::Simulation& sim, const std::string& where) {
    const auto poseFinite = [](float value) { return std::isfinite(value); };
    const mera::Pose pose = sim.pose();
    if (!poseFinite(pose.breathScale) || !poseFinite(pose.pivotX) || !poseFinite(pose.pivotY) ||
        !poseFinite(pose.poutFace) || !poseFinite(pose.eyes) || !poseFinite(pose.poutBlink) ||
        !poseFinite(pose.pawBlush) || !poseFinite(pose.pawShyMarks))
        throw std::runtime_error("Non-finite pose at " + where);
    for (float value : pose.affine)
        if (!poseFinite(value)) throw std::runtime_error("Non-finite affine at " + where);
    for (int part : kMeshParts) {
        const mera::Mesh& mesh = sim.mesh(part);
        for (float value : mesh.positions)
            if (!poseFinite(value)) throw std::runtime_error("Non-finite mesh at " + where);
    }
}

void uploadTextures(mera::Renderer& renderer, const std::filesystem::path& assetRoot) {
    for (int i = 0; i < int(std::size(mera::model::textures)); ++i) {
        const auto& asset = mera::model::textures[i];
        const auto texture = loadTexture(assetRoot / asset.path);
        if (texture.width != asset.width || texture.height != asset.height)
            throw std::runtime_error("Dimension mismatch for " + std::string(asset.path));
        if (!renderer.upload(i, texture.width, texture.height, texture.width * 4, texture.rgba.data()))
            throw std::runtime_error("Renderer rejected texture " + std::string(asset.path));
    }
}

struct ImageStats {
    size_t visiblePixels = 0;
    uint8_t maxAlpha = 0;
    int left = 0, top = 0, right = 0, bottom = 0;
};

ImageStats imageStats(const std::vector<uint8_t>& rgba, int width, int height) {
    ImageStats stats;
    stats.left = width;
    stats.top = height;
    stats.right = -1;
    stats.bottom = -1;
    for (int y = 0; y < height; ++y) {
        for (int x = 0; x < width; ++x) {
            const uint8_t alpha = rgba[(size_t(y) * size_t(width) + size_t(x)) * 4 + 3];
            stats.maxAlpha = std::max(stats.maxAlpha, alpha);
            if (alpha > 0) {
                ++stats.visiblePixels;
                stats.left = std::min(stats.left, x);
                stats.top = std::min(stats.top, y);
                stats.right = std::max(stats.right, x);
                stats.bottom = std::max(stats.bottom, y);
            }
        }
    }
    return stats;
}

} // namespace

int main(int argc, char** argv) {
    try {
        std::filesystem::path output = "/tmp/mera-native-qa/egl";
        std::filesystem::path assets = "android/src/android/app/src/main/assets";
        const int width = kDefaultWidth;
        const int height = kDefaultHeight;
        for (int i = 1; i < argc; ++i) {
            const std::string arg = argv[i];
            auto value = [&]() -> std::string {
                if (i + 1 >= argc) throw std::runtime_error("Missing value after " + arg);
                return argv[++i];
            };
            if (arg == "--out") output = value();
            else if (arg == "--assets") assets = value();
            else if (arg == "--help" || arg == "-h") {
                std::cout << "Usage: native-egl-qa [--out DIR] [--assets ASSET_ROOT]\n"
                             "  ASSET_ROOT contains mera/native/*.webp (the Android src/main/assets directory,\n"
                             "  default relative to the repository root). Captures are 768x1278: 384x639 CSS at\n"
                             "  effective DPR 2, matching the web canvas after its DPR cap.\n";
                return 0;
            } else {
                throw std::runtime_error("Unknown argument: " + arg);
            }
        }
        std::filesystem::create_directories(output);
        GlContext gl = makeGlContext(width, height);
        std::cerr << "EGL backend: " << gl.backend << " / " << gl.glRenderer << " / " << gl.glVersion << "\n";

        mera::Simulation first;
        mera::Camera camera;
        camera.fit(width, height);
        configureSimulation(first, camera, width);
        mera::Renderer renderer;
        if (!renderer.init(first)) throw std::runtime_error("Renderer::init failed");
        uploadTextures(renderer, assets);
        const auto scenarios = makeScenarios(camera);
        const std::string rendererLower = [&]() {
            std::string value = gl.glRenderer;
            std::transform(value.begin(), value.end(), value.begin(),
                           [](unsigned char c) { return char(std::tolower(c)); });
            return value;
        }();
        const bool software = rendererLower.find("llvmpipe") != std::string::npos ||
                              rendererLower.find("swiftshader") != std::string::npos ||
                              rendererLower.find("softpipe") != std::string::npos ||
                              rendererLower.find("software") != std::string::npos;

        std::ostringstream log;
        log.imbue(std::locale::classic());
        log << "{\n"
            << "  \"schema\": 1,\n"
            << "  \"generator\": \"native-egl-qa\",\n"
            << "  \"viewport\": {\"cssWidth\":" << kCssWidth << ",\"cssHeight\":" << kCssHeight
            << ",\"width\":" << width << ",\"height\":" << height
            << ",\"effectiveDpr\":" << kEffectiveDpr
            << ",\"deviceScaleFactor\":" << kDeviceScaleFactor << "},\n"
            << "  \"backend\": {\"egl\": " << jsonQuote(gl.eglVendor + " " + gl.eglVersion)
            << ",\"display\": " << jsonQuote(gl.backend)
            << ",\"glVendor\": " << jsonQuote(gl.glVendor)
            << ",\"glRenderer\": " << jsonQuote(gl.glRenderer)
            << ",\"glVersion\": " << jsonQuote(gl.glVersion)
            << ",\"software\": " << (software ? "true" : "false") << "},\n"
            << "  \"camera\": {\"scale\":" << number(camera.scale)
            << ",\"tx\":" << number(camera.tx) << ",\"ty\":" << number(camera.ty)
            << ",\"width\":" << camera.width << ",\"height\":" << camera.height << "},\n"
            << "  \"textureCount\": " << std::size(mera::model::textures) << ",\n"
            << "  \"scenarios\": [\n";

        size_t renderedImages = 0;
        for (size_t si = 0; si < scenarios.size(); ++si) {
            const auto& scenario = scenarios[si];
            mera::Simulation sim;
            camera.fit(width, height);
            configureSimulation(sim, camera, width);
            sim.advance(0);
            std::map<int, std::vector<const Capture*>> capturesAt;
            for (const auto& capture : scenario.captures) capturesAt[capture.frame].push_back(&capture);
            std::vector<std::string> stateJson;
            std::cerr << "scenario " << scenario.name << " (" << scenario.frames << " frames, "
                      << scenario.events.size() << " events, " << scenario.captures.size() << " captures)\n";

            for (int frame = 0; frame <= scenario.frames; ++frame) {
                for (const auto& event : scenario.events) {
                    if (event.frame != frame) continue;
                    const float pixelX = event.cssX * float(width) / float(kCssWidth);
                    const float pixelY = event.cssY * float(height) / float(kCssHeight);
                    const auto [worldX, worldY] = camera.world(pixelX, pixelY, sim.pose());
                    const int64_t timeNs = int64_t(std::llround(frame * 1'000'000'000.0 / 60.0));
                    sim.touch(event.action, worldX, worldY, timeNs);
                }
                if (frame > 0) {
                    const int64_t timeNs = int64_t(std::llround(frame * 1'000'000'000.0 / 60.0));
                    sim.advance(timeNs);
                    requireFinite(sim, scenario.name + " frame " + std::to_string(frame));
                }
                auto found = capturesAt.find(frame);
                if (found == capturesAt.end()) continue;
                for (const Capture* capture : found->second) {
                    requireFinite(sim, capture->name);
                    const int calls = renderer.draw(sim, camera);
                    if (calls <= 0) throw std::runtime_error("Renderer::draw failed for " + capture->name);
                    glFinish();
                    const GLenum error = glGetError();
                    if (error != GL_NO_ERROR)
                        throw std::runtime_error("GL error after draw for " + capture->name);
                    std::vector<uint8_t> pixels(size_t(width) * size_t(height) * 4);
                    glPixelStorei(GL_PACK_ALIGNMENT, 1);
                    glReadPixels(0, 0, width, height, GL_RGBA, GL_UNSIGNED_BYTE, pixels.data());
                    // OpenGL's origin is bottom-left; files and the camera are
                    // top-down. Flip once here for every consumer.
                    std::vector<uint8_t> topDown(pixels.size());
                    for (int y = 0; y < height; ++y) {
                        std::copy_n(pixels.data() + size_t(height - 1 - y) * size_t(width) * 4,
                                    size_t(width) * 4,
                                    topDown.data() + size_t(y) * size_t(width) * 4);
                    }
                    const auto stats = imageStats(topDown, width, height);
                    if (!stats.visiblePixels)
                        throw std::runtime_error("Empty framebuffer for " + capture->name);
                    const auto png = encodePng(width, height, topDown);
                    writeFile(output / (capture->name + ".png"), png.data(), png.size());
                    ++renderedImages;
                    std::cerr << "  " << capture->name << " frame " << frame
                              << " pixels " << stats.visiblePixels
                              << " bbox " << stats.left << "," << stats.top << ","
                              << stats.right << "," << stats.bottom
                              << " drawCalls " << calls << "\n";
                    const auto statePose = sim.pose();
                    const auto stateDebug = sim.debug();
                    std::ostringstream entry;
                    entry.imbue(std::locale::classic());
                    entry << "{\"name\":" << jsonQuote(capture->name)
                          << ",\"frame\":" << frame
                          << ",\"drawCalls\":" << calls
                          << ",\"visiblePixels\":" << stats.visiblePixels
                          << ",\"bbox\":[" << stats.left << "," << stats.top << ","
                          << stats.right << "," << stats.bottom << "]"
                          << ",\"pose\":" << poseJson(statePose)
                          << ",\"debug\":" << debugJson(stateDebug)
                          << ",\"meshes\":" << meshJson(sim)
                          << "}";
                    stateJson.push_back(entry.str());
                }
            }
            log << "    {\"name\":" << jsonQuote(scenario.name)
                << ",\"frames\":" << scenario.frames
                << ",\"events\":[";
            for (size_t i = 0; i < scenario.events.size(); ++i) {
                if (i) log << ",";
                const auto& event = scenario.events[i];
                log << "{\"frame\":" << event.frame
                    << ",\"action\":" << jsonQuote(actionName(event.action))
                    << ",\"x\":" << number(event.cssX)
                    << ",\"y\":" << number(event.cssY) << "}";
            }
            log << "],\"captures\":[";
            for (size_t i = 0; i < scenario.captures.size(); ++i) {
                if (i) log << ",";
                log << "{\"name\":" << jsonQuote(scenario.captures[i].name)
                    << ",\"frame\":" << scenario.captures[i].frame << "}";
            }
            log << "],\"states\":[\n";
            for (size_t i = 0; i < stateJson.size(); ++i) {
                if (i) log << ",\n";
                log << "      " << stateJson[i];
            }
            log << "\n    ]}" << (si + 1 == scenarios.size() ? "\n" : ",\n");
        }
        log << "  ],\n"
            << "  \"imageCount\": " << renderedImages << "\n"
            << "}\n";
        const auto text = log.str();
        writeFile(output / "native-egl.json", text.data(), text.size());
        std::cout << "Wrote " << renderedImages << " native EGL images and " << (output / "native-egl.json")
                  << " (GL renderer: " << gl.glRenderer << ")\n";
        return 0;
    } catch (const std::exception& e) {
        std::fprintf(stderr, "native-egl-qa: %s\n", e.what());
        return 1;
    }
}
