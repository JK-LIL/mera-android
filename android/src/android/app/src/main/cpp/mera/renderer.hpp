// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include <cstdint>
#include <memory>
#include <utility>

namespace mera {
class Simulation;
struct Pose;

// Same fit and touch transform for the screen and offscreen reference tests.
struct Camera {
    int width = 0, height = 0;
    float scale = 1, tx = 0, ty = 0;
    void fit(int w, int h);
    std::pair<float, float> world(float x, float y, const Pose& pose) const;
};

// All methods, including destruction, run on the thread owning the ES 3 context.
class Renderer final {
public:
    Renderer();
    ~Renderer();
    bool init(const Simulation& simulation);
    // Top-down premultiplied RGBA8. Stride is in bytes.
    bool upload(int index, int width, int height, int stride, const void* pixels);
    // Returns draw count, or zero on failure.
    int draw(const Simulation& simulation, const Camera& camera);
private:
    struct State;
    std::unique_ptr<State> state_;
};
} // namespace mera
