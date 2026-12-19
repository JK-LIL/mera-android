// SPDX-License-Identifier: GPL-3.0-or-later
// Independent host-side C++ acceptance tests for the Mera simulation port.
// It exercises the real Simulation and Camera APIs with no browser/device in
// the loop, and can optionally time the simulation hot path. Rendering and
// pixel acceptance live in native-egl-qa.cpp.
//
// Host build (no EGL/GLES needed): native-core-qa.cpp + simulation.cpp +
// camera.cpp with g++ -std=c++20. scripts/mera/run-native-qa.py owns the
// authoritative build and dependency paths.

#include "renderer.hpp"
#include "simulation.hpp"
#include "model_generated.hpp"

#include <algorithm>
#include <array>
#include <chrono>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <filesystem>
#include <fstream>
#include <iomanip>
#include <iostream>
#include <iterator>
#include <limits>
#include <locale>
#include <map>
#include <numeric>
#include <sstream>
#include <stdexcept>
#include <string>
#include <utility>
#include <vector>

namespace {

using mera::DebugState;
using mera::Mesh;
using mera::Pose;
using mera::Simulation;

constexpr int kWidth = 768;
constexpr int kHeight = 1278;
constexpr int kCssWidth = 384;
constexpr int kCssHeight = 639;
constexpr float kEffectiveDpr = 2.0f;
constexpr double kPi = 3.14159265358979323846;

// Recorded by the unmodified web page at 384x639 CSS / deviceScaleFactor
// 2.8125 (canvas DPR capped at 2 => 768x1278 backing). The same camera fit is
// expected from Camera::fit; this fixture catches geometry/unit drift.
constexpr double kExpectedCameraScale = 0.8304294478527607;
constexpr double kExpectedCameraTx = 0.8952147239263439;
constexpr double kExpectedCameraTy = 250.359018404908;

// Original page reference with the same fixed 120 Hz / one-substep clock:
// after 0.5 s holding the top of the head, the coupled limbs move 3.458258
// world units (body 18.253421, ears 101.535288, ahoge 22.757650). Limbs are
// dragged by the shared cloth, but only secondarily: they are not rigidly
// fixed and must not be expected to stay put.
constexpr double kWebHeadHoldLimbsMaxDisp = 3.458258;
constexpr double kHeadHoldLimbsTolerance = 0.35;

struct Part {
    int id;
    const char* name;
};
constexpr Part kParts[] = {
    {mera::model::Tail, "tail"},
    {mera::model::Haunches, "haunches"},
    {mera::model::Ears, "ears"},
    {mera::model::Body, "body"},
    {mera::model::ChestRuff, "chest-ruff"},
    {mera::model::Limbs, "limbs"},
    {mera::model::Face, "face"},
    {mera::model::Ahoge, "ahoge"},
    {mera::model::HairWings, "hair-wings"},
    {mera::model::HairLocks, "hair-locks"},
};
constexpr size_t kPartCount = std::size(kParts);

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
                if (c < 0x20) out << "\\u" << std::hex << std::setw(4) << std::setfill('0') << int(c) << std::dec;
                else out << char(c);
        }
    }
    out << '"';
    return out.str();
}

std::string fmt(double value, int digits = 3) {
    std::ostringstream out;
    out.imbue(std::locale::classic());
    out << std::fixed << std::setprecision(digits);
    if (!std::isfinite(value)) out << "nan";
    else out << value;
    return out.str();
}

int64_t nsAt(int frame, int hz = 60) {
    return (int64_t(frame) * 1'000'000'000LL + hz / 2) / hz;
}

struct Check {
    std::string name;
    bool ok = false;
    std::string detail;
};
struct Metric {
    std::string group, name;
    double value = 0.0;
};

struct Snapshot {
    Pose pose;
    DebugState debug;
    std::array<std::vector<float>, kPartCount> meshes;
};

struct Session {
    Simulation sim;
    mera::Camera camera;
    int width = kWidth;
    int height = kHeight;

    explicit Session(bool idleSleep = true) {
        camera.fit(width, height);
        sim.setIdleSleep(idleSleep);
        sim.setWorldPerCss(1280.0f * kEffectiveDpr / float(width));
        sim.setViewport(-camera.tx / camera.scale, -camera.ty / camera.scale,
                        (float(width) - camera.tx) / camera.scale,
                        (float(height) - camera.ty) / camera.scale,
                        kEffectiveDpr / camera.scale);
        sim.advance(0); // establishes the monotonic clock; returns zero by contract
    }

    void touchCss(int action, float cssX, float cssY, int64_t whenNs) {
        const float px = cssX * float(width) / float(kCssWidth);
        const float py = cssY * float(height) / float(kCssHeight);
        const auto [wx, wy] = camera.world(px, py, sim.pose());
        sim.touch(action, wx, wy, whenNs);
    }
};

std::array<float, 2> cssOfWorld(const mera::Camera& camera, float worldX, float worldY) {
    const float px = camera.tx + worldX * camera.scale;
    const float py = camera.ty + worldY * camera.scale;
    return {px * float(kCssWidth) / float(camera.width),
            py * float(kCssHeight) / float(camera.height)};
}

Snapshot capture(const Simulation& sim) {
    Snapshot state;
    state.pose = sim.pose();
    state.debug = sim.debug();
    for (size_t i = 0; i < kPartCount; ++i) state.meshes[i] = sim.mesh(kParts[i].id).positions;
    return state;
}

double maxMeshDelta(const Snapshot& a, const Snapshot& b) {
    double result = 0.0;
    for (size_t i = 0; i < kPartCount; ++i) {
        if (a.meshes[i].size() != b.meshes[i].size())
            return std::numeric_limits<double>::infinity();
        for (size_t j = 0; j < a.meshes[i].size(); ++j)
            result = std::max(result, std::abs(double(a.meshes[i][j]) - double(b.meshes[i][j])));
    }
    return result;
}

double maxPoseDelta(const Pose& a, const Pose& b) {
    double result = 0.0;
    const float av[] = {a.breathScale, a.pivotX, a.pivotY, a.poutFace, a.eyes, a.poutBlink, a.pawBlush, a.pawShyMarks};
    const float bv[] = {b.breathScale, b.pivotX, b.pivotY, b.poutFace, b.eyes, b.poutBlink, b.pawBlush, b.pawShyMarks};
    for (size_t i = 0; i < std::size(av); ++i) result = std::max(result, std::abs(double(av[i]) - double(bv[i])));
    for (size_t i = 0; i < a.affine.size(); ++i)
        result = std::max(result, std::abs(double(a.affine[i]) - double(b.affine[i])));
    return result;
}

double maxDisplacement(const Simulation& sim, int part) {
    const Mesh& mesh = sim.mesh(part);
    double result = 0.0;
    if (mesh.positions.size() != mesh.rest.size()) return std::numeric_limits<double>::infinity();
    for (size_t i = 0; i < mesh.positions.size(); i += 2) {
        const double dx = double(mesh.positions[i]) - double(mesh.rest[i]);
        const double dy = double(mesh.positions[i + 1]) - double(mesh.rest[i + 1]);
        result = std::max(result, std::hypot(dx, dy));
    }
    return result;
}

double maxDisplacementAll(const Simulation& sim) {
    double result = 0.0;
    for (const auto& part : kParts) result = std::max(result, maxDisplacement(sim, part.id));
    return result;
}

bool allFinite(const Simulation& sim) {
    for (const auto& part : kParts) {
        const Mesh& mesh = sim.mesh(part.id);
        for (float value : mesh.positions) if (!std::isfinite(value)) return false;
    }
    const Pose p = sim.pose();
    for (float value : {p.breathScale, p.pivotX, p.pivotY, p.poutFace, p.eyes, p.poutBlink,
                        p.pawBlush, p.pawShyMarks})
        if (!std::isfinite(value)) return false;
    for (float value : p.affine) if (!std::isfinite(value)) return false;
    return true;
}

struct Stats {
    int count = 0;
    double mean = 0.0, p50 = 0.0, p95 = 0.0, p99 = 0.0, max = 0.0;
};

Stats summarize(std::vector<double> values) {
    Stats result;
    result.count = int(values.size());
    if (values.empty()) return result;
    std::sort(values.begin(), values.end());
    result.mean = std::accumulate(values.begin(), values.end(), 0.0) / double(values.size());
    result.p50 = values[size_t(std::min<size_t>(values.size() - 1, values.size() / 2))];
    result.p95 = values[size_t(std::min<size_t>(values.size() - 1, floor(0.95 * double(values.size()))))];
    result.p99 = values[size_t(std::min<size_t>(values.size() - 1, floor(0.99 * double(values.size()))))];
    result.max = values.back();
    return result;
}

void writeBench(std::ostream& out, const char* name, int hz, int warmup, int frames, bool drag,
                const std::vector<double>& advanceUs, const std::vector<double>& touchUs,
                const std::vector<double>& totalUs, double averageSteps) {
    const Stats advance = summarize(advanceUs);
    const Stats touch = summarize(touchUs);
    const Stats total = summarize(totalUs);
    out << "    {\"name\":" << jsonQuote(name)
        << ",\"hz\":" << hz << ",\"warmupFrames\":" << warmup << ",\"frames\":" << frames
        << ",\"drag\":" << (drag ? "true" : "false") << ",\"averageStepsPerFrame\":" << fmt(averageSteps, 4)
        << ",\"advanceUs\":{\"mean\":" << fmt(advance.mean, 3) << ",\"p50\":" << fmt(advance.p50, 3)
        << ",\"p95\":" << fmt(advance.p95, 3) << ",\"p99\":" << fmt(advance.p99, 3)
        << ",\"max\":" << fmt(advance.max, 3) << "}"
        << ",\"touchAndInverseUs\":{\"mean\":" << fmt(touch.mean, 3) << ",\"p50\":" << fmt(touch.p50, 3)
        << ",\"p95\":" << fmt(touch.p95, 3) << ",\"p99\":" << fmt(touch.p99, 3)
        << ",\"max\":" << fmt(touch.max, 3) << "}"
        << ",\"totalUs\":{\"mean\":" << fmt(total.mean, 3) << ",\"p50\":" << fmt(total.p50, 3)
        << ",\"p95\":" << fmt(total.p95, 3) << ",\"p99\":" << fmt(total.p99, 3)
        << ",\"max\":" << fmt(total.max, 3) << "}}";
}

} // namespace

int main(int argc, char** argv) {
    try {
        std::filesystem::path output = "/tmp/mera-native-qa/core-qa.json";
        bool benchmark = false;
        for (int i = 1; i < argc; ++i) {
            const std::string arg = argv[i];
            if (arg == "--out" && i + 1 < argc) output = argv[++i];
            else if (arg == "--bench") benchmark = true;
            else if (arg == "--help" || arg == "-h") {
                std::cout << "Usage: native-core-qa [--out FILE] [--bench]\n"
                             "Host simulation checks (no EGL context); --bench adds a CPU-latency microbenchmark.\n";
                return 0;
            } else throw std::runtime_error("Unknown or incomplete argument: " + arg);
        }
        std::vector<Check> checks;
        std::vector<Metric> metrics;
        const auto check = [&](bool ok, std::string name, std::string detail = "") {
            checks.push_back({std::move(name), ok, std::move(detail)});
            std::cout << (ok ? "PASS " : "FAIL ") << checks.back().name << " — " << checks.back().detail << "\n";
        };
        const auto metric = [&](std::string group, std::string name, double value) {
            metrics.push_back({std::move(group), std::move(name), value});
        };

        // ---- Camera and screen inverse projection --------------------------
        {
            Session s;
            check(std::abs(s.camera.scale - kExpectedCameraScale) < 5e-5,
                  "camera.fit.scale", "scale=" + fmt(s.camera.scale, 6) + " expected≈" + fmt(kExpectedCameraScale, 6));
            check(std::abs(s.camera.tx - kExpectedCameraTx) < 1e-2,
                  "camera.fit.tx", "tx=" + fmt(s.camera.tx, 5) + " expected≈" + fmt(kExpectedCameraTx, 5));
            check(std::abs(s.camera.ty - kExpectedCameraTy) < 2e-2,
                  "camera.fit.ty", "ty=" + fmt(s.camera.ty, 5) + " expected≈" + fmt(kExpectedCameraTy, 5));
            for (int f = 1; f <= 30; ++f) s.sim.advance(nsAt(f));
            const auto pose = s.sim.pose();
            double cameraInvariant = 0.0;
            for (const auto& css : {std::array<float, 2>{12.0f, 20.0f}, std::array<float, 2>{158.229f, 249.744f},
                                    std::array<float, 2>{300.0f, 500.0f}, std::array<float, 2>{372.0f, 18.0f}}) {
                const float px = css[0] * float(kWidth) / float(kCssWidth);
                const float py = css[1] * float(kHeight) / float(kCssHeight);
                const auto [wx, wy] = s.camera.world(px, py, pose);
                const double ex = pose.pivotX + ((px - s.camera.tx) / s.camera.scale - pose.pivotX) / pose.breathScale;
                const double ey = pose.pivotY + ((py - s.camera.ty) / s.camera.scale - pose.pivotY) / pose.breathScale;
                cameraInvariant = std::max({cameraInvariant, std::abs(wx - ex), std::abs(wy - ey)});
            }
            check(cameraInvariant < 1e-4, "camera.world_screen_inverse", "max residual=" + fmt(cameraInvariant, 7));
            check(pose.breathScale > 1.0, "idle.breath_updates_pose",
                  "breathScale after 0.5s=" + fmt(pose.breathScale, 6));
        }

        // First advance establishes the clock and performs no catch-up.
        {
            Simulation fresh;
            const int first = fresh.advance(123'456'789);
            check(first == 0 && fresh.debug().stepsTotal == 0, "clock.first_advance_zero",
                  "steps=" + std::to_string(first) + " total=" + std::to_string(fresh.debug().stepsTotal));
        }

        // ---- Screen-point hits and head press/drag/release -----------------
        {
            Session s;
            const auto head = cssOfWorld(s.camera, 285.0f, 315.0f);
            const float cssX = head[0], cssY = head[1];
            s.touchCss(0, cssX, cssY, 0);
            for (int f = 1; f <= 30; ++f) s.sim.advance(nsAt(f));
            const DebugState pressed = s.sim.debug();
            const double pressDisp = maxDisplacementAll(s.sim);
            const double pressLimb = maxDisplacement(s.sim, mera::model::Limbs);
            check(pressed.pointerActive && pressed.pointerPress > 0.5, "head.down.hit_and_press",
                  "pointerActive=" + std::to_string(pressed.pointerActive) + " press=" + fmt(pressed.pointerPress, 3));
            check(pressed.pawSide == 0 && !pressed.pawActive, "head.down.not_paw",
                  "pawSide=" + std::to_string(pressed.pawSide));
            check(pressed.headX < -0.2f && std::abs(pressed.headX) > 0.2f, "head.hold.tilts_toward_touch",
                  "headX=" + fmt(pressed.headX, 3) + " headY=" + fmt(pressed.headY, 3) + " rot=" + fmt(pressed.headRot, 5));
            check(pressDisp > 2.0, "head.hold.deforms_mesh", "maxDisp=" + fmt(pressDisp, 2));
            check(pressLimb > 1.0 && std::abs(pressLimb - kWebHeadHoldLimbsMaxDisp) < kHeadHoldLimbsTolerance,
                  "head.hold.limbs_follow_web_linkage",
                  "limbMaxDisp=" + fmt(pressLimb, 6) + " web=" + fmt(kWebHeadHoldLimbsMaxDisp, 6) +
                  " tol=" + fmt(kHeadHoldLimbsTolerance, 2) + " headMaxDisp=" + fmt(pressDisp, 2));
            metric("head", "press.maxDispWorld", pressDisp);
            metric("head", "press.headX", pressed.headX);

            // Slow drag toward the right while holding.
            for (int f = 31; f <= 60; ++f) {
                const float t = float(f - 30) / 30.0f;
                s.touchCss(2, cssX + 28.0f * t, cssY + 12.0f * t, nsAt(f));
                s.sim.advance(nsAt(f));
            }
            const DebugState dragged = s.sim.debug();
            metric("head", "drag.headX", dragged.headX);
            metric("head", "drag.maxDispWorld", maxDisplacementAll(s.sim));
            check(maxDisplacementAll(s.sim) > pressDisp * 0.8, "head.drag.deformation_continues",
                  "dragDisp=" + fmt(maxDisplacementAll(s.sim), 2) + " pressDisp=" + fmt(pressDisp, 2));

            s.touchCss(1, cssX + 28.0f, cssY + 12.0f, nsAt(60));
            for (int f = 61; f <= 180; ++f) s.sim.advance(nsAt(f));
            const DebugState released = s.sim.debug();
            const double releaseDisp = maxDisplacementAll(s.sim);
            check(!released.pointerActive && !released.pointerDragging, "head.up.releases_pointer",
                  "active=" + std::to_string(released.pointerActive));
            check(std::abs(released.headX) < 0.2f && std::abs(released.headY) < 0.2f &&
                  std::abs(released.headRot) < 0.01f, "head.up.spring_returns",
                  "headX=" + fmt(released.headX, 4) + " headY=" + fmt(released.headY, 4) + " rot=" + fmt(released.headRot, 5));
            check(releaseDisp < pressDisp + 8.0, "head.up.deformation_settles",
                  "settledDisp=" + fmt(releaseDisp, 2) + " pressDisp=" + fmt(pressDisp, 2));
            metric("head", "released.maxDispWorld", releaseDisp);
            metric("head", "released.pointerPress", released.pointerPress);
        }

        // ---- Ear hit, left/right specificity ---------------------------------
        {
            Session s;
            const auto ear = cssOfWorld(s.camera, 152.0f, 145.0f);
            s.touchCss(0, ear[0], ear[1], 0);
            for (int f = 1; f <= 30; ++f) s.sim.advance(nsAt(f));
            const DebugState d = s.sim.debug();
            check(d.pointerActive && d.earL > d.earR + 0.2f, "ear.left.down.side_specific",
                  "earL=" + fmt(d.earL, 3) + " earR=" + fmt(d.earR, 3) + " pawSide=" + std::to_string(d.pawSide));
            metric("ear", "leftHold.earL", d.earL);
            metric("ear", "leftHold.earR", d.earR);
        }

        // ---- Paw hit, pull, release, cancel, competing down ------------------
        {
            Session s;
            const auto paw = cssOfWorld(s.camera, 269.0f, 750.0f);
            s.touchCss(0, paw[0], paw[1], 0);
            for (int f = 1; f <= 4; ++f) s.sim.advance(nsAt(f));
            DebugState d = s.sim.debug();
            check(d.pawSide == -1 && d.pawActive && d.pointerActive, "paw.left.down.hit",
                  "side=" + std::to_string(d.pawSide) + " active=" + std::to_string(d.pawActive));
            for (int f = 5; f <= 30; ++f) {
                const float t = float(f - 4) / 26.0f;
                s.touchCss(2, paw[0] - 18.0f * t, paw[1] + 28.0f * t, nsAt(f));
                s.sim.advance(nsAt(f));
            }
            d = s.sim.debug();
            const double limbDisp = maxDisplacement(s.sim, mera::model::Limbs);
            check(d.pawActive && (d.pawPull > 0.1f || d.pawGrab > 0.5f), "paw.left.drag.spring_tracks",
                  "pull=" + fmt(d.pawPull, 3) + " grab=" + fmt(d.pawGrab, 3) + " limbDisp=" + fmt(limbDisp, 2));
            check(limbDisp > 1.0, "paw.left.drag.deforms_limbs", "limbMaxDisp=" + fmt(limbDisp, 2));
            metric("paw", "leftDrag.limbMaxDisp", limbDisp);
            metric("paw", "leftDrag.pull", d.pawPull);
            s.touchCss(1, paw[0] - 18.0f, paw[1] + 28.0f, nsAt(30));
            for (int f = 31; f <= 150; ++f) s.sim.advance(nsAt(f));
            d = s.sim.debug();
            check(!d.pawActive && !d.pointerActive, "paw.left.up.releases", "pawActive=" + std::to_string(d.pawActive));
            metric("paw", "leftRelease.grab", d.pawGrab);
            metric("paw", "leftRelease.pull", d.pawPull);
        }
        {
            Session s;
            const auto paw = cssOfWorld(s.camera, 457.0f, 768.0f);
            s.touchCss(0, paw[0], paw[1], 0);
            for (int f = 1; f <= 4; ++f) s.sim.advance(nsAt(f));
            check(s.sim.debug().pawSide == 1, "paw.right.down.hit",
                  "side=" + std::to_string(s.sim.debug().pawSide));
        }
        {
            Session s;
            const auto paw = cssOfWorld(s.camera, 269.0f, 750.0f);
            s.touchCss(0, paw[0], paw[1], 0);
            for (int f = 1; f <= 3; ++f) s.sim.advance(nsAt(f));
            s.touchCss(2, paw[0] - 8.0f, paw[1] + 6.0f, nsAt(3));
            s.sim.advance(nsAt(4));
            s.touchCss(3, paw[0] - 8.0f, paw[1] + 6.0f, nsAt(4)); // cancel
            const DebugState d = s.sim.debug();
            check(!d.pointerActive && !d.pointerDragging, "paw.cancel.drops_contact",
                  "active=" + std::to_string(d.pointerActive) + " pawSide=" + std::to_string(d.pawSide));
        }
        {
            Session s;
            const auto paw = cssOfWorld(s.camera, 269.0f, 750.0f);
            const auto head = cssOfWorld(s.camera, 285.0f, 315.0f);
            s.touchCss(0, paw[0], paw[1], 0);
            s.sim.advance(nsAt(1));
            s.touchCss(0, head[0], head[1], nsAt(1)); // must not replace the active paw touch
            s.sim.advance(nsAt(2));
            check(s.sim.debug().pawSide == -1 && s.sim.debug().pointerActive, "touch.competing_down_ignored",
                  "pawSide=" + std::to_string(s.sim.debug().pawSide) + " active=" + std::to_string(s.sim.debug().pointerActive));
            s.touchCss(1, head[0], head[1], nsAt(2));
            s.sim.advance(nsAt(3));
            check(!s.sim.debug().pointerActive, "touch.up_after_ignored_down_releases",
                  "active=" + std::to_string(s.sim.debug().pointerActive));
        }

        // ---- Tail hit and dodge ---------------------------------------------
        {
            Session s;
            const auto tail = cssOfWorld(s.camera, 790.0f, 493.0f);
            s.touchCss(0, tail[0], tail[1], 0);
            double peakAmount = 0.0;
            for (int f = 1; f <= 50; ++f) {
                s.sim.advance(nsAt(f));
                peakAmount = std::max(peakAmount, double(s.sim.debug().tailAmount));
            }
            const DebugState d = s.sim.debug();
            check(d.tailAmount > 0.03f || peakAmount > 0.03, "tail.down.dodges",
                  "amount=" + fmt(d.tailAmount, 3) + " peak=" + fmt(peakAmount, 3) +
                  " angle=" + fmt(d.tailAngle, 3) + " down=" + fmt(d.tailDown, 2));
            metric("tail", "dodge.peakAmount", peakAmount);
            s.touchCss(1, tail[0], tail[1], nsAt(50));
            for (int f = 51; f <= 150; ++f) s.sim.advance(nsAt(f));
            metric("tail", "released.amount2s", s.sim.debug().tailAmount);
        }

        // ---- Fast head rub closes eyes; slow drag does not -------------------
        {
            Session s;
            const auto head = cssOfWorld(s.camera, 380.0f, 300.0f);
            s.touchCss(0, head[0], head[1], 0);
            for (int f = 1; f <= 24; ++f) {
                const float phase = float(f - 1) * 2.0f * float(kPi) / 12.0f;
                s.touchCss(2, head[0] + 34.0f * std::sin(phase), head[1], nsAt(f));
                s.sim.advance(nsAt(f));
            }
            const auto fastPose = s.sim.pose();
            const auto fastDebug = s.sim.debug();
            check(fastPose.eyes > 0.25f, "expression.fast_rub.eyes_close",
                  "eyes=" + fmt(fastPose.eyes, 3) + " fast=" + fmt(fastDebug.fast, 3) +
                  " pawBlush=" + fmt(fastPose.pawBlush, 3));
            check(fastPose.pawBlush < 0.001f && fastPose.pawShyMarks < 0.001f, "expression.fast_rub.not_paw",
                  "pawBlush=" + fmt(fastPose.pawBlush, 3));
            metric("expression", "fastRub.eyes", fastPose.eyes);
            s.touchCss(1, head[0], head[1], nsAt(24));
            for (int f = 25; f <= 120; ++f) s.sim.advance(nsAt(f));
            const auto relaxedPose = s.sim.pose();
            check(relaxedPose.eyes < 0.15f, "expression.fast_rub.relaxes",
                  "eyes=" + fmt(relaxedPose.eyes, 3) + " after 1.6s");
        }

        // ---- Paw petting (shy marks / blush) and over-pull (pout/anger) ------
        {
            Session s;
            const auto paw = cssOfWorld(s.camera, 269.0f, 750.0f);
            s.touchCss(0, paw[0], paw[1], 0);
            for (int f = 1; f <= 35; ++f) {
                const float t = float(f - 1) / 34.0f;
                s.touchCss(2, paw[0] + 8.0f * std::sin(t * float(kPi) * 4.0f),
                           paw[1] + 5.0f * std::sin(t * float(kPi) * 2.0f), nsAt(f));
                s.sim.advance(nsAt(f));
            }
            const Pose p = s.sim.pose();
            const DebugState d = s.sim.debug();
            check(p.pawBlush > 0.05f && p.pawShyMarks > 0.05f, "expression.paw_pet.blush_and_marks",
                  "blush=" + fmt(p.pawBlush, 3) + " marks=" + fmt(p.pawShyMarks, 3) +
                  " enjoy=" + fmt(d.pawEnjoy, 3) + " shy=" + fmt(d.pawShy, 3));
            check(p.eyes > 0.01f, "expression.paw_pet.eyes_blend", "eyes=" + fmt(p.eyes, 3));
            metric("expression", "pawPet.pawBlush", p.pawBlush);
            metric("expression", "pawPet.pawShyMarks", p.pawShyMarks);
            metric("expression", "pawPet.eyes", p.eyes);
        }
        {
            Session s;
            const auto paw = cssOfWorld(s.camera, 269.0f, 750.0f);
            s.touchCss(0, paw[0], paw[1], 0);
            for (int f = 1; f <= 30; ++f) {
                const float t = std::min(1.0f, float(f - 1) / 20.0f);
                s.touchCss(2, paw[0] - 70.0f * t, paw[1] + 28.0f * t, nsAt(f));
                s.sim.advance(nsAt(f));
            }
            for (int f = 31; f <= 55; ++f) s.sim.advance(nsAt(f)); // hold beyond the latch
            const Pose p = s.sim.pose();
            const DebugState d = s.sim.debug();
            check(d.pawAnger > 0.5f, "paw.overpull.anger", "anger=" + fmt(d.pawAnger, 3) + " pull=" + fmt(d.pawPull, 3));
            check(p.poutFace > 0.5f && p.pawBlush > 0.15f, "expression.paw_anger.face_and_blush",
                  "poutFace=" + fmt(p.poutFace, 3) + " pawBlush=" + fmt(p.pawBlush, 3) +
                  " marks=" + fmt(p.pawShyMarks, 3));
            metric("expression", "pawAnger.poutFace", p.poutFace);
            metric("expression", "pawAnger.pawBlush", p.pawBlush);
            metric("expression", "pawAnger.pawShyMarks", p.pawShyMarks);
            metric("expression", "pawAnger.anger", d.pawAnger);
            s.touchCss(1, paw[0] - 70.0f, paw[1] + 28.0f, nsAt(55));
            for (int f = 56; f <= 175; ++f) s.sim.advance(nsAt(f));
            metric("expression", "pawAnger.releasedPoutFace", s.sim.pose().poutFace);
            check(s.sim.pose().poutFace < 0.8f, "expression.paw_anger.relaxes",
                  "poutFace=" + fmt(s.sim.pose().poutFace, 3) + " after 2s");
        }

        // ---- Clock cadence: 60/120/150 Hz, identical input timeline ----------
        // Source events sit on a 30 Hz grid (t=0.1, 1/30 ...). Native FIFO input
        // takes effect on the first tick whose endpoint is strictly later than
        // the event time, i.e. the 120 Hz tick 4n+1, independently of which
        // display clock batches that tick. All three clocks must therefore
        // produce the same fixed-step cloth and pose at tick boundaries.
        {
            struct ClockSnapshot {
                int tick = 0;
                Snapshot state;
            };
            const auto runClock = [&](int hz) {
                Session s;
                const auto head = cssOfWorld(s.camera, 285.0f, 315.0f);
                struct Event { int tick; int action; float x, y; };
                std::vector<Event> events;
                events.push_back({0, 0, head[0], head[1]});
                for (int tick = 3; tick <= 24; ++tick) {
                    const float t = float(tick - 3) / 21.0f;
                    events.push_back({tick, 2, head[0] + 28.0f * t, head[1] + 12.0f * t});
                }
                events.push_back({36, 1, head[0] + 28.0f, head[1] + 12.0f});
                const int totalTicks = 72;
                const int frames = totalTicks * hz / 30;
                std::vector<std::vector<Event>> at(frames + 1);
                for (const auto& event : events) {
                    const int frame = event.tick * hz / 30;
                    at[frame].push_back(event);
                }
                // Down at zero is applied after the clock was established by the
                // Session constructor, matching the reference web event timing.
                for (const auto& event : at[0])
                    s.touchCss(event.action, event.x, event.y, nsAt(0, hz));
                std::vector<ClockSnapshot> snapshots;
                const int captureTicks[] = {36, 42, 54, 72};
                for (int frame = 1; frame <= frames; ++frame) {
                    for (const auto& event : at[frame])
                        s.touchCss(event.action, event.x, event.y, nsAt(frame, hz));
                    s.sim.advance(nsAt(frame, hz));
                    const int tick = frame * 30 / hz;
                    if (frame * 30 % hz == 0 && std::find(std::begin(captureTicks), std::end(captureTicks), tick) != std::end(captureTicks))
                        snapshots.push_back({tick, capture(s.sim)});
                }
                check(int(snapshots.size()) == 4, "clock." + std::to_string(hz) + ".snapshots",
                      "count=" + std::to_string(snapshots.size()));
                check(allFinite(s.sim), "clock." + std::to_string(hz) + ".finite", "all meshes finite");
                return snapshots;
            };
            const auto baseline = runClock(60);
            const auto at120 = runClock(120);
            const auto at150 = runClock(150);
            for (const auto* candidate : {&at120, &at150}) {
                const int hz = candidate == &at120 ? 120 : 150;
                double worstMesh = 0.0, worstPose = 0.0;
                for (size_t i = 0; i < baseline.size(); ++i) {
                    const double meshDelta = maxMeshDelta(baseline[i].state, (*candidate)[i].state);
                    const double poseDelta = maxPoseDelta(baseline[i].state.pose, (*candidate)[i].state.pose);
                    worstMesh = std::max(worstMesh, meshDelta);
                    worstPose = std::max(worstPose, poseDelta);
                    metric("clock", std::to_string(hz) + "_vs_60_tick" + std::to_string(baseline[i].tick) + "_mesh", meshDelta);
                    metric("clock", std::to_string(hz) + "_vs_60_tick" + std::to_string(baseline[i].tick) + "_pose", poseDelta);
                }
                check(worstMesh < 0.25, "clock." + std::to_string(hz) + ".mesh_matches_60",
                      "max mesh delta=" + fmt(worstMesh, 4) + " world over 2.4s");
                check(worstPose < 0.02, "clock." + std::to_string(hz) + ".pose_matches_60",
                      "max pose delta=" + fmt(worstPose, 5));
            }
            check(baseline.front().state.debug.pawSide == 0, "clock.scenario_is_head_not_paw",
                  "pawSide at t=1.2=" + std::to_string(baseline.front().state.debug.pawSide));
        }

        // ---- Input FIFO / timestamp latch regressions ------------------------
        // These cases were verified separately by the render owner in
        // /tmp/mera_queue_test.cpp and are kept here so the normal QA report
        // covers boundary latching, cancel, long-frame backfill, idle wake and
        // reset. An event exactly at a tick boundary is deferred to the next
        // physical tick; events at or behind the simulated clock apply now.
        {
            Session s(false);
            const int64_t T = nsAt(1, 60);
            s.sim.touch(0, 285.0f, 315.0f, T); // queued; T is after clock 0
            s.sim.advance(T);                  // ticks 1,2; tick at T does not use it
            check(!s.sim.debug().pointerActive, "queue.boundary.down_deferred");
            s.sim.touch(2, 300.0f, 315.0f, T); // queued behind the unconsumed down
            s.sim.touch(1, 300.0f, 315.0f, T); // up queued behind both
            s.sim.advance(nsAt(2, 60));        // tick 3 consumes down, move, up
            auto d = s.sim.debug();
            check(!d.pointerActive && !d.pointerDragging, "queue.boundary.fifo_up_no_revival",
                  "active=" + std::to_string(d.pointerActive) + " dragging=" + std::to_string(d.pointerDragging));
            s.sim.advance(nsAt(3, 60));
            check(!s.sim.debug().pointerActive, "queue.boundary.stays_released");
        }
        {
            Session s(false);
            const int64_t t1 = nsAt(1, 60);
            s.sim.touch(0, 285.0f, 315.0f, t1);
            s.sim.touch(2, 290.0f, 315.0f, t1);
            s.sim.touch(3, 290.0f, 315.0f, t1);
            s.sim.touch(0, 269.0f, 750.0f, nsAt(2, 60)); // later new gesture
            s.sim.advance(nsAt(2, 60));                    // tick 3: down/move/cancel
            auto d = s.sim.debug();
            check(!d.pointerActive, "queue.cancel.cancelled_gesture_released");
            s.sim.advance(nsAt(3, 60));                    // tick 5 consumes later down
            d = s.sim.debug();
            check(d.pointerActive && d.pawSide == -1, "queue.cancel.keeps_later_gesture",
                  "active=" + std::to_string(d.pointerActive) + " pawSide=" + std::to_string(d.pawSide));
            s.sim.advance(nsAt(4, 60));
            d = s.sim.debug();
            check(d.pointerActive && d.pawSide == -1, "queue.cancel.later_gesture_stable",
                  "active=" + std::to_string(d.pointerActive) + " pawSide=" + std::to_string(d.pawSide));
        }
        {
            Session s(false);
            const int64_t t = nsAt(1, 60);
            s.sim.touch(0, 269.0f, 750.0f, t);
            s.sim.touch(2, 250.0f, 760.0f, t);
            s.sim.touch(3, 250.0f, 760.0f, t);
            s.sim.advance(nsAt(2, 60));
            const DebugState d = s.sim.debug();
            check(!d.pointerActive && !d.pawActive && d.pawSide == 0, "queue.cancel.same_tick_clears_paw",
                  "active=" + std::to_string(d.pointerActive) + " pawActive=" + std::to_string(d.pawActive) +
                  " side=" + std::to_string(d.pawSide));
        }
        {
            Session s(false);
            for (int f = 1; f <= 30; ++f) s.sim.advance(nsAt(f, 60));
            int64_t now = nsAt(30, 60) + 500'000'000LL;
            s.sim.touch(0, 285.0f, 315.0f, now);
            const int jump = s.sim.advance(now);
            check(jump == 6, "queue.longframe.capped_to_6", "steps=" + std::to_string(jump));
            check(!s.sim.debug().pointerActive, "queue.longframe.event_not_backfilled");
            s.sim.advance(now + nsAt(1, 60));
            check(s.sim.debug().pointerActive, "queue.longframe.event_next_tick");
        }
        {
            Simulation s;
            s.advance(0);
            for (int f = 1; f <= 180; ++f) s.advance(nsAt(f, 60));
            DebugState d = s.debug();
            check(d.sleeping && d.stepsLastAdvance == 0, "queue.idle.sleeps",
                  "sleeping=" + std::to_string(d.sleeping) + " stepsLast=" + std::to_string(d.stepsLastAdvance));
            const int64_t t = nsAt(180, 60);
            s.touch(0, 285.0f, 315.0f, t);
            const int steps = s.advance(t + nsAt(1, 60));
            d = s.debug();
            check(!d.sleeping && steps > 0 && d.pointerActive, "queue.idle.wakes_with_physics",
                  "sleeping=" + std::to_string(d.sleeping) + " steps=" + std::to_string(steps) +
                  " active=" + std::to_string(d.pointerActive));
        }
        {
            Session s(false);
            s.sim.touch(0, 285.0f, 315.0f, nsAt(10, 60));
            s.sim.reset();
            s.sim.advance(0);
            s.sim.advance(nsAt(20, 60));
            check(!s.sim.debug().pointerActive, "queue.reset.clears_pending_input");
        }

        // ---- Long frames: 50 ms catch-up cap, no debt carry-over ------------
        {
            Session s(false);
            const auto head = cssOfWorld(s.camera, 285.0f, 315.0f);
            s.touchCss(0, head[0], head[1], 0);
            for (int f = 1; f <= 30; ++f) s.sim.advance(nsAt(f));
            const int before = s.sim.debug().stepsTotal;
            int64_t now = nsAt(30);
            now += 500'000'000;
            const int jump = s.sim.advance(now);
            const DebugState jumpDebug = s.sim.debug();
            check(jump > 0 && jump <= 6, "longframe.500ms.capped_to_6",
                  "steps=" + std::to_string(jump) + " reportedLast=" + std::to_string(jumpDebug.stepsLastAdvance));
            check(jumpDebug.stepsTotal - before == jump, "longframe.stepsTotal_consistent",
                  "deltaTotal=" + std::to_string(jumpDebug.stepsTotal - before));
            const double jumpDisp = maxDisplacementAll(s.sim);
            check(allFinite(s.sim) && jumpDisp < 120.0, "longframe.no_explosion",
                  "maxDisp=" + fmt(jumpDisp, 2));
            now += nsAt(1);
            const int resume = s.sim.advance(now);
            check(resume > 0 && resume <= 2, "longframe.no_catchup_debt_after_jump",
                  "next regular frame steps=" + std::to_string(resume));
            for (int i = 0; i < 10; ++i) {
                now += nsAt(1);
                s.sim.advance(now);
            }
            check(s.sim.debug().stepsLastAdvance <= 2 && s.sim.debug().stepsLastAdvance > 0,
                  "longframe.resumes_regular_cadence", "stepsLast=" + std::to_string(s.sim.debug().stepsLastAdvance));
            for (int64_t gap : {int64_t(55'000'000), int64_t(200'000'000), int64_t(2'000'000'000)}) {
                now += gap;
                const int steps = s.sim.advance(now);
                check(steps > 0 && steps <= 6, "longframe.gap_" + std::to_string(gap / 1'000'000) + "ms.capped",
                      "steps=" + std::to_string(steps));
                now += nsAt(1);
                const int resumeSteps = s.sim.advance(now);
                check(resumeSteps > 0 && resumeSteps <= 2, "longframe.gap_" + std::to_string(gap / 1'000'000) + "ms.no_debt",
                      "next steps=" + std::to_string(resumeSteps));
            }
            for (int f = 0; f < 30; ++f) {
                now += nsAt(1);
                s.sim.advance(now);
            }
            check(allFinite(s.sim) && maxDisplacementAll(s.sim) < 120.0, "longframe.finite_after_recovery",
                  "maxDisp=" + fmt(maxDisplacementAll(s.sim), 2));
        }

        // ---- Rebound stability: head and paw springs over 8 s ----------------
        {
            Session s(false);
            const auto head = cssOfWorld(s.camera, 285.0f, 315.0f);
            s.touchCss(0, head[0], head[1], 0);
            for (int f = 1; f <= 30; ++f) s.sim.advance(nsAt(f));
            for (int f = 31; f <= 60; ++f) {
                const float t = float(f - 30) / 30.0f;
                s.touchCss(2, head[0] + 28.0f * t, head[1] + 12.0f * t, nsAt(f));
                s.sim.advance(nsAt(f));
            }
            s.touchCss(1, head[0] + 28.0f, head[1] + 12.0f, nsAt(60));
            double peak = 0.0, at1 = 0.0, at2 = 0.0, at4 = 0.0, at8 = 0.0;
            bool finite = true;
            double worstAbsHead = 0.0;
            for (int f = 61; f <= 540; ++f) {
                s.sim.advance(nsAt(f));
                const double disp = maxDisplacementAll(s.sim);
                peak = std::max(peak, disp);
                finite = finite && allFinite(s.sim);
                if (f == 120) at1 = disp;
                if (f == 180) at2 = disp;
                if (f == 300) at4 = disp;
                if (f == 540) at8 = disp;
                const DebugState d = s.sim.debug();
                worstAbsHead = std::max({worstAbsHead, std::abs(double(d.headX)), std::abs(double(d.headY)),
                                         std::abs(double(d.headRot))});
            }
            const DebugState end = s.sim.debug();
            check(finite, "rebound.head.finite", "all 540 post-release steps finite");
            check(at8 < 6.0 && at8 < peak + 2.0, "rebound.head.settles_without_growth",
                  "at1s=" + fmt(at1, 2) + " at2s=" + fmt(at2, 2) + " at4s=" + fmt(at4, 2) +
                  " at8s=" + fmt(at8, 2) + " peak=" + fmt(peak, 2));
            check(std::abs(end.headX) < 0.05f && std::abs(end.headY) < 0.05f &&
                  std::abs(end.headRot) < 0.002f, "rebound.head.spring_returns_to_rest",
                  "headX=" + fmt(end.headX, 4) + " headY=" + fmt(end.headY, 4) +
                  " rot=" + fmt(end.headRot, 5) + " worstAbs=" + fmt(worstAbsHead, 3));
            metric("rebound", "head.peakDisp", peak);
            metric("rebound", "head.at1s", at1);
            metric("rebound", "head.at2s", at2);
            metric("rebound", "head.at4s", at4);
            metric("rebound", "head.at8s", at8);
        }
        {
            Session s(false);
            const auto paw = cssOfWorld(s.camera, 269.0f, 750.0f);
            s.touchCss(0, paw[0], paw[1], 0);
            for (int f = 1; f <= 35; ++f) {
                const float t = std::min(1.0f, float(f - 1) / 20.0f);
                s.touchCss(2, paw[0] - 70.0f * t, paw[1] + 28.0f * t, nsAt(f));
                s.sim.advance(nsAt(f));
            }
            s.touchCss(1, paw[0] - 70.0f, paw[1] + 28.0f, nsAt(35));
            double peak = 0.0, at4 = 0.0, at8 = 0.0;
            bool finite = true;
            for (int f = 36; f <= 515; ++f) {
                s.sim.advance(nsAt(f));
                const double disp = maxDisplacement(s.sim, mera::model::Limbs);
                peak = std::max(peak, disp);
                finite = finite && allFinite(s.sim);
                if (f == 275) at4 = disp;
                if (f == 515) at8 = disp;
            }
            const DebugState d = s.sim.debug();
            check(finite, "rebound.paw.finite", "480 post-release steps finite");
            check(!d.pawActive && d.pawGrab < 0.15f && d.pawPull < 0.15f, "rebound.paw.spring_returns",
                  "grab=" + fmt(d.pawGrab, 3) + " pull=" + fmt(d.pawPull, 3) + " anger=" + fmt(d.pawAnger, 3));
            check(at8 < 6.0, "rebound.paw.settles", "at4s=" + fmt(at4, 2) + " at8s=" + fmt(at8, 2) +
                  " peak=" + fmt(peak, 2));
            metric("rebound", "paw.peakLimbDisp", peak);
            metric("rebound", "paw.at4s", at4);
            metric("rebound", "paw.at8s", at8);
        }

        // ---- 120 Hz paw drag: every frame must change (no alternating hold) --
        {
            Session s(false);
            const auto paw = cssOfWorld(s.camera, 269.0f, 750.0f);
            s.touchCss(0, paw[0], paw[1], 0);
            auto previous = std::vector<float>(s.sim.mesh(mera::model::Limbs).positions.begin(),
                                               s.sim.mesh(mera::model::Limbs).positions.end());
            std::vector<double> deltas;
            std::vector<int> zeroFrames;
            int zeroRun = 0, maxZeroRun = 0, stepSum = 0;
            const int hz = 120;
            for (int frame = 1; frame <= 130; ++frame) {
                const float t = float(frame) / 60.0f;
                s.touchCss(2, paw[0] + 6.0f * std::sin(t * 2.0f * float(kPi) * 1.6f),
                           paw[1] + 3.0f * std::sin(t * 2.0f * float(kPi) * 1.1f), nsAt(frame, hz));
                stepSum += s.sim.advance(nsAt(frame, hz));
                const auto current = s.sim.mesh(mera::model::Limbs).positions;
                double delta = 0.0;
                for (size_t i = 0; i < current.size(); ++i)
                    delta = std::max(delta, std::abs(double(current[i]) - double(previous[i])));
                previous.assign(current.begin(), current.end());
                if (frame >= 31) {
                    deltas.push_back(delta);
                    if (delta < 1e-4) {
                        zeroRun++;
                        maxZeroRun = std::max(maxZeroRun, zeroRun);
                        zeroFrames.push_back(frame);
                    } else {
                        zeroRun = 0;
                    }
                }
            }
            const int samples = int(deltas.size());
            const double zeroRatio = samples ? double(zeroFrames.size()) / samples : 1.0;
            check(!zeroFrames.empty() || (samples > 0), "paw120.samples_present", "samples=" + std::to_string(samples));
            check(zeroRatio <= 0.1, "paw120.no_alternating_freeze",
                  "staticFrames=" + std::to_string(zeroFrames.size()) + "/" + std::to_string(samples) +
                  " maxRun=" + std::to_string(maxZeroRun) + " firstZero=" +
                  (zeroFrames.empty() ? std::string("-") : std::to_string(zeroFrames.front())));
            check(s.sim.debug().pawActive, "paw120.remains_attached", "pawActive=" +
                  std::to_string(s.sim.debug().pawActive) + " side=" + std::to_string(s.sim.debug().pawSide));
            metric("paw120", "staticFrames", double(zeroFrames.size()));
            metric("paw120", "samples", double(samples));
            metric("paw120", "maxStaticRun", double(maxZeroRun));
            metric("paw120", "averageStepsPerFrame", double(stepSum) / 130.0);
            if (!zeroFrames.empty()) {
                std::cerr << "paw120 static frames:";
                for (int frame : zeroFrames) std::cerr << " " << frame;
                std::cerr << "\n";
            }
        }

        // Android timestamps have millisecond resolution. A new down can
        // follow a cancel in the same millisecond, even on a different part.
        for (const bool queued : {false, true}) {
            Session s;
            const auto t = queued ? nsAt(1) : 0;
            s.sim.touch(0, 285.0f, 315.0f, t);
            s.sim.touch(3, 285.0f, 315.0f, t);
            s.sim.touch(0, 269.0f, 750.0f, t);
            s.sim.advance(nsAt(2));
            const auto d = s.sim.debug();
            check(d.pointerActive && d.pawSide == -1, queued ?
                "queue.cancel.same_time_new_down" : "immediate.cancel.same_time_new_down");
        }
        {
            Session idle, awake(false);
            double maxDelta = 0.0, movement = 0.0;
            std::vector<float> first;
            for (int frame = 1; frame <= 190; ++frame) {
                idle.sim.advance(nsAt(frame));
                awake.sim.advance(nsAt(frame));
                if (frame < 110) continue;
                for (int part : {mera::model::Tail, mera::model::Ears, mera::model::Ahoge}) {
                    const auto& a = idle.sim.mesh(part).positions;
                    const auto& b = awake.sim.mesh(part).positions;
                    if (part == mera::model::Tail && first.empty()) first = a;
                    for (size_t i = 0; i < a.size(); ++i) {
                        maxDelta = std::max(maxDelta, std::abs(double(a[i]) - b[i]));
                        if (part == mera::model::Tail)
                            movement = std::max(movement, std::abs(double(a[i]) - first[i]));
                    }
                }
            }
            check(idle.sim.debug().sleeping && movement > 0.2 && maxDelta < 0.01,
                  "idle.sleep_keeps_secondary_motion", "tail travel=" + fmt(movement) +
                  " max delta vs awake=" + fmt(maxDelta));
        }

        // ---- CPU latency microbenchmark --------------------------------------
        std::ostringstream bench;
        bench.imbue(std::locale::classic());
        if (benchmark) {
            bench << "[\n";
            bool firstBench = true;
            const auto runBench = [&](const char* name, int hz, bool drag) {
                Session s(false);
                const auto head = cssOfWorld(s.camera, 380.0f, 300.0f);
                if (drag) s.touchCss(0, head[0], head[1], 0);
                const int warmup = 120;
                const int frames = int(10.0 * hz); // 10 s of frame time
                std::vector<double> advanceUs, touchUs, totalUs;
                advanceUs.reserve(frames);
                touchUs.reserve(frames);
                totalUs.reserve(frames);
                double steps = 0.0;
                for (int frame = 1; frame <= warmup + frames; ++frame) {
                    const int64_t now = nsAt(frame, hz);
                    const auto a = std::chrono::steady_clock::now();
                    if (drag) {
                        const float t = float(frame) / float(hz);
                        s.touchCss(2, head[0] + 14.0f * std::sin(t * 2.0f * 3.14159265358979323846f * 0.8f),
                                   head[1] + 7.0f * std::sin(t * 2.0f * 3.14159265358979323846f * 0.6f), now);
                    }
                    const auto b = std::chrono::steady_clock::now();
                    const int stepped = s.sim.advance(now);
                    const auto c = std::chrono::steady_clock::now();
                    if (frame > warmup) {
                        advanceUs.push_back(std::chrono::duration<double, std::micro>(c - b).count());
                        touchUs.push_back(std::chrono::duration<double, std::micro>(b - a).count());
                        totalUs.push_back(std::chrono::duration<double, std::micro>(c - a).count());
                        steps += stepped;
                    }
                }
                if (!firstBench) bench << ",\n";
                firstBench = false;
                writeBench(bench, name, hz, warmup, frames, drag, advanceUs, touchUs, totalUs, steps / frames);
                check(allFinite(s.sim), std::string("bench.") + name + ".finite", "finite after 10 s");
            };
            runBench("idle_60", 60, false);
            runBench("idle_120", 120, false);
            runBench("idle_150", 150, false);
            runBench("drag_60", 60, true);
            runBench("drag_120", 120, true);
            runBench("drag_150", 150, true);
            bench << "\n  ]";
        } else {
            bench << "null";
        }

        // ---- Summary --------------------------------------------------------
        int failed = 0;
        for (const auto& item : checks) if (!item.ok) failed++;
        std::cout << "\n" << (checks.size() - failed) << "/" << checks.size() << " host checks passed\n";
        std::filesystem::create_directories(output.parent_path());
        std::ofstream out(output);
        if (!out) throw std::runtime_error("Cannot write " + output.string());
        out << std::setprecision(10) << "{\n  \"schema\": 1,\n  \"generator\": \"native-core-qa\",\n"
            << "  \"summary\": {\"total\": " << checks.size() << ", \"failed\": " << failed
            << ", \"ok\": " << (failed == 0 ? "true" : "false") << "},\n  \"checks\": [\n";
        for (size_t i = 0; i < checks.size(); ++i) {
            out << "    {\"name\":" << jsonQuote(checks[i].name) << ",\"ok\":"
                << (checks[i].ok ? "true" : "false") << ",\"detail\":" << jsonQuote(checks[i].detail) << "}"
                << (i + 1 == checks.size() ? "\n" : ",\n");
        }
        out << "  ],\n  \"metrics\": [\n";
        for (size_t i = 0; i < metrics.size(); ++i) {
            out << "    {\"group\":" << jsonQuote(metrics[i].group) << ",\"name\":" << jsonQuote(metrics[i].name)
                << ",\"value\":" << (std::isfinite(metrics[i].value) ? fmt(metrics[i].value, 6) : "null") << "}"
                << (i + 1 == metrics.size() ? "\n" : ",\n");
        }
        out << "  ],\n  \"benchmark\": " << bench.str() << "\n}\n";
        std::cout << "Wrote " << output << "\n";
        return failed == 0 ? 0 : 1;
    } catch (const std::exception& e) {
        std::fprintf(stderr, "native-core-qa: %s\n", e.what());
        return 2;
    }
}
