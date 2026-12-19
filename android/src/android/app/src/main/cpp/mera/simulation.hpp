// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include <array>
#include <cstdint>
#include <memory>
#include <vector>

namespace mera {

// One PBD cloth grid. Both arrays are row-major (row * (cols + 1) + col) and
// store x,y pairs, matching the JS SoftMesh layout.
struct Mesh {
    int cols = 0;
    int rows = 0;
    std::vector<float> rest;
    std::vector<float> positions;
};

// Render-side animation state at the end of advance(). The expression values
// are the final renderMood() result (including paw reactions) before the
// renderer's own GPU-atlas smoothing.
struct Pose {
    float breathScale = 1.0f;
    float pivotX = 0.0f;
    float pivotY = 0.0f;
    // Face-mesh affine at (364,500), span 22, as used by the expression atlas.
    std::array<float, 6> affine{1.0f, 0.0f, 0.0f, 1.0f, 0.0f, 0.0f};
    float poutFace = 0.0f;
    float eyes = 0.0f;
    float poutBlink = 0.0f;
    float pawBlush = 0.0f;
    float pawShyMarks = 0.0f;
};

// Extra read-only values for conformance probes. Not needed by the renderer.
struct DebugState {
    int stepsLastAdvance = 0;
    int stepsTotal = 0;
    bool sleeping = false;
    bool idleSleepEnabled = true;

    bool pointerActive = false;
    bool pointerDragging = false;
    float pointerX = 0.0f;
    float pointerY = 0.0f;
    float pointerPress = 0.0f;
    float pointerSpeed = 0.0f;
    float pointerCssSpeed = 0.0f;

    int pawSide = 0;            // -1 left, +1 right, 0 none
    bool pawContact = false;
    bool pawActive = false;
    float pawEnjoy = 0.0f;
    float pawShy = 0.0f;
    float pawAnger = 0.0f;
    float pawGrab = 0.0f;
    float pawPull = 0.0f;

    float headX = 0.0f;
    float headY = 0.0f;
    float headRot = 0.0f;
    float earL = 0.0f;
    float earR = 0.0f;
    float tailAngle = 0.0f;
    float tailDown = 0.0f;
    float tailRoot = 0.0f;
    float tailAmount = 0.0f;

    float fast = 0.0f;
    float fastAmt = 0.0f;
    float tail = 0.0f;
    float tailAmt = 0.0f;
    float pout = 0.0f;
    bool poutEyes = false;

    float worldPerCss = 1.0f;
    float unitsPerDp = 1.0f;

    int pointerZone = 0;        // PointerState::Zone: none/head/ear-left/ear-right/tail/body/paw
    int hitPartAtPointer = -1;  // model::Part under the pointer, -1 if none
    int pawPhase = 0;           // PawReaction::Phase: idle/held/pet/pull/rebound
    float interpolation = 1.0f; // render alpha between the last two 120 Hz ticks
};

// Single-owner simulation: every member runs on the EGL/render thread.
// Coordinates are the 1280x900 authored world. Physics and all control state
// (pointer press/motion, paw pull, head spring, tail dodge, reactions, mood)
// advance on a fixed 120 Hz tick, with rates normalised by the tick dt. Mesh
// and Pose output is interpolated between the last two ticks at the frame time
// so 120/150 Hz displays stay smooth without changing the fixed-step state.
class Simulation {
public:
    Simulation();
    ~Simulation();
    Simulation(const Simulation&) = delete;
    Simulation& operator=(const Simulation&) = delete;
    Simulation(Simulation&&) noexcept;
    Simulation& operator=(Simulation&&) noexcept;

    // action: 0 down, 1 up, 2 move, 3 cancel. timeNs shares a monotonic clock
    // with advance(). Coordinates are already inverse-transformed from screen.
    // Events are FIFO. A queued event takes effect on the first 120 Hz tick
    // whose timestamp is strictly greater than timeNs (an event exactly on a
    // tick boundary applies on the next tick), so 60/120/150 Hz frames consume
    // identical ticks. An event already at or behind the simulated clock, with
    // nothing older queued, applies immediately and is used by the next tick.
    // Delivery order is preserved: a cancel never overtakes an earlier
    // down/move, and a down delivered after a cancel (even with the same
    // timestamp) stays queued and starts the next gesture. reset() discards
    // all un-applied input.
    void touch(int action, float worldX, float worldY, int64_t timeNs);

    // Advances to frameTimeNs with a capped catch-up (at most 50 ms / 6 physics
    // steps). Returns how many full 120 Hz physics steps actually ran; while
    // idle-sleeping this is 0 even though clocks and the light idle sway keep
    // animating. The first call establishes the clock and returns 0. Touch
    // timestamps share this absolute clock; skipped catch-up time is added to
    // the time origin so event timestamps never drift after a pause, and a due
    // input is consumed by the first simulated tick strictly after it.
    int advance(int64_t frameTimeNs);

    // Empty for static Shadow and for the four GPU-atlas-only expression grids
    // (FacePout, EyesOpen, EyesPout, EyesClosed). Face is kept for its affine.
    const Mesh& mesh(int part) const;

    Pose pose() const;
    DebugState debug() const;

    // 1280 * display density / view width (fast-pet and finger-radius scale).
    void setWorldPerCss(float value);

    // Screen bounds in un-breathing world coordinates plus density / camera.scale.
    // Optional; without it the 1280x900 world and worldPerCss are used.
    void setViewport(float left, float top, float right, float bottom, float unitsPerDp);

    // Idle sleep is on by default: after input, springs, paw and tail dodge
    // settle, the body/paw/expression physics stops while breath/expression
    // clocks and the light idle sway of tail, ears, ahoge and hair continue
    // (so they never freeze at an offset or jump when waking). A touch wakes
    // full physics on its due tick. advance() reports 0 physics steps while
    // sleeping.
    void setIdleSleep(bool enabled);
    void reset();

    static constexpr int physicsHz = 120;

private:
    struct Impl;
    std::unique_ptr<Impl> impl_;
};

} // namespace mera
