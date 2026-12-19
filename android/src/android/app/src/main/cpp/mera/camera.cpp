// SPDX-License-Identifier: GPL-3.0-or-later
#include "renderer.hpp"
#include "model_generated.hpp"
#include "simulation.hpp"

#include <algorithm>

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
} // namespace mera
