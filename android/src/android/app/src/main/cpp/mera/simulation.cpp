// SPDX-License-Identifier: GPL-3.0-or-later
#include "simulation.hpp"

#include "model_generated.hpp"

#include <algorithm>
#include <array>
#include <cmath>
#include <cstdint>
#include <limits>
#include <utility>

namespace mera {
namespace {

using namespace model;

constexpr double kPi = 3.14159265358979323846;
constexpr double kStep = 1.0 / 120.0;       // fixed physics step
constexpr int kMaxSteps = 6;                // 50 ms catch-up, as the JS frame cap
constexpr int kIterations = 4;
constexpr int64_t kMaxCatchUpNs = 50000000; // 50 ms, the JS frame cap
constexpr int64_t kInputTimeEpsilonNs = 100; // covers ns/accumulated-time rounding
constexpr double kIdleSleepDelay = 1.5;

struct Defaults {
    double gravity = 0.0;
    double damping = 0.04;
    double maxSpeed = 5200.0;
    double kStruct = 0.3;
    double kShear = 0.5;
    double kBend = 0.12;
    double kArea = 0.4;
    double pressForce = 46.0;
    double friction = 0.34;
    double radius = 46.0;
    double maxPush = 30.0;
    double breathAmp = 0.012;
    double breathSpeed = 0.55;
    double followHair = 0.72;
    double followEars = 0.55;
    double followTail = 0.5;
    double followAhoge = 0.55;
    double earTipLag = 0.18;
    double ahogeTipLag = 0.14;
    double tailTipLag = 0.2;
    double hairTipLag = 0.28;
    double hairSway = 1.0;
    double earFold = 1.0;
    double tailPet = 1.0;
    double fastPet = 1.0;
    double expressionPreview = 0.0;
    double eyePreview = 0.0;
};
constexpr Defaults P{};

constexpr double BODY_PIVOT_Y = 620.0;
constexpr double HEAD_ZONE_TOP = 600.0;
constexpr double HEAD_ZONE_BOTTOM = 720.0;
constexpr double EAR_SPLIT_X = 364.0;
constexpr double PAW_SPLIT_X = 364.0;
constexpr double TAIL_PIVOT_X = 485.0;
constexpr double TAIL_PIVOT_Y = 735.0;
constexpr double PAW_CENTER = 364.0;
constexpr double PAW_ROOT_Y = 680.0;
constexpr double PAW_TOE_Y = 780.0;
constexpr double PAW_MAX_STRETCH = 86.0;
constexpr double PAW_REGRAB_STRETCH = 94.0;
constexpr double TAU = 6.28318530717958647692;

double clampd(double v, double lo, double hi) {
    return v < lo ? lo : (v > hi ? hi : v);
}

double unit(double v) {
    return clampd(v, 0.0, 1.0);
}

double smooth(double t) {
    t = unit(t);
    return t * t * (3.0 - 2.0 * t);
}

struct PointerState {
    enum Zone : int { None = 0, Head, EarLeft, EarRight, Tail, Body, Paw };

    bool active = false;
    bool dragging = false;
    double x = 640.0, y = 288.0;
    double lastTickX = 640.0, lastTickY = 288.0;
    double vx = 0.0, vy = 0.0;
    double radius = P.radius;
    double press = 0.0;
    double targetPress = 0.0;
    double speed = 0.0;
    double cssSpeed = 0.0;
    double eventSpeed = 0.0;
    double inX = 0.0, inY = 1.0;
    int zone = None;
    int64_t lastEventNs = 0;
    int64_t lastMoveNs = 0;
    bool hasEventTime = false;
    double lastCssX = 0.0, lastCssY = 0.0;
    bool hasMove = false;

    bool onHead() const { return zone == Head || zone == EarLeft || zone == EarRight; }
};

struct MoodState {
    double fast = 0.0;
    double fastClock = 0.0;
    double fastHold = 0.0;
    double fastAmt = 0.0;
    double eyes = 0.0;
    double tail = 0.0;
    double tailAmt = 0.0;
    double pout = 0.0;
    double poutBlink = 0.0;
    double poutFace = 0.0;
    bool poutEyes = false;
    double earL = 0.0;
    double earR = 0.0;
    double speed = 0.0;
    double cssSpeed = 0.0;
};

struct HeadState {
    double x = 0.0, y = 0.0, rot = 0.0;
    double vx = 0.0, vy = 0.0, vrot = 0.0;
    double tx = 0.0, ty = 0.0, trot = 0.0;
    double active = 0.0;
};

struct RenderMood {
    double eyes = 0.0;
    double poutFace = 0.0;
    double poutBlink = 0.0;
    double pawBlush = 0.0;
    double pawShyMarks = 0.0;
    double pawClosure = 0.0;
    double pawAnger = 0.0;
    bool poutEyes = false;
};

struct EyeState {
    double alpha[PartCount]{};
    // Squash is only needed by the SVG/flat fallback; the native atlas path
    // always has a face affine, but keep the same values for tests.
    double squashY[PartCount]{};
    double squashS[PartCount]{};
};

struct Constraint {
    int a = 0, b = 0;
    double rest = 0.0;
    int kind = 0;
};

struct Triangle {
    int a = 0, b = 0, c = 0;
    double rest = 0.0;
};

struct SoftMesh {
    int part = -1;
    bool present = false;
    int cols = 0, rows = 0;
    double bx = 0.0, by = 0.0, dx = 0.0, dy = 0.0;

    std::vector<double> rest;
    std::vector<double> pos;
    std::vector<double> prev;
    std::vector<double> target;
    std::vector<double> tweight;
    std::vector<double> pin;
    std::vector<double> freeWeight;
    std::vector<double> rootT;
    std::vector<double> dodge;                // tail only: x,y applied offsets
    std::vector<int> pinIndices;
    std::vector<int> bodyStencil;             // 4 body vertex indices per particle
    std::vector<double> bodyStencilW;         // tx,ty per particle
    std::vector<Constraint> constraints;
    std::vector<Triangle> triangles;

    double touchScale = 1.0;
    double pressScale = 1.0;
    double tipFlow = 0.0;
    double kScale = 1.0;
    double clampScale = 1.0;
    double followBase = 0.0;
    double tipLag = 0.0;
    bool isBody = false;
    bool isEars = false;
    bool isTail = false;
    bool isLimbs = false;
    bool isFace = false;

    Mesh out;
    std::vector<float> snapPrev;
    std::vector<float> snapCurr;

    int count() const { return (cols + 1) * (rows + 1); }

    void initGeometry(int p, double cell, double pad) {
        part = p;
        present = true;
        const Rect& b = model::bounds[p];
        bx = b.x - pad;
        by = b.y - pad;
        const double bw = b.w + pad * 2.0;
        const double bh = b.h + pad * 2.0;
        cols = std::max(2, static_cast<int>(std::lround(bw / cell)));
        rows = std::max(2, static_cast<int>(std::lround(bh / cell)));
        dx = bw / cols;
        dy = bh / rows;
        const int n = count();
        rest.resize(n * 2);
        pos.resize(n * 2);
        prev.resize(n * 2);
        target.resize(n * 2);
        tweight.assign(n, 0.0);
        pin.assign(n, 0.0);
        freeWeight.assign(n, 1.0);
        rootT.assign(n, 0.0);
        out.cols = cols;
        out.rows = rows;
        out.rest.resize(n * 2);
        out.positions.resize(n * 2);

        for (int r = 0; r <= rows; ++r) {
            for (int c = 0; c <= cols; ++c) {
                const int i = r * (cols + 1) + c;
                const double x = bx + c * dx;
                const double y = by + r * dy;
                rest[2 * i] = x;
                rest[2 * i + 1] = y;
            }
        }
        pos = rest;
        prev = rest;
        target = rest;

        constraints.clear();
        constraints.reserve((cols + 1) * rows + (rows + 1) * cols + 2 * rows * cols +
                            std::max(0, cols - 1) * (rows + 1) + (cols + 1) * std::max(0, rows - 1));
        const auto add = [&](int a, int b, int kind) {
            const double ddx = rest[2 * b] - rest[2 * a];
            const double ddy = rest[2 * b + 1] - rest[2 * a + 1];
            constraints.push_back({a, b, std::sqrt(ddx * ddx + ddy * ddy), kind});
        };
        for (int r = 0; r <= rows; ++r) {
            for (int c = 0; c <= cols; ++c) {
                const int i = r * (cols + 1) + c;
                if (c < cols) add(i, i + 1, 0);
                if (r < rows) add(i, i + cols + 1, 0);
                if (c < cols && r < rows) {
                    add(i, i + cols + 2, 1);
                    add(i + 1, i + cols + 1, 1);
                }
                if (c < cols - 1) add(i, i + 2, 2);
                if (r < rows - 1) add(i, i + 2 * (cols + 1), 2);
            }
        }

        triangles.clear();
        triangles.reserve(rows * cols * 2);
        const double restArea = dx * dy * 0.5;
        for (int r = 0; r < rows; ++r) {
            for (int c = 0; c < cols; ++c) {
                const int i00 = r * (cols + 1) + c;
                const int i10 = i00 + 1;
                const int i01 = i00 + cols + 1;
                const int i11 = i01 + 1;
                triangles.push_back({i00, i10, i01, restArea});
                triangles.push_back({i10, i11, i01, restArea});
            }
        }

        for (int i = 0; i < n; ++i) {
            out.rest[2 * i] = static_cast<float>(rest[2 * i]);
            out.rest[2 * i + 1] = static_cast<float>(rest[2 * i + 1]);
        }
        out.positions = out.rest;
        snapPrev = out.rest;
        snapCurr = out.rest;
    }

    void prepareBody() {
        isBody = true;
        const Rect& b = model::bounds[part];
        for (int i = 0; i < count(); ++i) {
            if (rest[2 * i + 1] > b.y + b.h * 0.93) pin[i] = 0.85;
        }
        finalizePins();
        snapPrev = out.rest;
        snapCurr = out.rest;
    }

    void prepareFollower(double follow, double lag, double touch, double press, double tipFlowValue,
                         double stiffness, double clampValue) {
        followBase = follow;
        tipLag = lag;
        touchScale = touch;
        pressScale = press;
        tipFlow = tipFlowValue;
        kScale = stiffness;
        clampScale = clampValue;
    }

    void finishFollower(const SoftMesh& body) {
        const int n = count();
        const Rect& b = model::bounds[part];
        std::vector<double> distance(n, 0.0);
        double maxDist = 1.0;
        for (int i = 0; i < n; ++i) {
            const double x = rest[2 * i];
            const double y = rest[2 * i + 1];
            double d = 0.0;
            switch (part) {
                case HairWings:
                case HairLocks: d = std::max(0.0, y - 200.0); break;
                case Ears: d = std::max(0.0, 420.0 - y); break;
                case Tail:
                    d = -std::hypot(x - 470.0, y - 760.0) + 800.0 - y * 0.15;
                    break;
                case Ahoge: d = std::max(0.0, 262.0 - y); break;
                default: break;
            }
            distance[i] = d;
            maxDist = std::max(maxDist, d);
        }
        for (int i = 0; i < n; ++i) rootT[i] = std::min(1.0, distance[i] / maxDist);

        bodyStencil.resize(n * 4);
        bodyStencilW.resize(n * 2);
        for (int i = 0; i < n; ++i) {
            sampleStencilIndices(body, rest[2 * i], rest[2 * i + 1], &bodyStencil[i * 4],
                                 &bodyStencilW[i * 2]);
        }

        if (part == Limbs) {
            for (int i = 0; i < n; ++i) {
                if (rest[2 * i + 1] > b.y + b.h * 0.75) pin[i] = std::max(pin[i], 0.6);
            }
        }
        if (part == Tail) dodge.assign(n * 2, 0.0);
        finalizePins();
    }

    void finalizePins() {
        const int n = count();
        pinIndices.clear();
        for (int i = 0; i < n; ++i) {
            if (pin[i] > 0.0) pinIndices.push_back(i);
            freeWeight[i] = pin[i] >= 1.0 ? 0.0 : 1.0 - pin[i];
        }
    }

    static void sampleStencilIndices(const SoftMesh& mesh, double x, double y, int* ids, double* txTy) {
        const double fx = (x - mesh.bx) / mesh.dx;
        const double fy = (y - mesh.by) / mesh.dy;
        const int col = std::max(0, std::min(mesh.cols - 1, static_cast<int>(std::floor(fx))));
        const int row = std::max(0, std::min(mesh.rows - 1, static_cast<int>(std::floor(fy))));
        txTy[0] = clampd(fx - col, 0.0, 1.0);
        txTy[1] = clampd(fy - row, 0.0, 1.0);
        const int stride = mesh.cols + 1;
        const int i = row * stride + col;
        ids[0] = i;
        ids[1] = i + 1;
        ids[2] = i + stride;
        ids[3] = i + stride + 1;
    }

    void sampleDisp(double x, double y, double& outX, double& outY) const {
        const double fx = (x - bx) / dx;
        const double fy = (y - by) / dy;
        const int col = std::max(0, std::min(cols - 1, static_cast<int>(std::floor(fx))));
        const int row = std::max(0, std::min(rows - 1, static_cast<int>(std::floor(fy))));
        const double tx = clampd(fx - col, 0.0, 1.0);
        const double ty = clampd(fy - row, 0.0, 1.0);
        const int stride = cols + 1;
        const int i = row * stride + col;
        const int ids[4] = {i, i + 1, i + stride, i + stride + 1};
        const double wx[4] = {(1 - tx) * (1 - ty), tx * (1 - ty), (1 - tx) * ty, tx * ty};
        outX = 0.0;
        outY = 0.0;
        for (int k = 0; k < 4; ++k) {
            const int id = ids[k];
            outX += (pos[2 * id] - rest[2 * id]) * wx[k];
            outY += (pos[2 * id + 1] - rest[2 * id + 1]) * wx[k];
        }
    }

    void sampleBodyDisp(const SoftMesh& body, int particle, double& outX, double& outY) const {
        const int* ids = &bodyStencil[particle * 4];
        const double tx = bodyStencilW[particle * 2];
        const double ty = bodyStencilW[particle * 2 + 1];
        const double wx[4] = {(1 - tx) * (1 - ty), tx * (1 - ty), (1 - tx) * ty, tx * ty};
        outX = 0.0;
        outY = 0.0;
        for (int k = 0; k < 4; ++k) {
            const int id = ids[k];
            outX += (body.pos[2 * id] - body.rest[2 * id]) * wx[k];
            outY += (body.pos[2 * id + 1] - body.rest[2 * id + 1]) * wx[k];
        }
    }

    void step(double h, const PointerState& pointer, bool useTouch) {
        const double g = P.gravity * h * h;
        const double damp = 1.0 - P.damping;
        const double cap = P.maxSpeed * h;
        const double capSq = cap * cap;
        const int n = count();

        for (int i = 0; i < n; ++i) {
            const double w = pin[i];
            if (w >= 1.0) {
                prev[2 * i] = pos[2 * i];
                prev[2 * i + 1] = pos[2 * i + 1];
                continue;
            }
            double vx = (pos[2 * i] - prev[2 * i]) * damp;
            double vy = (pos[2 * i + 1] - prev[2 * i + 1]) * damp;
            if (vx * vx + vy * vy > capSq || cap < 0.0) {
                const double sp = std::hypot(vx, vy);
                vx *= cap / sp;
                vy *= cap / sp;
            }
            prev[2 * i] = pos[2 * i];
            prev[2 * i + 1] = pos[2 * i + 1];
            pos[2 * i] += vx;
            pos[2 * i + 1] += vy + g;
            pos[2 * i] = clampd(pos[2 * i], -400.0, 1400.0);
            pos[2 * i + 1] = clampd(pos[2 * i + 1], -400.0, 1000.0);
        }

        const double structW = std::min(1.0, P.kStruct * kScale);
        const double shearW = std::min(1.0, P.kShear * kScale);
        const double bendW = std::min(1.0, P.kBend * kScale);
        for (int it = 0; it < kIterations; ++it) {
            solveDistance(structW, shearW, bendW);
            solveAreas(P.kArea);
            solvePins();
        }
        solveTargets();
        solvePins();
        if (useTouch && pointer.active) {
            touch(pointer);
            solveAreas(P.kArea);
            solveAreas(P.kArea);
            solvePins();
        }
        clampToTarget();
    }

    void solveDistance(double structW, double shearW, double bendW) {
        const double weights[3] = {structW, shearW, bendW};
        for (const Constraint& c : constraints) {
            const double w = weights[c.kind];
            if (w <= 0.0) continue;
            const double wa = freeWeight[c.a];
            const double wb = freeWeight[c.b];
            const double wsum = wa + wb;
            if (wsum <= 0.0) continue;
            const double ax = pos[2 * c.a], ay = pos[2 * c.a + 1];
            const double bxx = pos[2 * c.b], byy = pos[2 * c.b + 1];
            const double ddx = bxx - ax;
            const double ddy = byy - ay;
            double d = std::sqrt(ddx * ddx + ddy * ddy);
            if (d == 0.0) d = 1e-6;
            const double diff = (d - c.rest) / d * w;
            const double daX = ddx * diff;
            const double daY = ddy * diff;
            if (wa > 0.0) {
                const double share = wa / wsum;
                pos[2 * c.a] += daX * share;
                pos[2 * c.a + 1] += daY * share;
            }
            if (wb > 0.0) {
                const double share = wb / wsum;
                pos[2 * c.b] -= daX * share;
                pos[2 * c.b + 1] -= daY * share;
            }
        }
    }

    void solveAreas(double kArea) {
        if (!(kArea > 0.0)) return;
        for (const Triangle& t : triangles) {
            const double wa = freeWeight[t.a];
            const double wb = freeWeight[t.b];
            const double wc = freeWeight[t.c];
            if (wa + wb + wc <= 0.0) continue;
            const double ax = pos[2 * t.a], ay = pos[2 * t.a + 1];
            const double bxx = pos[2 * t.b], byy = pos[2 * t.b + 1];
            const double cx = pos[2 * t.c], cy = pos[2 * t.c + 1];
            const double area = ((bxx - ax) * (cy - ay) - (byy - ay) * (cx - ax)) * 0.5;
            const double diff = area - t.rest;
            if (std::abs(diff) < 1e-4) continue;
            const double gax = (byy - cy) * 0.5;
            const double gay = (cx - bxx) * 0.5;
            const double gbx = (cy - ay) * 0.5;
            const double gby = (ax - cx) * 0.5;
            const double gcx = (ay - byy) * 0.5;
            const double gcy = (bxx - ax) * 0.5;
            const double denom = wa * (gax * gax + gay * gay) + wb * (gbx * gbx + gby * gby) +
                                 wc * (gcx * gcx + gcy * gcy);
            if (denom < 1e-9) continue;
            const double lambda = (diff / denom) * std::min(1.0, kArea);
            if (!std::isfinite(lambda)) continue;
            pos[2 * t.a] -= lambda * gax * wa;
            pos[2 * t.a + 1] -= lambda * gay * wa;
            pos[2 * t.b] -= lambda * gbx * wb;
            pos[2 * t.b + 1] -= lambda * gby * wb;
            pos[2 * t.c] -= lambda * gcx * wc;
            pos[2 * t.c + 1] -= lambda * gcy * wc;
        }
    }

    void solveTargets() {
        const int n = count();
        for (int i = 0; i < n; ++i) {
            if (tweight[i] <= 0.0 || pin[i] >= 1.0) continue;
            const double w = tweight[i];
            pos[2 * i] += (target[2 * i] - pos[2 * i]) * w;
            pos[2 * i + 1] += (target[2 * i + 1] - pos[2 * i + 1]) * w;
        }
    }

    void solvePins() {
        for (int id : pinIndices) {
            const double w = std::min(1.0, pin[id]);
            pos[2 * id] += (rest[2 * id] - pos[2 * id]) * w;
            pos[2 * id + 1] += (rest[2 * id + 1] - pos[2 * id + 1]) * w;
        }
    }

    void touch(const PointerState& pointer) {
        if (pointer.press <= 0.001) return;
        const double r = pointer.radius;
        const double r2 = r * r;
        const double dentMax = std::min(P.maxPush, pointer.press * P.pressForce * 0.28);
        const int n = count();
        for (int i = 0; i < n; ++i) {
            if (pin[i] >= 1.0) continue;
            const double ddx = pos[2 * i] - pointer.x;
            const double ddy = pos[2 * i + 1] - pointer.y;
            const double d2 = ddx * ddx + ddy * ddy;
            if (d2 > r2) continue;
            const double d = std::sqrt(d2);
            const double denom = d > 1e-6 ? d : 1e-6;
            const double t = 1.0 - denom / r;
            const double falloff = smooth(t);
            if (pressScale > 0.0) {
                const double dent = dentMax * t * t * pressScale;
                pos[2 * i] += pointer.inX * dent;
                pos[2 * i + 1] += pointer.inY * dent;
            }
            if (pointer.dragging) {
                const double tipMul = 1.0 + tipFlow * rootT[i];
                const double fr = falloff * P.friction * touchScale * tipMul;
                const double capValue = P.maxPush * 0.6;
                double dx2 = pointer.vx * fr;
                double dy2 = pointer.vy * fr;
                const double len = std::hypot(dx2, dy2);
                if (len > capValue) {
                    dx2 *= capValue / len;
                    dy2 *= capValue / len;
                }
                pos[2 * i] += dx2;
                pos[2 * i + 1] += dy2;
            }
        }
    }

    void clampToTarget() {
        const double lim = std::max(1.0, P.maxPush * clampScale);
        const double limSq = lim * lim;
        const int n = count();
        for (int i = 0; i < n; ++i) {
            const double ddx = pos[2 * i] - target[2 * i];
            const double ddy = pos[2 * i + 1] - target[2 * i + 1];
            if (ddx * ddx + ddy * ddy > limSq) {
                const double s = lim / std::hypot(ddx, ddy);
                pos[2 * i] = target[2 * i] + ddx * s;
                pos[2 * i + 1] = target[2 * i + 1] + ddy * s;
            }
        }
    }

    void takeSnapshot() {
        std::swap(snapPrev, snapCurr);
        const int n = count();
        for (int i = 0; i < n; ++i) {
            snapCurr[2 * i] = static_cast<float>(pos[2 * i]);
            snapCurr[2 * i + 1] = static_cast<float>(pos[2 * i + 1]);
        }
    }

    void writeInterpolated(float alpha) {
        const int n = count();
        if (alpha >= 1.0f) {
            for (int i = 0; i < n * 2; ++i) out.positions[i] = snapCurr[i];
        } else if (alpha <= 0.0f) {
            for (int i = 0; i < n * 2; ++i) out.positions[i] = snapPrev[i];
        } else {
            for (int i = 0; i < n * 2; ++i) {
                out.positions[i] = snapPrev[i] + (snapCurr[i] - snapPrev[i]) * alpha;
            }
        }
    }
};

struct View {
    double left = 0.0, top = 0.0, right = 1280.0, bottom = 900.0;
    double worldPerCss = 1.0;
};

/* ------------------------------- paw outline ------------------------------ */

struct PawPoint {
    double x = 0.0, y = 0.0;
};

struct PawSeg {
    double v[6]{};
    int n = 0;
};

std::vector<PawPoint> flattenPawOutline(PawPoint start, std::initializer_list<PawSeg> segments) {
    std::vector<PawPoint> points;
    points.reserve(1 + segments.size() * 8);
    points.push_back(start);
    double x = start.x, y = start.y;
    for (const PawSeg& seg : segments) {
        if (seg.n == 2) {
            points.push_back({seg.v[0], seg.v[1]});
            x = seg.v[0];
            y = seg.v[1];
            continue;
        }
        const double cx = seg.v[0], cy = seg.v[1];
        const double ax = seg.v[2], ay = seg.v[3];
        const double bx = seg.n == 6 ? seg.v[4] : 0.0;
        const double by = seg.n == 6 ? seg.v[5] : 0.0;
        for (int i = 1; i <= 8; ++i) {
            const double t = i / 8.0, s = 1.0 - t;
            if (seg.n == 4) {
                points.push_back({s * s * x + 2.0 * s * t * cx + t * t * ax,
                                  s * s * y + 2.0 * s * t * cy + t * t * ay});
            } else {
                points.push_back({s * s * s * x + 3.0 * s * s * t * cx + 3.0 * s * t * t * ax +
                                      t * t * t * bx,
                                  s * s * s * y + 3.0 * s * s * t * cy + 3.0 * s * t * t * ay +
                                      t * t * t * by});
            }
        }
        x = seg.n == 6 ? bx : ax;
        y = seg.n == 6 ? by : ay;
    }
    return points;
}

const std::vector<PawPoint>& pawBase() {
    static const std::vector<PawPoint> points = flattenPawOutline({-55.0, -16.0}, {
        {{-60.0, -59.0, -23.0, -72.0}, 4},
        {{13.0, -88.0, 41.0, -60.0}, 4},
        {{56.0, -49.0, 54.0, -25.0}, 4},
        {{78.0, -7.0, 61.0, 28.0, 28.0, 24.0}, 6},
        {{10.0, 40.0, -15.0, 29.0}, 4},
        {{-46.0, 37.0, -77.0, 13.0, -55.0, -16.0}, 6},
    });
    return points;
}

const std::vector<PawPoint>& pawCuff() {
    static const std::vector<PawPoint> points = flattenPawOutline({-53.0, -20.0}, {
        {{-53.0, -45.0, -44.0, -59.0}, 4},
        {{-26.0, -82.0, 7.0, -76.0}, 4},
        {{47.0, -72.0, 53.0, -46.0}, 4},
        {{61.0, -24.0}, 2},
        {{53.0, -24.0, 46.0, -30.0}, 4},
        {{46.0, -20.0, 53.0, -16.0}, 4},
        {{36.0, -15.0, 29.0, -25.0}, 4},
        {{28.0, -17.0, 35.0, -11.0}, 4},
        {{17.0, -9.0, 8.0, -21.0}, 4},
        {{6.0, -12.0, 9.0, -8.0}, 4},
        {{-8.0, -8.0, -19.0, -21.0}, 4},
        {{-19.0, -15.0, -25.0, -13.0}, 4},
        {{-38.0, -14.0, -41.0, -26.0}, 4},
        {{-45.0, -21.0, -53.0, -20.0}, 4},
    });
    return points;
}

struct PawToe {
    double x, y, rx, cos, sin;
};

const std::array<PawToe, 3>& pawToes() {
    static const std::array<PawToe, 3> toes = [] {
        std::array<PawToe, 3> result{};
        const double raw[3][4] = {{-37.0, 2.0, -17.0, 26.0}, {38.0, 0.0, 12.0, 27.0}, {0.0, 5.0, -2.0, 29.0}};
        for (int i = 0; i < 3; ++i) {
            const double radians = raw[i][2] * kPi / 180.0;
            result[i] = {raw[i][0], raw[i][1], raw[i][3], std::cos(radians), std::sin(radians)};
        }
        return result;
    }();
    return toes;
}

bool pointInPawOutline(double x, double y, const std::vector<PawPoint>& points) {
    bool inside = false;
    for (size_t i = 0, j = points.size() - 1; i < points.size(); j = i++) {
        const double ax = points[j].x, ay = points[j].y;
        const double bx = points[i].x, by = points[i].y;
        if ((ay > y) != (by > y) && x < ax + (bx - ax) * (y - ay) / (by - ay)) inside = !inside;
    }
    return inside;
}

bool insidePawArt(double x, double y) {
    const double dx = (std::min(x, PAW_SPLIT_X * 2.0 - x) - PAW_SPLIT_X) / 1.042 + 90.0;
    const double dy = (y - 789.0) / 1.048 + 30.0;
    const double angle = 5.0 * kPi / 180.0;
    const double cs = std::cos(angle), sn = std::sin(angle);
    const double u = cs * dx - sn * dy;
    const double v = sn * dx + cs * dy;
    if (std::abs(u) > 69.0 || v < -80.0 || v > 33.0) return false;
    if (pointInPawOutline(u, v, pawBase()) || (v < 0.0 && pointInPawOutline(u, v, pawCuff()))) {
        return true;
    }
    if (v < -28.0) return false;
    for (const PawToe& toe : pawToes()) {
        const double px = u - toe.x, py = v - toe.y;
        const double a = (toe.cos * px + toe.sin * py) / toe.rx;
        const double b = (toe.cos * py - toe.sin * px - 1.0) / 26.0;
        if (a * a + b * b <= 1.0) return true;
    }
    return false;
}

/* --------------------------------- tail rub ------------------------------- */

class TailRub {
    static constexpr double kSpeed = 345.0;
    static constexpr double kAverage = 240.0;
    static constexpr double kLeg = 20.0;
    static constexpr double kTurn = 11.0;
    static constexpr double kGap = 0.31;
    static constexpr double kLegTime = 0.29;

    struct Point { double x = 0.0, y = 0.0, t = 0.0; };
    struct Leg {
        Point start, peak;
        double reach = 0.0, ux = 0.0, uy = 0.0;
        bool contact = false, fast = false;
    };

    bool hasPrev_ = false;
    Point prev_{};
    bool hasLeg_ = false;
    Leg leg_{};
    std::array<bool, 3> streak_{};
    int streakCount_ = 0;
    double lastContact_ = -std::numeric_limits<double>::infinity();

    void addStreak(bool contact) {
        if (streakCount_ == 3) {
            streak_[0] = streak_[1];
            streak_[1] = streak_[2];
            streakCount_ = 2;
        }
        streak_[streakCount_++] = contact;
    }

public:
    void reset() {
        hasPrev_ = false;
        hasLeg_ = false;
        streakCount_ = 0;
        lastContact_ = -std::numeric_limits<double>::infinity();
        prev_ = {};
        leg_ = {};
    }

    bool sample(double x, double y, double t, bool contact) {
        const Point previous = prev_;
        const bool hadPrevious = hasPrev_;
        prev_ = {x, y, t};
        hasPrev_ = true;
        if (contact) {
            if (t - lastContact_ > kGap) {
                hasLeg_ = false;
                streakCount_ = 0;
            }
            lastContact_ = t;
        }
        if (!hadPrevious || t <= previous.t || t - previous.t > kLegTime || t - lastContact_ > kGap) {
            hasLeg_ = false;
            streakCount_ = 0;
            return false;
        }
        const double dx = x - previous.x;
        const double dy = y - previous.y;
        const double distance = std::hypot(dx, dy);
        if (distance < 0.1) return false;
        const double dt = t - previous.t;
        const bool fastSample = distance >= 6.0 && distance / dt >= kSpeed;

        if (!hasLeg_ || t - leg_.start.t > kLegTime) {
            if (hasLeg_) streakCount_ = 0;
            leg_ = {previous, previous, 0.0, dx / distance, dy / distance, false, false};
        }
        const double along = (x - leg_.start.x) * leg_.ux + (y - leg_.start.y) * leg_.uy;
        if (along >= leg_.reach) {
            leg_.peak = prev_;
            leg_.reach = along;
            leg_.contact = leg_.contact || contact;
            leg_.fast = leg_.fast || fastSample;
            return false;
        }
        if (leg_.reach - along < kTurn || dx * leg_.ux + dy * leg_.uy > 0.0) {
            leg_.contact = leg_.contact || contact;
            return false;
        }
        const double duration = leg_.peak.t - leg_.start.t;
        const double average = duration > 0.0 ? leg_.reach / duration : 0.0;
        const bool fastLeg = average >= kSpeed || (leg_.fast && average >= kAverage);
        if (leg_.reach >= kLeg && fastLeg) addStreak(leg_.contact);
        else streakCount_ = 0;

        const double rx = x - leg_.peak.x;
        const double ry = y - leg_.peak.y;
        const double reach = std::hypot(rx, ry);
        const Point peakCopy = leg_.peak;
        leg_ = {peakCopy, prev_, reach, reach > 0.0 ? rx / reach : 0.0,
                reach > 0.0 ? ry / reach : 0.0, contact, fastSample};
        const double turnTime = t - peakCopy.t;
        const double turnSpeed = turnTime > 0.0 ? reach / turnTime : (reach > 0.0 ? std::numeric_limits<double>::infinity() : 0.0);
        const bool fastTurn = fastSample || turnSpeed >= kSpeed;
        int contacts = 0;
        for (int i = 0; i < streakCount_; ++i) contacts += streak_[i] ? 1 : 0;
        return streakCount_ == 3 && contacts >= 2 && t - lastContact_ < 0.13 && fastTurn;
    }
};

/* ------------------------------- tail dodge ------------------------------- */

struct TailPose {
    double angle = 0.0, down = 0.0, root = 0.0;
};

bool isRest(const TailPose& p) {
    return p.angle == 0.0 && p.down == 0.0 && p.root == 0.0;
}

TailPose mixPose(const TailPose& from, const TailPose& to, double t) {
    return {from.angle + (to.angle - from.angle) * t, from.down + (to.down - from.down) * t,
            from.root + (to.root - from.root) * t};
}

struct TailSample {
    int a = 0, b = 0, c = 0;
    double wa = 0.0, wb = 0.0, wc = 0.0;
    bool exposed = false;
};

struct Sim;

struct TailDodge {
    struct Measure {
        double gap = std::numeric_limits<double>::infinity();
        double future = std::numeric_limits<double>::infinity();
        double overflow = 0.0;
        int visible = 0;
        bool covered = false;
    };

    TailPose current{}, target{};
    double amount = 0.0, alert = 0.0;
    std::vector<TailSample> samples;
    bool samplesBuilt = false;
    bool hasLastContact = false;
    double lastContactX = 0.0, lastContactY = 0.0;
    bool hasPrevious = false;
    double previousX = 0.0, previousY = 0.0;
    double vx = 0.0, vy = 0.0;
    double cooldown = 0.0, quiet = 0.0, poseHold = 0.0, stillTime = 0.0;
    bool hasPlanAt = false;
    double planAtX = 0.0, planAtY = 0.0;
    bool wasContact = false, needsDodge = false, pausedForChase = false, canCorrect = false;
    std::vector<double> vertexX, vertexY;

    void reset();
    void buildSamples(const SoftMesh& mesh);
    void clear(SoftMesh& mesh);
    void update(SoftMesh& mesh, double dt);
    double track(Sim& sim, const PointerState& pointer, double dt, const View& view, double scale,
                 bool contact);
    Measure measure(Sim& sim, SoftMesh& mesh, const TailPose& pose, const PointerState& pointer,
                    double aheadX, double aheadY, const View& view, bool currentVertices,
                    bool useSeen, bool useOccluded, int clearPart);
    bool plan(Sim& sim, SoftMesh& mesh, const PointerState& pointer, double aheadX, double aheadY,
              const View& view, double scale, double radius, double danger, int clearPart, TailPose& out);
    bool coversTail(const SoftMesh& mesh, const std::vector<double>& xs,
                    const std::vector<double>& ys, int part, double x, double y) const;
};

/* -------------------------------- reactions ------------------------------- */

struct Reactions {
    double energy = 0.0, phase = 0.0, slow = 0.0;

    void reset() {
        energy = phase = slow = 0.0;
    }

    void update(std::array<SoftMesh, PartCount>& meshes, const PointerState& pointer, double dt,
                const MoodState& mood) {
        const bool moving = pointer.active && pointer.dragging && pointer.onHead();
        const double target = moving ? clampd(pointer.speed / 750.0, 0.0, 1.0) : 0.0;
        const double tailMode = clampd(mood.tailAmt, 0.0, 1.0);
        const double frameScale = dt * 60.0;
        const double factor = target > energy ? 0.12 : 0.025;
        const double alpha = 1.0 - std::pow(1.0 - factor, frameScale);
        energy += (target - energy) * alpha;
        if (moving) energy = std::max(energy, 0.18);
        phase += dt * (6.0 + energy * 5.0);
        slow += dt * 0.9;
        const double e = energy;
        const double idle = 2.6;
        const double emit = frameScale;
        for (int part = model::Tail; part < model::PartCount; ++part) {
            SoftMesh& mesh = meshes[part];
            if (!mesh.present || mesh.isBody) continue;
            const int n = mesh.count();
            if (part == model::Tail) {
                for (int i = 0; i < n; ++i) {
                    const double t = mesh.rootT[i];
                    mesh.pos[2 * i] += std::sin(slow + t * 2.1) * idle * 0.9 * t * (1.0 - tailMode) * emit;
                    mesh.pos[2 * i + 1] +=
                        std::cos(slow * 0.7 + t * 2.1) * idle * 0.35 * t * (1.0 - tailMode) * emit;
                }
            } else if (part == model::Ears) {
                for (int i = 0; i < n; ++i) {
                    const double t = mesh.rootT[i];
                    mesh.pos[2 * i + 1] += std::sin(slow * 1.2 + t * 1.4) * idle * 0.35 * t * emit;
                    mesh.pos[2 * i + 1] += std::sin(phase * 1.3 + t * 1.7) * e * 0.55 * t * emit;
                }
            } else if (part == model::Ahoge) {
                for (int i = 0; i < n; ++i) {
                    const double t = mesh.rootT[i];
                    mesh.pos[2 * i] += std::sin(slow * 1.6 + 0.4) * idle * 1.1 * t * emit;
                    mesh.pos[2 * i + 1] += std::cos(slow * 1.9) * idle * 0.4 * t * emit;
                    mesh.pos[2 * i] += std::sin(phase * 1.7 + 0.6) * e * 1.5 * t * emit;
                    mesh.pos[2 * i + 1] += std::cos(phase * 1.9) * e * 0.5 * t * emit;
                }
            } else if (part == model::HairWings || part == model::HairLocks) {
                if (e < 0.01) continue;
                const double amp = e * (part == model::HairWings ? 5.0 : 3.2) * P.hairSway;
                for (int i = 0; i < n; ++i) {
                    const double t = mesh.rootT[i];
                    const double ph = mesh.rest[2 * i] * 0.013 + mesh.rest[2 * i + 1] * 0.007;
                    mesh.pos[2 * i] += std::sin(phase * 0.95 + ph + t * 2.8) * amp * t * emit;
                    mesh.pos[2 * i + 1] +=
                        std::cos(phase * 0.72 + ph * 0.8 + t * 2.0) * amp * 0.35 * t * emit;
                }
            }
        }
    }
};

/* -------------------------------- paw pull -------------------------------- */

struct PawReaction {
    enum Phase : int { Idle = 0, Held, Pet, Pull, Rebound };

    bool active = false;
    int side = 0;                 // -1 left, +1 right, 0 none
    int phase = Idle;
    double enjoy = 0.0, shy = 0.0, anger = 0.0, grab = 0.0, pull = 0.0;
    double beyond = 0.0, motion = 0.0, angerHold = 0.0, rebound = 0.0;
    bool latched = false, onPaw = false;
    double dx = 0.0, dy = 0.0, distanceCss = 0.0, distanceWorld = 0.0;
    double stretchX = 0.0, stretchY = 0.0, velX = 0.0, velY = 0.0;
    double baseX = 0.0, baseY = 0.0;
    bool regrabValid = false;
    double regrabX = 0.0, regrabY = 0.0, regrabWeight = 0.0;
    std::vector<double> regrabOffsets;
    double wave = 0.0, wobble = 0.0;
    double axisX = 0.0, axisY = 1.0;
    double tipSigned = 0.0, rootOffset = 0.0, maxOffset = 0.0;
    double scale = 1.0;
    struct Point { double x = 0.0, y = 0.0, cx = 0.0, cy = 0.0; };
    Point start{}, last{};
    bool poseValid = false;
    double poseX = 0.0, poseY = 0.0;
    SoftMesh* meshApplied = nullptr;
    std::vector<double> applied;

    void reset(SoftMesh* mesh) {
        clear(mesh);
        active = false;
        side = 0;
        phase = Idle;
        enjoy = shy = anger = grab = pull = 0.0;
        beyond = motion = angerHold = rebound = 0.0;
        latched = onPaw = false;
        dx = dy = distanceCss = distanceWorld = 0.0;
        stretchX = stretchY = velX = velY = 0.0;
        baseX = baseY = 0.0;
        regrabValid = false;
        regrabX = regrabY = regrabWeight = 0.0;
        regrabOffsets.clear();
        wave = wobble = 0.0;
        axisX = 0.0;
        axisY = 1.0;
        tipSigned = rootOffset = maxOffset = 0.0;
        scale = 1.0;
        start = {};
        last = {};
        poseValid = false;
        poseX = poseY = 0.0;
    }

    void clear(SoftMesh* mesh) {
        if (!mesh || meshApplied != mesh) return;
        if (applied.size() != static_cast<size_t>(mesh->count() * 2)) {
            meshApplied = nullptr;
            return;
        }
        const int n = mesh->count();
        for (int i = 0; i < n; ++i) {
            const double x = applied[2 * i], y = applied[2 * i + 1];
            if (x == 0.0 && y == 0.0) continue;
            if (mesh->pos[2 * i] == mesh->rest[2 * i] && mesh->pos[2 * i + 1] == mesh->rest[2 * i + 1] &&
                mesh->prev[2 * i] == mesh->rest[2 * i] &&
                mesh->prev[2 * i + 1] == mesh->rest[2 * i + 1]) {
                continue;
            }
            mesh->pos[2 * i] -= x;
            mesh->prev[2 * i] -= x;
            mesh->pos[2 * i + 1] -= y;
            mesh->prev[2 * i + 1] -= y;
        }
        meshApplied = nullptr;
    }

    double strength() const {
        return std::min(distanceCss / 64.0, distanceWorld / 100.0);
    }

    void latch() {
        if (latched) return;
        latched = true;
        angerHold = 0.46;
    }

    bool begin(SoftMesh& mesh, double x, double y, double cx, double cy, int newSide, double worldPerCss) {
        if (active || (newSide != -1 && newSide != 1) || !std::isfinite(x) || !std::isfinite(y) ||
            !std::isfinite(cx) || !std::isfinite(cy)) {
            return false;
        }
        if (newSide == side) {
            baseX = poseValid ? poseX : 0.0;
            baseY = poseValid ? poseY : 0.0;
            stretchX = baseX;
            stretchY = baseY;
            velX = velY = 0.0;
            regrabValid = poseValid && applied.size() == static_cast<size_t>(mesh.count() * 2);
            regrabOffsets = applied;
            regrabWeight = regrabValid ? 1.0 : 0.0;
            beyond = motion = rebound = 0.0;
            latched = false;
            dx = dy = distanceCss = distanceWorld = 0.0;
        } else {
            const double savedAnger = anger, savedHold = angerHold;
            reset(&mesh);
            anger = savedAnger;
            angerHold = savedHold;
        }
        active = true;
        onPaw = true;
        side = newSide;
        phase = Held;
        scale = (std::isfinite(worldPerCss) && worldPerCss > 0.0) ? worldPerCss : 1.0;
        start = {x, y, cx, cy};
        last = start;
        if (applied.size() != static_cast<size_t>(mesh.count() * 2)) {
            applied.assign(mesh.count() * 2, 0.0);
        }
        return true;
    }

    bool move(double x, double y, double cx, double cy, bool newOnPaw, double worldPerCss) {
        if (!active || !std::isfinite(x) || !std::isfinite(y)) return false;
        const double currentScale =
            (std::isfinite(worldPerCss) && worldPerCss > 0.0) ? worldPerCss : scale;
        const double cssX = cx - start.cx;
        const double cssY = cy - start.cy;
        const double step = std::hypot(cx - last.cx, cy - last.cy);
        last = {x, y, cx, cy};
        distanceCss = std::hypot(cssX, cssY);
        const double rawX = x - start.x;
        const double rawY = y - start.y;
        const double rawDistance = std::hypot(rawX, rawY);
        distanceWorld = std::min(rawDistance, distanceCss * currentScale);
        const double ratio = rawDistance > 0.0 ? distanceWorld / rawDistance : 0.0;
        dx = rawX * ratio;
        dy = rawY * ratio;
        onPaw = newOnPaw;
        if (onPaw && step >= 0.45) motion = 0.20;
        if (strength() < 1.0) beyond = 0.0;
        return true;
    }

    void release() {
        if (!active) return;
        active = false;
        onPaw = false;
        if (latched) angerHold = 0.46;
        phase = Rebound;
        rebound = 0.0;
    }

    double orientationLimit(const SoftMesh& mesh) const {
        double limit = 1.0;
        for (const Triangle& tri : mesh.triangles) {
            const double px = mesh.pos[2 * tri.a], py = mesh.pos[2 * tri.a + 1];
            const double qx = mesh.pos[2 * tri.b], qy = mesh.pos[2 * tri.b + 1];
            const double rx = mesh.pos[2 * tri.c], ry = mesh.pos[2 * tri.c + 1];
            const double ux = qx - px, uy = qy - py;
            const double vx = rx - px, vy = ry - py;
            const double area = ux * vy - uy * vx;
            if (area <= 1e-6) continue;
            const double ax = applied[2 * tri.b] - applied[2 * tri.a];
            const double ay = applied[2 * tri.b + 1] - applied[2 * tri.a + 1];
            const double bx = applied[2 * tri.c] - applied[2 * tri.a];
            const double by = applied[2 * tri.c + 1] - applied[2 * tri.a + 1];
            if (ax == 0.0 && ay == 0.0 && bx == 0.0 && by == 0.0) continue;
            const double linear = ux * by + ax * vy - uy * bx - ay * vx;
            const double quad = ax * by - ay * bx;
            const auto at = [&](double t) { return area * 0.72 + (linear + quad * t) * t; };
            const double minT = quad > 0.0 ? clampd(-linear / (2.0 * quad), 0.0, limit) : limit;
            if (at(minT) >= 0.0) continue;
            double lo = 0.0, hi = minT;
            for (int i = 0; i < 10; ++i) {
                const double mid = (lo + hi) * 0.5;
                if (at(mid) >= 0.0) lo = mid;
                else hi = mid;
            }
            limit = lo;
        }
        return limit;
    }

    static double expEase(double from, double to, double rate, double dt) {
        return from + (to - from) * -std::expm1(-rate * dt);
    }

    static double snapZero(double value, double target) {
        return target == 0.0 && std::abs(value) < 0.002 ? 0.0 : value;
    }

    void update(double dt, bool newOnPaw) {
        if (!(dt > 0.0) || !std::isfinite(dt) || side == 0) return;
        dt = std::min(dt, 0.25);
        double wantEnjoy = 0.0, wantShy = 0.0, wantPull = 0.0, wantAnger = 0.0;
        double angerDt = dt;
        const double str = strength();
        const bool regrab = regrabValid;
        if (active) {
            onPaw = newOnPaw;
            motion = std::max(0.0, motion - dt);
            beyond = str >= 1.0 ? beyond + dt : 0.0;
            if (!latched && beyond >= 0.18) {
                latch();
                angerDt = beyond - 0.18;
            }
            if (latched) {
                wantAnger = 0.86 + 0.14 * smooth((str - 1.0) / 0.55);
            } else if (angerHold > 0.0) {
                wantAnger = anger;
                angerHold = std::max(0.0, angerHold - dt);
            }
            const double dead = regrab ? 0.35 : 5.0;
            const double travel = std::max(0.0, distanceWorld - dead) * (regrab ? 0.95 : 0.88);
            if (regrab && (travel > 1.0 || regrabWeight < 1.0)) {
                regrabWeight *= std::exp(-16.0 * dt);
            }
            const double ratio = distanceWorld > 0.0 ? travel / distanceWorld : 0.0;
            wantPull = unit(travel / 72.0);
            phase = travel > 2.0 ? Pull : (onPaw ? Pet : Held);
            if (!latched && onPaw) {
                const double pet = 1.0 - smooth((wantPull - 0.25) / 0.45);
                wantEnjoy = pet * (motion > 0.0 ? 0.92 : 0.58);
                wantShy = pet * (motion > 0.0 ? 0.85 : 0.55);
            }
            const double towardCenter = side == -1 ? 1.0 : -1.0;
            const double cap = regrab ? PAW_REGRAB_STRETCH : PAW_MAX_STRETCH;
            double targetX = towardCenter * clampd(towardCenter * (baseX + dx * ratio),
                                                   -cap, regrab ? 40.0 : 34.0);
            double targetY = clampd(baseY + dy * ratio, regrab ? -70.0 : -64.0, cap);
            const double limitFactor = std::min(1.0, cap / std::max(1e-6, std::hypot(targetX, targetY)));
            targetX *= limitFactor;
            targetY *= limitFactor;
            const double rate = regrab ? 70.0 : 28.0;
            const double decay = std::exp(-rate * dt);
            const auto follow = [&](double position, double velocity, double target) {
                const double a = position - target;
                const double b = velocity + rate * a;
                const double delta = a + b * dt;
                position = target + decay * delta;
                velocity = decay * (b - rate * delta);
                return std::array<double, 2>{position, velocity};
            };
            const auto fx = follow(stretchX, velX, targetX);
            const auto fy = follow(stretchY, velY, targetY);
            stretchX = fx[0];
            velX = fx[1];
            stretchY = fy[0];
            velY = fy[1];
            const double amountValue = std::hypot(stretchX, stretchY);
            if (amountValue > 1.0 && !regrab) {
                axisX = stretchX / amountValue;
                axisY = stretchY / amountValue;
            }
        } else {
            rebound += dt;
            const double damping = 4.0, omega = TAU * 3.45;
            const double decay = std::exp(-damping * dt);
            const double sn = std::sin(omega * dt), cs = std::cos(omega * dt);
            const auto spring = [&](double position, double velocity) {
                const double b = (velocity + damping * position) / omega;
                const double value = position * cs + b * sn;
                return std::array<double, 2>{decay * value,
                                             decay * (omega * (b * cs - position * sn) - damping * value)};
            };
            const auto sx = spring(stretchX, velX);
            stretchX = sx[0];
            velX = sx[1];
            const auto sy = spring(stretchY, velY);
            stretchY = sy[0];
            velY = sy[1];
            if (regrabValid) regrabWeight *= std::exp(-18.0 * dt);
            if (angerHold > 0.0) {
                wantAnger = anger;
                angerHold = std::max(0.0, angerHold - dt);
            }
        }
        grab = snapZero(expEase(grab, active ? 1.0 : 0.0, active ? 18.0 : 12.0, dt), active ? 1.0 : 0.0);
        pull = snapZero(expEase(pull, wantPull, active ? 20.0 : 10.0, dt), wantPull);
        const double enjoyRate = wantEnjoy > enjoy ? 9.0 : (latched && active ? 21.0 : 10.0);
        enjoy = snapZero(expEase(enjoy, wantEnjoy, enjoyRate, dt), wantEnjoy);
        const double shyRate = wantShy > shy ? 6.0 : (latched && active ? 17.0 : 7.0);
        shy = snapZero(expEase(shy, wantShy, shyRate, dt), wantShy);
        const double angerRate = wantAnger > anger ? 23.0 : 5.5;
        anger = snapZero(expEase(anger, wantAnger, angerRate, angerDt), wantAnger);
        wave = std::fmod(wave + dt * TAU * (active ? 2.35 : 4.2), TAU);
        const double reboundWag = active ? 0.0 : std::min(7.3, 0.085 * std::hypot(stretchX, stretchY));
        wobble = expEase(wobble, reboundWag, 20.0, dt);
        if (!active && rebound > 0.45 && grab == 0.0 && anger == 0.0 && enjoy == 0.0 && shy == 0.0 &&
            pull == 0.0 &&
            std::hypot(std::hypot(stretchX, stretchY), std::hypot(velX / 22.0, velY / 22.0)) < 0.07) {
            SoftMesh* mesh = meshApplied;
            reset(mesh);
        }
    }

    void apply(SoftMesh& mesh) {
        clear(&mesh);
        tipSigned = rootOffset = maxOffset = 0.0;
        poseValid = false;
        if (!mesh.present || side == 0) return;
        const double sign = side == -1 ? -1.0 : 1.0;
        const double limbX = PAW_CENTER + sign * 93.8;
        const double halfCell = mesh.dx * 0.5;
        const double amplitude = std::hypot(stretchX, stretchY);
        const double cap = std::min(1.0, (regrabValid ? PAW_REGRAB_STRETCH : PAW_MAX_STRETCH) /
                                             std::max(1e-6, amplitude));
        const double sx = cap * stretchX, sy = cap * stretchY;
        const double squeeze = 0.19 * unit(amplitude / 70.0);
        const double baseSqueeze =
            regrabValid ? 0.19 * unit(std::hypot(regrabX, regrabY) / 70.0) : 0.0;
        const double curl = 7.0 * enjoy * (1.0 - pull);
        const double wag = std::sin(wave) * (3.8 * enjoy * (1.0 - pull) + wobble);
        const double acrossX = -axisY, acrossY = axisX;
        if (amplitude < 0.005 && std::abs(curl) < 0.005 && std::abs(wag) < 0.005 &&
            !(regrabValid && regrabWeight > 1e-4)) {
            return;
        }
        const int n = mesh.count();
        if (applied.size() != static_cast<size_t>(n * 2)) applied.assign(n * 2, 0.0);
        std::fill(applied.begin(), applied.end(), 0.0);
        for (int i = 0; i < n; ++i) {
            const double ox = mesh.rest[2 * i], oy = mesh.rest[2 * i + 1];
            const double paw = smooth((sign * (ox - PAW_CENTER) - halfCell + 1e-6) / 32.0);
            const double depth = smooth((oy - PAW_ROOT_Y) / (PAW_TOE_Y - PAW_ROOT_Y));
            if (paw == 0.0 || depth == 0.0) continue;
            const double w = paw * depth;
            const double localX = ox - limbX;
            const double cross = (localX * acrossX + (oy - 755.0) * acrossY) * squeeze * depth;
            double x = w * (sx + acrossX * (wag - cross) - localX * curl * 0.006);
            double y = w * (sy + acrossY * (wag - cross) - curl);
            if (regrabValid && regrabWeight > 0.0) {
                const double baseCross =
                    (localX * acrossX + (oy - 755.0) * acrossY) * baseSqueeze * depth;
                x += regrabWeight *
                     (regrabOffsets[2 * i] -
                      w * (regrabX + acrossX * (wag - baseCross) - localX * curl * 0.006));
                y += regrabWeight *
                     (regrabOffsets[2 * i + 1] -
                      w * (regrabY + acrossY * (wag - baseCross) - curl));
            }
            applied[2 * i] = x;
            applied[2 * i + 1] = y;
        }
        const double limit = orientationLimit(mesh);
        poseValid = true;
        poseX = sx * limit;
        poseY = sy * limit;
        double tipWeight = std::numeric_limits<double>::infinity();
        for (int i = 0; i < n; ++i) {
            const double x = applied[2 * i] * limit;
            const double y = applied[2 * i + 1] * limit;
            applied[2 * i] = x;
            applied[2 * i + 1] = y;
            if (x == 0.0 && y == 0.0) continue;
            mesh.pos[2 * i] += x;
            mesh.prev[2 * i] += x;
            mesh.pos[2 * i + 1] += y;
            mesh.prev[2 * i + 1] += y;
            const double length = std::hypot(x, y);
            maxOffset = std::max(maxOffset, length);
            if (mesh.rest[2 * i + 1] <= PAW_ROOT_Y) rootOffset = std::max(rootOffset, length);
            const double distance =
                std::hypot(mesh.rest[2 * i] - limbX, mesh.rest[2 * i + 1] - PAW_TOE_Y);
            if (distance < tipWeight) {
                tipWeight = distance;
                tipSigned = x * axisX + y * axisY;
            }
        }
        meshApplied = &mesh;
    }
};

/* --------------------------------- engine --------------------------------- */

PawPoint tailPoint(double x, double y, const TailPose& pose) {
    const double dx = x - TAIL_PIVOT_X;
    const double dy = y - TAIL_PIVOT_Y;
    const double distance = std::hypot(dx, dy);
    const double bend = smooth((distance - 82.0) / 420.0);
    const double root = smooth((distance - 28.0) / 126.0) * (1.0 - bend);
    const double angle = bend * pose.angle;
    const double cs = std::cos(angle);
    const double sn = std::sin(angle);
    return {TAIL_PIVOT_X + dx * cs - dy * sn,
            TAIL_PIVOT_Y + dx * sn + dy * cs + bend * pose.down + root * pose.root};
}

struct HitResult {
    int part = -1;
    int side = 0;
};

struct PawDown {
    bool ok = false;
    int side = 0;
    bool current = false;
};

struct Sim {
    std::array<SoftMesh, PartCount> meshes{};
    SoftMesh* body_ = nullptr;
    SoftMesh* tail_ = nullptr;
    SoftMesh* limbs_ = nullptr;
    SoftMesh* face_ = nullptr;
    std::array<int, 9> followers{model::Haunches, model::Ears, model::ChestRuff, model::Limbs,
                                 model::Face,     model::HairWings, model::HairLocks,
                                 model::Tail,     model::Ahoge};

    PointerState pointer{};
    MoodState mood{};
    HeadState head{};
    TailDodge tailDodge_{};
    TailRub tailRub_{};
    Reactions reactions_{};
    PawReaction paw_{};
    double poutHold_ = 0.0;
    int captureSide_ = 0;
    bool pawContact_ = false;

    struct PawBounds {
        double minX = 0.0, minY = 0.0, maxX = 0.0, maxY = 0.0;
    } pawBounds_{};

    struct PawFrame {
        int64_t timeNs = std::numeric_limits<int64_t>::min();
        int side = 0;
        double scale = 1.0;
        double px = 0.0, py = 0.0;
        double minX = 0.0, minY = 0.0, maxX = 0.0, maxY = 0.0;
        std::vector<float> positions;
    };
    PawFrame pawFrames_[2];
    int nextPawFrame_ = 0;

    double pivotX_ = 364.0, pivotY_ = 573.0;
    double clock_ = 0.0, breathScale_ = 1.0;
    bool started_ = false;
    int64_t baseNs_ = 0, lastFrameNs_ = 0;
    double renderTime_ = 0.0, simTime_ = 0.0;
    float alpha_ = 1.0f;
    bool sleeping_ = false;
    bool idleSleepEnabled_ = true;
    double idleFor_ = 0.0;

    double worldPerCss_ = 1.0;
    bool viewportSet_ = false;
    double viewLeft_ = 0.0, viewTop_ = 0.0, viewRight_ = 1280.0, viewBottom_ = 900.0;
    double unitsPerDp_ = 1.0;

    Pose posePrev_{}, poseCurr_{};
    int stepsLastAdvance_ = 0;
    int stepsTotal_ = 0;

    struct InputEvent {
        int action = 0;
        double x = 0.0, y = 0.0;
        int64_t timeNs = 0;
    };
    static constexpr int kInputQueueCapacity = 32;
    std::array<InputEvent, kInputQueueCapacity> inputQueue_{};
    int inputHead_ = 0;
    int inputCount_ = 0;

    Sim();
    void buildMeshes();
    void initPawFrames();
    void resetState();
    void clearPawDrawFrames();

    int advance(int64_t frameTimeNs);
    void tick(bool physics);
    void touch(int action, double x, double y, int64_t timeNs);
    void touchDown(double x, double y, int64_t timeNs);
    void touchMove(double x, double y, int64_t timeNs);
    void touchUp();
    void touchCancel();
    int64_t clockNowNs() const;
    void enqueueInput(const InputEvent& event);
    void drainInputs(int64_t tickNs);
    void dispatchInput(const InputEvent& event);

    Pose pose() const;
    Pose computePose() const;
    RenderMood renderMood() const;
    EyeState eyeState(const RenderMood& rm) const;
    std::array<float, 6> faceAffine() const;
    void updateOutputs();
    DebugState debug() const;

    HitResult hitTestAt(double x, double y, bool aboveTail = false, int* pawSideOut = nullptr) const;
    bool warpedRestX(const SoftMesh& mesh, double x, double y, bool paw,
                     const std::vector<float>* framePositions, double* restX = nullptr) const;
    int pawSideAt(double x, double y) const;
    bool tailContactAt(double x, double y) const;
    bool tailOccludedAt(double x, double y) const;
    int findZoneAt(double x, double y) const;
    int zoneForHit(int part, double x, double y) const;
    PawDown pawDownHit(double x, double y, int64_t nowNs) const;
    void cachePawHitBounds();

    void updatePointerMotion(double dt, int64_t nowNs);
    void updatePointerZone();
    void updateMood(double dt);
    void updatePout(double dt, double tailScale);
    void updateHeadPose(double dt);
    void updateBreath();
    void driveAll();
    void driveBody();
    void driveFollowers();
    void driveFollower(int part);
    void driveEars();
    void stepIdleSway();
    void stepMeshes();
    View tailView() const;
    double cssScale() const;
    double cssX(double worldX) const;
    double cssY(double worldY) const;
    double pawWorldPerCss() const;
    double fingerRadius() const;
    void sampleTailRub(double cx, double cy, int64_t timeNs, bool contact);
    bool canSleep() const;
    void rememberPawDraw(int64_t nowNs);
    void setWorldPerCss(float value);
    void setViewport(float left, float top, float right, float bottom, float units);
    void setIdleSleep(bool enabled);
    void reset();
};

/* ----------------------------- tail dodge logic ---------------------------- */

void TailDodge::reset() {
    current = {};
    target = {};
    amount = alert = 0.0;
    hasLastContact = false;
    lastContactX = lastContactY = 0.0;
    hasPrevious = false;
    previousX = previousY = 0.0;
    vx = vy = 0.0;
    cooldown = quiet = poseHold = stillTime = 0.0;
    hasPlanAt = false;
    planAtX = planAtY = 0.0;
    wasContact = needsDodge = pausedForChase = canCorrect = false;
}

void TailDodge::buildSamples(const SoftMesh& mesh) {
    if (!mesh.present) return;
    samples.clear();
    const auto& mask = model::detail::masks[model::Tail];
    const Rect& b = model::bounds[model::Tail];
    const int w = mask.width, h = mask.height;
    const int strideStep = std::max(1, static_cast<int>(std::lround(std::max(w, h) / 23.0)));
    const int stride = mesh.cols + 1;
    for (int row = 0; row < h; row += strideStep) {
        const double y = b.y + row * b.h / std::max(1, h - 1);
        for (int col = 0; col < w; col += strideStep) {
            const double x = b.x + col * b.w / std::max(1, w - 1);
            if (!model::hit(model::Tail, x, y, 32)) continue;
            const int c = std::max(0, std::min(mesh.cols - 1, static_cast<int>(std::floor((x - mesh.bx) / mesh.dx))));
            const int r = std::max(0, std::min(mesh.rows - 1, static_cast<int>(std::floor((y - mesh.by) / mesh.dy))));
            const double u = clampd((x - mesh.bx) / mesh.dx - c, 0.0, 1.0);
            const double v = clampd((y - mesh.by) / mesh.dy - r, 0.0, 1.0);
            const int index = r * stride + c;
            TailSample s;
            if (u + v <= 1.0) {
                s.a = index;
                s.b = index + 1;
                s.c = index + stride;
                s.wa = 1.0 - u - v;
                s.wb = u;
                s.wc = v;
            } else {
                s.a = index + stride + 1;
                s.b = index + 1;
                s.c = index + stride;
                s.wa = u + v - 1.0;
                s.wb = 1.0 - v;
                s.wc = 1.0 - u;
            }
            s.exposed = x > 700.0 && y < 700.0 && ((row + col * 2) % (strideStep * 5)) == 0;
            samples.push_back(s);
        }
    }
    vertexX.assign(mesh.count(), 0.0);
    vertexY.assign(mesh.count(), 0.0);
    samplesBuilt = true;
}

void TailDodge::clear(SoftMesh& mesh) {
    const int n = mesh.count();
    if (static_cast<int>(mesh.dodge.size()) != n * 2) return;
    for (int i = 0; i < n; ++i) {
        const double x = mesh.dodge[2 * i], y = mesh.dodge[2 * i + 1];
        if (x == 0.0 && y == 0.0) continue;
        mesh.pos[2 * i] -= x;
        mesh.pos[2 * i + 1] -= y;
        mesh.prev[2 * i] -= x;
        mesh.prev[2 * i + 1] -= y;
        mesh.dodge[2 * i] = 0.0;
        mesh.dodge[2 * i + 1] = 0.0;
    }
}

void TailDodge::update(SoftMesh& mesh, double dt) {
    if (!mesh.present || (isRest(current) && isRest(target))) return;
    const double cur = std::abs(current.angle) * 90.0 + std::abs(current.down) + std::abs(current.root);
    const double tgt = std::abs(target.angle) * 90.0 + std::abs(target.down) + std::abs(target.root);
    const bool retreat = tgt < cur;
    current = mixPose(current, target, 1.0 - std::exp(-dt * (retreat ? 8.0 : 15.0)));
    amount = clampd(std::max({std::abs(current.angle) / 0.65, std::abs(current.down) / 110.0,
                              std::abs(current.root) / 48.0}),
                    0.0, 1.0);
    if (isRest(target) && amount < 0.002) {
        current = {};
        amount = 0.0;
        return;
    }
    const int n = mesh.count();
    if (static_cast<int>(mesh.dodge.size()) != n * 2) mesh.dodge.assign(n * 2, 0.0);
    for (int i = 0; i < n; ++i) {
        const PawPoint q = tailPoint(mesh.rest[2 * i], mesh.rest[2 * i + 1], current);
        const double dx = q.x - mesh.rest[2 * i];
        const double dy = q.y - mesh.rest[2 * i + 1];
        mesh.dodge[2 * i] = dx;
        mesh.dodge[2 * i + 1] = dy;
        mesh.pos[2 * i] += dx;
        mesh.pos[2 * i + 1] += dy;
        mesh.prev[2 * i] += dx;
        mesh.prev[2 * i + 1] += dy;
    }
}

bool TailDodge::coversTail(const SoftMesh& mesh, const std::vector<double>& xs,
                           const std::vector<double>& ys, int part, double pointX,
                           double pointY) const {
    for (const Triangle& tri : mesh.triangles) {
        const double px = xs[tri.a], py = ys[tri.a];
        const double qx = xs[tri.b], qy = ys[tri.b];
        const double rx = xs[tri.c], ry = ys[tri.c];
        if (pointX < std::min(px, std::min(qx, rx)) || pointX > std::max(px, std::max(qx, rx)) ||
            pointY < std::min(py, std::min(qy, ry)) || pointY > std::max(py, std::max(qy, ry))) {
            continue;
        }
        const double ux = qx - px, uy = qy - py;
        const double vx = rx - px, vy = ry - py;
        const double det = ux * vy - uy * vx;
        if (std::abs(det) < 1e-6) continue;
        const double s = ((pointX - px) * vy - (pointY - py) * vx) / det;
        const double t = (ux * (pointY - py) - uy * (pointX - px)) / det;
        if (s < -1e-6 || t < -1e-6 || s + t > 1.000001) continue;
        const double pax = mesh.rest[2 * tri.a], pay = mesh.rest[2 * tri.a + 1];
        const double pbx = mesh.rest[2 * tri.b], pby = mesh.rest[2 * tri.b + 1];
        const double pcx = mesh.rest[2 * tri.c], pcy = mesh.rest[2 * tri.c + 1];
        const double restX = pax + s * (pbx - pax) + t * (pcx - pax);
        const double restY = pay + s * (pby - pay) + t * (pcy - pay);
        if (model::hit(part, restX, restY, 25)) return true;
    }
    return false;
}

TailDodge::Measure TailDodge::measure(Sim& sim, SoftMesh& mesh, const TailPose& pose,
                                     const PointerState& pointer, double aheadX, double aheadY,
                                     const View& view, bool currentVertices, bool useSeen,
                                     bool useOccluded, int clearPart) {
    const int n = mesh.count();
    if (static_cast<int>(vertexX.size()) != n) {
        vertexX.assign(n, 0.0);
        vertexY.assign(n, 0.0);
    }
    const bool hasDodge = static_cast<int>(mesh.dodge.size()) == n * 2;
    if (currentVertices) {
        for (int i = 0; i < n; ++i) {
            vertexX[i] = mesh.pos[2 * i];
            vertexY[i] = mesh.pos[2 * i + 1];
        }
    } else {
        for (int i = 0; i < n; ++i) {
            const PawPoint q = tailPoint(mesh.rest[2 * i], mesh.rest[2 * i + 1], pose);
            vertexX[i] = q.x + mesh.pos[2 * i] - mesh.rest[2 * i] -
                         (hasDodge ? mesh.dodge[2 * i] : 0.0);
            vertexY[i] = q.y + mesh.pos[2 * i + 1] - mesh.rest[2 * i + 1] -
                         (hasDodge ? mesh.dodge[2 * i + 1] : 0.0);
        }
    }

    double gapSq = std::numeric_limits<double>::infinity();
    double futureSq = std::numeric_limits<double>::infinity();
    double overflow = 0.0;
    int visible = 0;
    int checked = 0;
    int visibilityChecks = 0;
    for (const TailSample& sample : samples) {
        const double x = vertexX[sample.a] * sample.wa + vertexX[sample.b] * sample.wb +
                         vertexX[sample.c] * sample.wc;
        const double y = vertexY[sample.a] * sample.wa + vertexY[sample.b] * sample.wb +
                         vertexY[sample.c] * sample.wc;
        const double d2 = (x - pointer.x) * (x - pointer.x) + (y - pointer.y) * (y - pointer.y);
        const double next2 = (x - aheadX) * (x - aheadX) + (y - aheadY) * (y - aheadY);
        if (d2 < gapSq || next2 < futureSq) {
            const bool accepted = !useSeen || std::min(d2, next2) > 135.0 * 135.0 ||
                                  visibilityChecks++ >= 12 ||
                                  (useSeen && sim.tailContactAt(x, y));
            if (accepted) {
                gapSq = std::min(gapSq, d2);
                futureSq = std::min(futureSq, next2);
            }
        }
        overflow = std::max(overflow, view.left - x);
        overflow = std::max(overflow, x - view.right);
        overflow = std::max(overflow, view.top - y);
        overflow = std::max(overflow, y - view.bottom);
        if (sample.exposed && useOccluded && checked < 10) {
            ++checked;
            if (x > view.left && x < view.right && y > view.top && y < view.bottom &&
                !sim.tailOccludedAt(x, y)) {
                ++visible;
            }
        }
    }
    Measure result;
    result.gap = std::sqrt(gapSq);
    result.future = std::sqrt(futureSq);
    result.overflow = overflow;
    result.visible = visible;
    result.covered = clearPart >= 0 && coversTail(mesh, vertexX, vertexY, clearPart, pointer.x, pointer.y);
    return result;
}

bool TailDodge::plan(Sim& sim, SoftMesh& mesh, const PointerState& pointer, double aheadX,
                     double aheadY, const View& view, double scale, double radius, double danger,
                     int clearPart, TailPose& out) {
    const TailPose dodge[] = {
        {-0.58, 30.0, 0.0},   {-0.72, 125.0, 0.0},  {-0.82, 115.0, 0.0},
        {-0.49, -90.0, 0.0},  {-0.16, -138.0, 0.0}, {-0.28, 130.0, 0.0},
        {0.29, -42.0, 0.0},   {0.23, 45.0, 0.0},     {0.08, 105.0, 0.0},
        {-0.53, 94.0, 48.0},  {-0.24, -100.0, -43.0},
    };
    TailPose choices[16];
    int count = 0;
    const auto add = [&](const TailPose& pose) {
        if (count < 16) choices[count++] = pose;
    };
    if (!isRest(target)) add(target);
    if (!isRest(current)) add(current);
    for (const TailPose& pose : dodge) add(mixPose({}, pose, scale));
    if (clearPart >= 0) add(mixPose({}, {-0.72, 195.0, 0.0}, scale));
    const double rootDistance = std::hypot(pointer.x - TAIL_PIVOT_X, pointer.y - TAIL_PIVOT_Y);
    if (rootDistance < 230.0) {
        const double sign = pointer.y < 743.0 ? 1.0 : -1.0;
        add({-0.24 * scale, 25.0 * sign * scale, 48.0 * sign * scale});
    }

    TailPose best = clearPart >= 0 ? TailPose{} : target;
    bool hasBest = clearPart < 0;
    double bestScore = -std::numeric_limits<double>::infinity();
    for (int i = 0; i < count; ++i) {
        const TailPose& pose = choices[i];
        const Measure end =
            measure(sim, mesh, pose, pointer, aheadX, aheadY, view, false, false, true, clearPart);
        if (clearPart >= 0 && (end.covered || end.gap < radius * 0.28)) continue;
        const TailPose halfPose = mixPose(current, pose, 0.52);
        const TailPose earlyPose = mixPose(current, pose, 0.24);
        const Measure half =
            measure(sim, mesh, halfPose, pointer, aheadX, aheadY, view, false, false, false, -1);
        const Measure early =
            measure(sim, mesh, earlyPose, pointer, aheadX, aheadY, view, false, false, false, -1);
        const double startOverlap = std::max(0.0, radius - danger);
        const double crossing = std::max({0.0, radius - half.gap - startOverlap * 0.45,
                                          radius - early.gap - startOverlap * 0.8});
        const double travel = std::abs(pose.angle - current.angle) * 105.0 +
                              std::abs(pose.down - current.down) * 0.4 +
                              std::abs(pose.root - current.root) * 0.25;
        const double clearance = std::min(radius * 1.8, end.gap) * 1.45;
        const double anticipation = std::min(radius * 1.25, end.future) * 0.45;
        const double visibility = end.visible * 2.1 - (end.visible == 0 ? 16.0 : 0.0);
        const double overflow = std::max({end.overflow, half.overflow, early.overflow});
        const double score = clearance + anticipation + visibility - overflow * 8.0 -
                             crossing * 2.0 - travel * 0.22;
        if (score > bestScore) {
            bestScore = score;
            best = pose;
            hasBest = true;
        }
    }
    if (hasBest) out = best;
    return hasBest;
}

double TailDodge::track(Sim& sim, const PointerState& pointer, double dt, const View& view,
                        double scale, bool contact) {
    SoftMesh& mesh = sim.meshes[model::Tail];
    if (!mesh.present || scale <= 0.0) {
        target = {};
        alert = quiet = cooldown = 0.0;
        wasContact = needsDodge = pausedForChase = canCorrect = false;
        poseHold = stillTime = 0.0;
        hasPrevious = hasLastContact = hasPlanAt = false;
        return 0.0;
    }
    if (!samplesBuilt) buildSamples(mesh);
    cooldown = std::max(0.0, cooldown - dt);
    poseHold = std::max(0.0, poseHold - dt);
    if (!pointer.active) {
        target = {};
        hasPrevious = hasLastContact = hasPlanAt = false;
        vx = vy = alert = quiet = cooldown = 0.0;
        wasContact = needsDodge = pausedForChase = canCorrect = false;
        poseHold = stillTime = 0.0;
        return 0.0;
    }

    const double css = view.worldPerCss;
    const double radius = clampd(css * 15.0, 25.0, 56.0);
    const double scope = clampd(scale, 0.0, 1.0);
    const double prevX = hasPrevious ? previousX : pointer.x;
    const double prevY = hasPrevious ? previousY : pointer.y;
    const double unit = 1.0 / std::max(0.008, dt);
    const double ease = 1.0 - std::exp(-dt * 18.0);
    vx += (clampd((pointer.x - prevX) * unit, -1500.0, 1500.0) - vx) * ease;
    vy += (clampd((pointer.y - prevY) * unit, -1500.0, 1500.0) - vy) * ease;
    previousX = pointer.x;
    previousY = pointer.y;
    hasPrevious = true;
    const double aheadX = pointer.x + clampd(vx * 0.065, -radius, radius);
    const double aheadY = pointer.y + clampd(vy * 0.065, -radius, radius);

    if (contact) {
        hasLastContact = true;
        lastContactX = pointer.x;
        lastContactY = pointer.y;
    }
    if (contact && !wasContact) {
        needsDodge = true;
        if (hasPlanAt && !pausedForChase && std::hypot(vx, vy) / css > 165.0) {
            target = current;
            poseHold = std::max(poseHold, 0.32);
            pausedForChase = true;
        }
    }
    wasContact = contact;
    if (!hasLastContact) return 0.0;

    const double movement =
        hasPlanAt ? std::hypot(pointer.x - planAtX, pointer.y - planAtY)
                  : std::numeric_limits<double>::infinity();
    if (contact || movement <= radius * 0.6) quiet = 0.0;
    else quiet += dt;

    const bool moved = movement > radius * 0.28;
    const bool engaged = !isRest(target) || amount > 0.025;
    if (cooldown <= 0.0 && (needsDodge || (engaged && moved))) {
        cooldown = 0.085;
        const Measure near =
            measure(sim, mesh, current, pointer, aheadX, aheadY, view, true, true, false, -1);
        if (contact || near.gap < radius * 0.76 || near.future < radius * 0.68) {
            if (poseHold > 0.0) return alert;
            const bool hadPlan = hasPlanAt;
            TailPose planned = target;
            if (plan(sim, mesh, pointer, aheadX, aheadY, view, scope, radius, near.gap, -1, planned)) {
                target = planned;
            }
            canCorrect = hadPlan && (moved || canCorrect);
            stillTime = 0.0;
            planAtX = previousX;
            planAtY = previousY;
            hasPlanAt = true;
            poseHold = 0.24;
            pausedForChase = false;
            quiet = 0.0;
        } else if (engaged && quiet > 0.17) {
            const TailPose probe = mixPose(current, {}, 0.36);
            const Measure next =
                measure(sim, mesh, probe, pointer, aheadX, aheadY, view, false, false, false, -1);
            if (next.gap > radius * 1.15 && next.future > radius && !(next.overflow > 0.0)) {
                const bool small = std::abs(probe.angle) < 0.035 && std::abs(probe.down) < 12.0 &&
                                   std::abs(probe.root) < 10.0;
                if (small) {
                    const Measure rest = measure(sim, mesh, {}, pointer, aheadX, aheadY, view, false,
                                                 false, false, -1);
                    target = rest.gap > radius * 1.5 && rest.future > radius * 1.25 &&
                                     !(rest.overflow > 0.0)
                                 ? TailPose{}
                                 : probe;
                } else {
                    target = probe;
                }
            } else {
                target = current;
            }
        }
        needsDodge = false;
    }

    const bool settled = std::abs(current.angle - target.angle) < 0.02 &&
                         std::abs(current.down - target.down) < 4.0 &&
                         std::abs(current.root - target.root) < 4.0;
    if (canCorrect && poseHold <= 0.0 && settled && contact && !moved &&
        std::hypot(vx, vy) / css < 20.0 && sim.tailContactAt(pointer.x, pointer.y)) {
        stillTime += dt;
        if (stillTime >= 0.16) {
            canCorrect = false;
            const Measure near =
                measure(sim, mesh, current, pointer, pointer.x, pointer.y, view, true, false, false, -1);
            TailPose escape;
            if (plan(sim, mesh, pointer, pointer.x, pointer.y, view, scope, radius, near.gap,
                     model::Tail, escape)) {
                target = escape;
                planAtX = previousX;
                planAtY = previousY;
                hasPlanAt = true;
                poseHold = 0.24;
            }
        }
    } else {
        stillTime = 0.0;
    }
    alert = (!isRest(target) || amount > 0.025) ? 1.0 : 0.0;
    return alert;
}

/* --------------------------------- runtime -------------------------------- */

Sim::Sim() {
    buildMeshes();
    initPawFrames();
    tailDodge_.buildSamples(meshes[model::Tail]);
    resetState();
}

void Sim::buildMeshes() {
    SoftMesh& body = meshes[model::Body];
    body.initGeometry(model::Body, 54.0, 10.0);
    body.prepareBody();

    const auto addFollower = [&](int part, double cell, double follow, double lag, double touch,
                                 double press, double tipFlow, double stiffness, double clampValue) {
        SoftMesh& m = meshes[part];
        m.initGeometry(part, cell, 8.0);
        m.prepareFollower(follow, lag, touch, press, tipFlow, stiffness, clampValue);
        m.finishFollower(body);
    };
    addFollower(model::Haunches, 62.0, 0.78, 0.0, 0.35, 0.8, 0.0, 1.0, 1.0);
    addFollower(model::Ears, 50.0, P.followEars, P.earTipLag, 0.55, 0.5, 0.0, 0.95, 1.5);
    addFollower(model::ChestRuff, 54.0, 0.62, 0.0, 0.45, 0.65, 0.0, 0.85, 1.25);
    addFollower(model::Limbs, 42.0, 0.55, 0.0, 0.22, 0.3, 0.0, 1.2, 0.8);
    addFollower(model::Face, 34.0, 0.86, 0.0, 0.25, 0.3, 0.0, 2.2, 0.55);
    addFollower(model::HairWings, 44.0, P.followHair, P.hairTipLag, 0.82, 0.6, 0.55, 0.75, 1.6);
    addFollower(model::HairLocks, 40.0, P.followHair, P.hairTipLag, 0.58, 0.5, 0.3, 0.95, 1.2);
    addFollower(model::Tail, 62.0, P.followTail, P.tailTipLag, 0.55, 0.5, 0.0, 0.85, 1.7);
    addFollower(model::Ahoge, 26.0, P.followAhoge, P.ahogeTipLag, 0.9, 0.6, 0.7, 0.8, 1.7);

    meshes[model::Ears].isEars = true;
    meshes[model::Tail].isTail = true;
    meshes[model::Limbs].isLimbs = true;
    meshes[model::Face].isFace = true;
    body_ = &meshes[model::Body];
    tail_ = &meshes[model::Tail];
    limbs_ = &meshes[model::Limbs];
    face_ = &meshes[model::Face];
    const Rect& b = model::bounds[model::Body];
    pivotX_ = b.x + b.w * 0.5;
    pivotY_ = b.y + b.h * 0.62;
}

void Sim::initPawFrames() {
    if (!limbs_) return;
    const int n = limbs_->count() * 2;
    for (PawFrame& frame : pawFrames_) {
        frame.positions.assign(n, 0.0f);
        frame.timeNs = std::numeric_limits<int64_t>::min();
    }
    paw_.applied.assign(n, 0.0);
    paw_.regrabOffsets.reserve(n);
}

void Sim::clearPawDrawFrames() {
    pawFrames_[0].timeNs = std::numeric_limits<int64_t>::min();
    pawFrames_[1].timeNs = std::numeric_limits<int64_t>::min();
}

void Sim::resetState() {
    if (paw_.meshApplied) paw_.reset(limbs_);
    for (SoftMesh& m : meshes) {
        if (!m.present) continue;
        m.pos = m.rest;
        m.prev = m.rest;
        m.target = m.rest;
        std::fill(m.tweight.begin(), m.tweight.end(), 0.0);
        if (!m.dodge.empty()) std::fill(m.dodge.begin(), m.dodge.end(), 0.0);
        m.out.positions = m.out.rest;
        m.snapPrev = m.out.rest;
        m.snapCurr = m.out.rest;
    }
    pointer = {};
    mood = {};
    head = {};
    tailDodge_.reset();
    tailRub_.reset();
    reactions_.reset();
    paw_.reset(limbs_);
    poutHold_ = 0.0;
    captureSide_ = 0;
    pawContact_ = false;
    inputHead_ = 0;
    inputCount_ = 0;
    clearPawDrawFrames();
    nextPawFrame_ = 0;
    clock_ = 0.0;
    breathScale_ = 1.0;
    started_ = false;
    baseNs_ = 0;
    lastFrameNs_ = 0;
    renderTime_ = 0.0;
    simTime_ = 0.0;
    alpha_ = 1.0f;
    sleeping_ = false;
    idleFor_ = 0.0;
    stepsLastAdvance_ = 0;
    stepsTotal_ = 0;
    cachePawHitBounds();
    posePrev_ = poseCurr_ = computePose();
}

RenderMood Sim::renderMood() const {
    RenderMood out;
    out.eyes = mood.eyes;
    out.poutFace = mood.poutFace;
    out.poutBlink = mood.poutBlink;
    out.poutEyes = mood.poutEyes;
    const double enjoy = unit(paw_.enjoy);
    const double shy = unit(paw_.shy);
    const double anger = unit(paw_.anger);
    if (!(enjoy != 0.0 || shy != 0.0 || anger != 0.0)) return out;

    const bool headContact = pointer.active && pointer.onHead();
    const double opening = smooth(anger / 0.53);
    const double pawClosure = smooth((enjoy - 0.16) / 0.71) * (1.0 - opening);
    const double pawPout = unit((anger - 0.16) / 0.66);
    out.eyes = std::max(unit(mood.eyes) * (headContact ? 1.0 : 1.0 - opening), pawClosure);
    const double blush = 0.80 * smooth(shy);
    out.pawBlush = blush + (0.96 - blush) * smooth(anger / 0.86);
    out.pawShyMarks = unit(shy / 0.26) * (1.0 - smooth(anger / 0.56));
    out.poutFace = std::max(unit(mood.poutFace), pawPout);
    out.poutEyes = mood.poutEyes || pawPout >= 0.5;
    out.pawClosure = pawClosure;
    out.pawAnger = anger;
    return out;
}

EyeState Sim::eyeState(const RenderMood& rm) const {
    EyeState out;
    const double tailClosure = smooth(rm.poutBlink);
    const double c = std::max(rm.eyes, tailClosure);
    const double tailWeight = smooth((tailClosure - rm.eyes) / 0.4);
    double eyeCenterY = 459.0 + 8.0 * tailWeight;
    if (body_) {
        double dx = 0.0, dy = 0.0;
        body_->sampleDisp(364.0, 459.0, dx, dy);
        eyeCenterY += dy;
    }
    const double open = 1.0 - smooth((c - 0.64) / 0.07);
    const double closed = smooth((c - (0.67 - 0.03 * tailWeight)) / 0.07);
    const double eyeSquash = 1.0 - 0.9 * smooth(c);
    const double lidSquash = 1.0 - 0.45 * tailWeight * (1.0 - smooth((c - 0.67) / 0.33));
    const double poutFace = smooth(rm.poutFace);
    const double faceGain = 1.0 / (1.0 - 0.65 * poutFace * (1.0 - poutFace));
    out.alpha[model::Face] = (1.0 - poutFace) * faceGain;
    out.alpha[model::FacePout] = poutFace * faceGain;
    out.alpha[model::EyesOpen] = rm.poutEyes ? 0.0 : open;
    out.alpha[model::EyesPout] = rm.poutEyes ? open : 0.0;
    out.alpha[model::EyesClosed] = closed;
    for (int part : {model::EyesOpen, model::EyesPout}) {
        out.squashY[part] = eyeCenterY;
        out.squashS[part] = eyeSquash;
    }
    out.squashY[model::EyesClosed] = eyeCenterY;
    out.squashS[model::EyesClosed] = lidSquash;
    return out;
}

std::array<float, 6> Sim::faceAffine() const {
    std::array<float, 6> result{1.0f, 0.0f, 0.0f, 1.0f, 0.0f, 0.0f};
    if (!face_ || !face_->present) return result;
    double px = 0.0, py = 0.0, rx = 0.0, ry = 0.0, dx = 0.0, dy = 0.0;
    face_->sampleDisp(364.0, 500.0, px, py);
    face_->sampleDisp(386.0, 500.0, rx, ry);
    face_->sampleDisp(364.0, 522.0, dx, dy);
    constexpr double span = 22.0;
    const double a = (rx - px) / span;
    const double b = (ry - py) / span;
    const double c = (dx - px) / span;
    const double d = (dy - py) / span;
    result = {static_cast<float>(1.0 + a), static_cast<float>(b), static_cast<float>(c),
              static_cast<float>(1.0 + d), static_cast<float>(px - a * 364.0 - c * 500.0),
              static_cast<float>(py - b * 364.0 - d * 500.0)};
    return result;
}

Pose Sim::computePose() const {
    Pose p;
    p.breathScale = static_cast<float>(breathScale_);
    p.pivotX = static_cast<float>(pivotX_);
    p.pivotY = static_cast<float>(pivotY_);
    p.affine = faceAffine();
    const RenderMood rm = renderMood();
    p.poutFace = static_cast<float>(rm.poutFace);
    p.eyes = static_cast<float>(rm.eyes);
    p.poutBlink = static_cast<float>(rm.poutBlink);
    p.pawBlush = static_cast<float>(rm.pawBlush);
    p.pawShyMarks = static_cast<float>(rm.pawShyMarks);
    return p;
}

Pose Sim::pose() const {
    if (alpha_ >= 1.0f) return poseCurr_;
    if (alpha_ <= 0.0f) return posePrev_;
    const float t = alpha_;
    const auto lerp = [t](float a, float b) { return a + (b - a) * t; };
    Pose p;
    p.breathScale = lerp(posePrev_.breathScale, poseCurr_.breathScale);
    p.pivotX = lerp(posePrev_.pivotX, poseCurr_.pivotX);
    p.pivotY = lerp(posePrev_.pivotY, poseCurr_.pivotY);
    for (int i = 0; i < 6; ++i) p.affine[i] = lerp(posePrev_.affine[i], poseCurr_.affine[i]);
    p.poutFace = lerp(posePrev_.poutFace, poseCurr_.poutFace);
    p.eyes = lerp(posePrev_.eyes, poseCurr_.eyes);
    p.poutBlink = lerp(posePrev_.poutBlink, poseCurr_.poutBlink);
    p.pawBlush = lerp(posePrev_.pawBlush, poseCurr_.pawBlush);
    p.pawShyMarks = lerp(posePrev_.pawShyMarks, poseCurr_.pawShyMarks);
    return p;
}

void Sim::updateOutputs() {
    for (SoftMesh& m : meshes) {
        if (m.present) m.writeInterpolated(alpha_);
    }
}

DebugState Sim::debug() const {
    DebugState d;
    d.stepsLastAdvance = stepsLastAdvance_;
    d.stepsTotal = stepsTotal_;
    d.sleeping = sleeping_;
    d.idleSleepEnabled = idleSleepEnabled_;
    d.pointerActive = pointer.active;
    d.pointerDragging = pointer.dragging;
    d.pointerX = static_cast<float>(pointer.x);
    d.pointerY = static_cast<float>(pointer.y);
    d.pointerPress = static_cast<float>(pointer.press);
    d.pointerSpeed = static_cast<float>(pointer.speed);
    d.pointerCssSpeed = static_cast<float>(pointer.cssSpeed);
    d.pawSide = captureSide_;
    d.pawContact = pawContact_;
    d.pawActive = paw_.active;
    d.pawEnjoy = static_cast<float>(paw_.enjoy);
    d.pawShy = static_cast<float>(paw_.shy);
    d.pawAnger = static_cast<float>(paw_.anger);
    d.pawGrab = static_cast<float>(paw_.grab);
    d.pawPull = static_cast<float>(paw_.pull);
    d.headX = static_cast<float>(head.x);
    d.headY = static_cast<float>(head.y);
    d.headRot = static_cast<float>(head.rot);
    d.earL = static_cast<float>(mood.earL);
    d.earR = static_cast<float>(mood.earR);
    d.tailAngle = static_cast<float>(tailDodge_.current.angle);
    d.tailDown = static_cast<float>(tailDodge_.current.down);
    d.tailRoot = static_cast<float>(tailDodge_.current.root);
    d.tailAmount = static_cast<float>(tailDodge_.amount);
    d.fast = static_cast<float>(mood.fast);
    d.fastAmt = static_cast<float>(mood.fastAmt);
    d.tail = static_cast<float>(mood.tail);
    d.tailAmt = static_cast<float>(mood.tailAmt);
    d.pout = static_cast<float>(mood.pout);
    d.poutEyes = renderMood().poutEyes;
    d.worldPerCss = static_cast<float>(worldPerCss_);
    d.unitsPerDp = static_cast<float>(unitsPerDp_);
    d.pointerZone = pointer.zone;
    d.hitPartAtPointer = hitTestAt(pointer.x, pointer.y).part;
    d.pawPhase = paw_.phase;
    d.interpolation = alpha_;
    return d;
}

/* ------------------------------ control state ----------------------------- */

void Sim::updateBreath() {
    breathScale_ = 1.0 + std::sin(clock_ * TAU * P.breathSpeed) * P.breathAmp;
}

double Sim::cssScale() const {
    // Touch events arrive between frames. The JNI camera inverse uses the
    // displayed (interpolated) pose, so CSS/world ratios must do the same.
    const double displayBreath = pose().breathScale;
    const double units = unitsPerDp_ > 1e-6 ? unitsPerDp_ : 1.0;
    return displayBreath / units;
}

double Sim::cssX(double worldX) const {
    return (worldX - pivotX_) * cssScale();
}

double Sim::cssY(double worldY) const {
    return (worldY - pivotY_) * cssScale();
}

double Sim::pawWorldPerCss() const {
    const double scaleValue = cssScale();
    return scaleValue > 1e-9 ? 1.0 / scaleValue : 1.0;
}

double Sim::fingerRadius() const {
    return std::max(68.0, P.radius * worldPerCss_) * (0.75 + 0.25 * pointer.press);
}

View Sim::tailView() const {
    const double left = viewportSet_ ? viewLeft_ : 0.0;
    const double top = viewportSet_ ? viewTop_ : 0.0;
    const double right = viewportSet_ ? viewRight_ : 1280.0;
    const double bottom = viewportSet_ ? viewBottom_ : 900.0;
    const double inv = 1.0 / breathScale_;
    View v;
    v.left = pivotX_ + (left - pivotX_) * inv + 8.0;
    v.top = pivotY_ + (top - pivotY_) * inv + 8.0;
    v.right = pivotX_ + (right - pivotX_) * inv - 8.0;
    v.bottom = pivotY_ + (bottom - pivotY_) * inv - 8.0;
    v.worldPerCss = (unitsPerDp_ > 1e-6 ? unitsPerDp_ : 1.0) / breathScale_;
    return v;
}

void Sim::sampleTailRub(double cx, double cy, int64_t timeNs, bool contact) {
    if (P.tailPet <= 0.0 || !tail_ || !tail_->present) return;
    const double seconds = static_cast<double>(timeNs) * 1e-9;
    if (tailRub_.sample(cx, cy, seconds, contact)) poutHold_ = 0.8;
}

void Sim::updatePointerMotion(double dt, int64_t nowNs) {
    const double raw =
        pointer.active ? std::hypot(pointer.x - pointer.lastTickX, pointer.y - pointer.lastTickY) /
                             std::max(dt, 1.0 / 240.0)
                       : 0.0;
    const double capped = std::min(raw, 6000.0);
    const double units = unitsPerDp_ > 1e-6 ? unitsPerDp_ : 1.0;
    const double frameCss = std::min(raw / units, 6000.0);
    double idle = 1e9;
    if (pointer.hasEventTime) {
        idle = std::max(0.0, static_cast<double>(nowNs - pointer.lastEventNs) * 1e-9);
    }
    const double eventCss = pointer.active && pointer.hasEventTime && idle < 0.3
                                ? pointer.eventSpeed * (1.0 - idle / 0.3)
                                : 0.0;
    const double cssRaw = std::min(std::max(frameCss, eventCss), 6000.0);
    const double k = std::min(1.0, dt * 20.0);
    mood.speed += (capped - mood.speed) * k;
    mood.cssSpeed += (cssRaw - mood.cssSpeed) * k;
    pointer.speed = mood.speed;
    pointer.cssSpeed = mood.cssSpeed;
}

void Sim::updatePointerZone() {
    if (captureSide_ != 0) {
        pointer.zone = PointerState::Paw;
        return;
    }
    if (!pointer.active) {
        pointer.zone = PointerState::None;
        return;
    }
    pointer.zone = findZoneAt(pointer.x, pointer.y);
}

void Sim::updatePout(double dt, double tailScale) {
    const bool poutActive = tailScale > 0.0 && poutHold_ > 0.0;
    const double poutDecay = tailScale > 0.0 ? std::max(0.0, dt - poutHold_) : dt;
    poutHold_ = tailScale > 0.0 ? std::max(0.0, poutHold_ - dt) : 0.0;
    mood.pout = tailScale > 0.0
                    ? clampd(mood.pout + (poutActive ? (dt - poutDecay) / 0.24 : 0.0) -
                                 poutDecay / 1.2,
                             0.0, 1.0)
                    : 0.0;

    const bool poutEyes = poutActive || (mood.poutEyes && mood.pout > 0.29);
    const double blink = mood.poutBlink;
    if (blink >= 1.0) {
        mood.poutEyes = poutEyes;
        const double hold = blink + dt / 0.045;
        if (hold < 2.0) mood.poutBlink = hold;
        else {
            mood.poutBlink = clampd(1.0 - (hold - 2.0) * 0.045 / (poutEyes ? 0.14 : 0.17), 0.0,
                                    0.999);
        }
    } else if (poutEyes != mood.poutEyes) {
        const double closeTime = poutEyes ? 0.12 : 0.14;
        const double close = blink + dt / closeTime;
        if (close >= 1.0 || mood.eyes >= 0.74) {
            mood.poutEyes = poutEyes;
            mood.poutBlink = 1.0 + std::max(0.0, close - 1.0) * closeTime / 0.045;
        } else {
            mood.poutBlink = close;
        }
    } else {
        mood.poutBlink = std::max(0.0, blink - dt / (poutEyes ? 0.14 : 0.17));
    }
    const double faceTarget = mood.poutEyes ? 1.0 : 0.0;
    const double faceStep = dt / 0.09;
    mood.poutFace += clampd(faceTarget - mood.poutFace, -faceStep, faceStep);
}

void Sim::updateMood(double dt) {
    const bool onHead = pointer.active && pointer.onHead();
    const double sp = pointer.speed;
    const double fastSp = pointer.cssSpeed;
    constexpr double fastSpeed = 500.0;
    if (onHead) {
        if (fastSp > fastSpeed) {
            mood.fastClock += dt;
            if (mood.fastClock >= 0.1) mood.fastHold = 0.5;
        } else {
            mood.fastClock = std::max(0.0, mood.fastClock - dt * 3.0);
        }
        mood.fastHold = std::max(0.0, mood.fastHold - dt);
    } else {
        mood.fastClock = 0.0;
        mood.fastHold = std::max(0.0, mood.fastHold - dt * 1.8);
    }
    const double fastTarget = onHead && (fastSp > fastSpeed || mood.fastHold > 0.0) ? 1.0 : 0.0;
    mood.fast += (fastTarget - mood.fast) * std::min(1.0, dt * (fastTarget > mood.fast ? 9.0 : 4.0));
    mood.fast = clampd(mood.fast, 0.0, 1.0);
    mood.fastAmt = mood.fast * P.fastPet;
    const double eyeTarget = P.fastPet > 0.0 ? smooth((mood.fast - 0.12) / 0.7) : 0.0;
    mood.eyes += (eyeTarget - mood.eyes) * std::min(1.0, dt * (eyeTarget > mood.eyes ? 16.0 : 9.0));
    mood.eyes = clampd(mood.eyes, 0.0, 1.0);

    const double tailScale = clampd(P.tailPet, 0.0, 1.5);
    const bool tailVisible = tail_ && tail_->present;
    const bool contact = tailScale > 0.0 && tailVisible && pointer.active &&
                         pointer.zone == PointerState::Tail;
    PointerState tailPointer = pointer;
    if (captureSide_ != 0) tailPointer.active = false;
    const double alert = tail_ ? tailDodge_.track(*this, tailPointer, dt, tailView(),
                                                  tailVisible ? tailScale : 0.0, contact)
                               : 0.0;
    mood.tail += (alert - mood.tail) * (1.0 - std::exp(-dt * (alert > mood.tail ? 15.0 : 7.0)));
    mood.tailAmt = mood.tail * tailScale;

    updatePout(dt, tailScale);

    const double speedFrac = clampd(sp / 800.0, 0.0, 1.0);
    double earL = 0.0, earR = 0.0;
    if (pointer.active && pointer.press > 0.02) {
        if (pointer.zone == PointerState::EarLeft) {
            earL = 0.95 * pointer.press + 0.15 * speedFrac;
            earR = 0.30 * pointer.press;
        } else if (pointer.zone == PointerState::EarRight) {
            earR = 0.95 * pointer.press + 0.15 * speedFrac;
            earL = 0.30 * pointer.press;
        } else if (pointer.zone == PointerState::Head) {
            earL = earR = 0.70 * pointer.press + 0.18 * speedFrac + 0.15 * smooth(mood.fast);
        }
    }
    if (!onHead) earL = earR = -0.16 * clampd(mood.tailAmt, 0.0, 1.0);
    earL = clampd(earL, -0.3, 1.4);
    earR = clampd(earR, -0.3, 1.4);
    const double earRate =
        dt * (std::abs(earL) + std::abs(earR) > std::abs(mood.earL) + std::abs(mood.earR) ? 10.0
                                                                                          : 5.0);
    mood.earL += (earL - mood.earL) * std::min(1.0, earRate);
    mood.earR += (earR - mood.earR) * std::min(1.0, earRate);
}

void Sim::updateHeadPose(double dt) {
    const Rect& b = model::bounds[model::Body];
    const double cx = b.x + b.w * 0.5;
    const bool onHead = pointer.active && pointer.press > 0.02 && pointer.onHead();
    double tx = 0.0, ty = 0.0, trot = 0.0;
    const double fast = clampd(mood.fastAmt, 0.0, 1.3);
    if (onHead) {
        const double nx = clampd((pointer.x - cx) / (b.w * 0.5), -1.0, 1.0);
        tx = nx * (13.0 * pointer.press + 5.0 * std::min(1.0, fast));
        ty = 7.0 * pointer.press * (1.0 - std::min(1.0, fast)) -
             std::min(30.0, 27.0 * fast);
        trot = nx * (0.055 * pointer.press + 0.012 * std::min(1.0, fast));
    } else if (mood.tailAmt > 0.002 && tailDodge_.hasLastContact) {
        const double nx = clampd((tailDodge_.lastContactX - cx) / (b.w * 0.5), -1.0, 1.0);
        const double amt = clampd(mood.tailAmt, 0.0, 1.0);
        tx = nx * 14.0 * amt;
        ty = -4.0 * amt;
        trot = nx * 0.055 * amt;
    }
    head.tx = tx;
    head.ty = ty;
    head.trot = trot;
    const double k = 150.0 + 55.0 * std::min(1.0, onHead ? fast : 0.0);
    const double c = 14.0;
    head.vx += (tx - head.x) * k * dt - head.vx * c * dt;
    head.vy += (ty - head.y) * k * dt - head.vy * c * dt;
    head.vrot += (trot - head.rot) * k * dt - head.vrot * c * dt;
    head.x += head.vx * dt;
    head.y += head.vy * dt;
    head.rot += head.vrot * dt;
}

void Sim::driveAll() {
    driveBody();
    driveEars();
    driveFollowers();
}

void Sim::driveBody() {
    SoftMesh& body = *body_;
    const Rect& b = model::bounds[model::Body];
    const double px = b.x + b.w * 0.5;
    const double py = BODY_PIVOT_Y;
    const double cs = std::cos(head.rot);
    const double sn = std::sin(head.rot);
    const int n = body.count();
    for (int i = 0; i < n; ++i) {
        const double ox = body.rest[2 * i];
        const double oy = body.rest[2 * i + 1];
        const double w = 1.0 - smooth((oy - HEAD_ZONE_TOP) / (HEAD_ZONE_BOTTOM - HEAD_ZONE_TOP));
        if (w > 0.001) {
            const double dx = ox - px;
            const double dy = oy - py;
            body.target[2 * i] = px + dx * cs - dy * sn + head.x * w;
            body.target[2 * i + 1] = py + dx * sn + dy * cs + head.y * w;
            body.tweight[i] = 0.34 * w;
        } else {
            body.target[2 * i] = ox;
            body.target[2 * i + 1] = oy;
            body.tweight[i] = 0.0;
        }
    }
}

void Sim::driveFollowers() {
    for (int part : followers) {
        if (part != model::Ears) driveFollower(part);
    }
}

void Sim::driveFollower(int part) {
    SoftMesh& mesh = meshes[part];
    if (!mesh.present) return;
    const int n = mesh.count();
    for (int i = 0; i < n; ++i) {
        double dx = 0.0, dy = 0.0;
        mesh.sampleBodyDisp(*body_, i, dx, dy);
        const double t = mesh.rootT[i];
        mesh.target[2 * i] = mesh.rest[2 * i] + dx;
        mesh.target[2 * i + 1] = mesh.rest[2 * i + 1] + dy;
        mesh.tweight[i] = mesh.followBase * (1.0 - t * mesh.tipLag);
    }
}

void Sim::driveEars() {
    SoftMesh& mesh = meshes[model::Ears];
    if (!mesh.present) return;
    const double foldScale = P.earFold;
    const double foldL = clampd(mood.earL * foldScale, -0.5, 1.7);
    const double foldR = clampd(mood.earR * foldScale, -0.5, 1.7);
    const double angleL = -foldL * 0.36;
    const double angleR = foldR * 0.36;
    const double csL = std::cos(angleL), snL = std::sin(angleL);
    const double csR = std::cos(angleR), snR = std::sin(angleR);
    const int n = mesh.count();
    for (int i = 0; i < n; ++i) {
        const double ox = mesh.rest[2 * i];
        const double oy = mesh.rest[2 * i + 1];
        const bool left = ox < EAR_SPLIT_X;
        const double fold = left ? foldL : foldR;
        const double pivotX = left ? 304.0 : 424.0;
        const double cs = left ? csL : csR;
        const double sn = left ? snL : snR;
        const double dx = ox - pivotX;
        const double dy = oy - 344.0;
        const double amount = std::max(0.0, fold);
        const double fx = pivotX + dx * cs - dy * sn + (left ? -5.0 : 5.0) * amount;
        const double fy = 344.0 + dx * sn + dy * cs + 9.0 * amount;
        double bdx = 0.0, bdy = 0.0;
        mesh.sampleBodyDisp(*body_, i, bdx, bdy);
        mesh.target[2 * i] = fx + bdx;
        mesh.target[2 * i + 1] = fy + bdy;
        const double t = mesh.rootT[i];
        mesh.tweight[i] =
            std::min(0.92, mesh.followBase * (1.0 - t * mesh.tipLag) + 0.28 * std::abs(fold));
    }
}

void Sim::stepMeshes() {
    const bool rubPointer =
        P.tailPet > 0.0 && (pointer.zone == PointerState::Tail || tailDodge_.amount > 0.03);
    const bool live = pointer.active && captureSide_ == 0;
    for (int part = 0; part < model::PartCount; ++part) {
        SoftMesh& mesh = meshes[part];
        if (!mesh.present) continue;
        const bool useTouch = live && !(part == model::Tail && rubPointer);
        mesh.step(kStep, pointer, useTouch);
    }
}

void Sim::stepIdleSway() {
    // Idle sleep parks the body, paw, tail-dodge planner and expression
    // physics, but the always-on reaction sway on tail/ears/ahoge (and the
    // energy-driven hair sway) must keep running. Otherwise those parts would
    // freeze at whatever offset the last tick left them, and resuming would
    // start from a stale impulse. Only these reaction-driven follower grids
    // step; their body sampling is static because the body is asleep.
    static constexpr int idleParts[] = {model::Tail, model::Ears, model::Ahoge,
                                        model::HairWings, model::HairLocks};
    if (tail_) tailDodge_.clear(*tail_);
    for (int part : idleParts) {
        if (part == model::Ears) driveEars();
        else driveFollower(part);
    }
    for (int part : idleParts) {
        SoftMesh& mesh = meshes[part];
        if (mesh.present) mesh.step(kStep, pointer, false);
    }
    reactions_.update(meshes, pointer, kStep, mood);
}

bool Sim::canSleep() const {
    if (pointer.active) return false;
    if (paw_.active || paw_.phase != PawReaction::Idle) return false;
    if (!isRest(tailDodge_.target) || !isRest(tailDodge_.current) || tailDodge_.amount >= 0.002) {
        return false;
    }
    if (std::abs(head.x) > 0.02 || std::abs(head.y) > 0.02 || std::abs(head.rot) > 0.002 ||
        std::abs(head.vx) > 0.2 || std::abs(head.vy) > 0.2 || std::abs(head.vrot) > 0.1) {
        return false;
    }
    return true;
}

void Sim::tick(bool physics) {
    simTime_ += kStep;
    clock_ += kStep;
    updateBreath();
    const int64_t nowNs =
        baseNs_ + static_cast<int64_t>(std::llround(simTime_ * 1e9));

    pointer.press += (pointer.targetPress - pointer.press) * std::min(1.0, kStep * 14.0);
    updatePointerMotion(kStep, nowNs);
    updatePointerZone();
    if (captureSide_ != 0 && pointer.active) {
        pawContact_ = pawSideAt(pointer.x, pointer.y) == captureSide_;
    } else {
        pawContact_ = false;
    }
    paw_.update(kStep, pawContact_);
    updateMood(kStep);
    updateHeadPose(kStep);

    pointer.radius = fingerRadius();
    const Rect& bb = model::bounds[model::Body];
    const double icx = bb.x + bb.w * 0.5;
    const double icy = bb.y + bb.h * 0.58;
    const double idx = icx - pointer.x;
    const double idy = icy - pointer.y;
    const double idl = std::hypot(idx, idy);
    const double iden = idl == 0.0 ? 1.0 : idl;
    pointer.inX = idx / iden;
    pointer.inY = idy / iden;
    pointer.vx = pointer.active ? pointer.x - pointer.lastTickX : 0.0;
    pointer.vy = pointer.active ? pointer.y - pointer.lastTickY : 0.0;

    if (physics) {
        tailDodge_.clear(*tail_);
        paw_.clear(limbs_);
        driveAll();
        stepMeshes();
        reactions_.update(meshes, pointer, kStep, mood);
        tailDodge_.update(*tail_, kStep);
        paw_.apply(*limbs_);
        cachePawHitBounds();
    } else if (sleeping_) {
        stepIdleSway();
    }

    pointer.lastTickX = pointer.x;
    pointer.lastTickY = pointer.y;

    if (pointer.active) idleFor_ = 0.0;
    else idleFor_ += kStep;
    if (physics && idleSleepEnabled_ && !sleeping_ && idleFor_ >= kIdleSleepDelay &&
        canSleep()) {
        sleeping_ = true;
    }

    for (SoftMesh& m : meshes) {
        if (m.present) m.takeSnapshot();
    }
    posePrev_ = poseCurr_;
    poseCurr_ = computePose();
}

int Sim::advance(int64_t frameTimeNs) {
    if (!started_) {
        started_ = true;
        baseNs_ = frameTimeNs;
        lastFrameNs_ = frameTimeNs;
        renderTime_ = 0.0;
        simTime_ = 0.0;
        alpha_ = 1.0f;
        stepsLastAdvance_ = 0;
        updateOutputs();
        rememberPawDraw(frameTimeNs);
        return 0;
    }
    if (frameTimeNs > lastFrameNs_) {
        const int64_t gapNs = frameTimeNs - lastFrameNs_;
        const int64_t usedNs = std::min(gapNs, kMaxCatchUpNs);
        // Dropped catch-up time must still move the absolute touch/paw
        // timestamp origin, or event timestamps would run seconds ahead.
        baseNs_ += gapNs - usedNs;
        renderTime_ += static_cast<double>(usedNs) * 1e-9;
        lastFrameNs_ = frameTimeNs;
    }
    int ticks = 0;
    int physical = 0;
    while (ticks < kMaxSteps && simTime_ + 1e-8 < renderTime_) {
        // Exact-boundary inputs take effect on the NEXT tick: an event joins
        // the first not-yet-run tick whose timestamp is strictly greater than
        // event.timeNs. This keeps 60/120/150 Hz on the same tick sequence and
        // prevents a 150 Hz frame (which may have already run the tick at the
        // event's timestamp) from applying it later than lower frame rates.
        // Events stamped at or before the simulated clock are applied right
        // away by touch() when nothing older is still waiting.
        const int64_t tickNs =
            baseNs_ + static_cast<int64_t>(std::llround((simTime_ + kStep) * 1e9));
        drainInputs(tickNs);
        const bool runPhysics = !sleeping_;
        tick(runPhysics);
        if (runPhysics) ++physical;
        ++ticks;
    }
    if (simTime_ + 1e-8 < renderTime_) renderTime_ = simTime_;
    const double over = std::max(0.0, simTime_ - renderTime_);
    if (over <= 1e-8) alpha_ = 1.0f;
    else alpha_ = static_cast<float>(clampd(1.0 - over / kStep, 0.0, 1.0));
    updateOutputs();
    rememberPawDraw(frameTimeNs);
    stepsLastAdvance_ = physical;
    stepsTotal_ += physical;
    return physical;
}

int64_t Sim::clockNowNs() const {
    return baseNs_ + static_cast<int64_t>(std::llround(simTime_ * 1e9));
}

void Sim::enqueueInput(const InputEvent& event) {
    // Only dispatch immediately when no older event is still pending. A late
    // move/up/cancel must never overtake a queued down/move and then be
    // "resurrected" when that older event is consumed on the next tick.
    if (inputCount_ == 0 && event.timeNs <= clockNowNs() + kInputTimeEpsilonNs) {
        dispatchInput(event);
        return;
    }
    if (inputCount_ >= kInputQueueCapacity) {
        // Pathological burst: keep FIFO order and bounded latency by applying
        // the oldest pending event now rather than allocating or dropping it.
        const InputEvent oldest = inputQueue_[inputHead_];
        inputHead_ = (inputHead_ + 1) % kInputQueueCapacity;
        --inputCount_;
        dispatchInput(oldest);
    }
    const int slot = (inputHead_ + inputCount_) % kInputQueueCapacity;
    inputQueue_[slot] = event;
    ++inputCount_;
}

void Sim::drainInputs(int64_t tickNs) {
    // Apply queued events in order before the first tick strictly after their
    // timestamp. Comparing against tickNs (not frame time) keeps the consumed
    // tick identical at 60/120/150 Hz and after a capped catch-up.
    while (inputCount_ > 0) {
        const InputEvent& event = inputQueue_[inputHead_];
        if (event.timeNs + kInputTimeEpsilonNs >= tickNs) break;
        const InputEvent due = event;
        inputHead_ = (inputHead_ + 1) % kInputQueueCapacity;
        --inputCount_;
        dispatchInput(due);
    }
}

void Sim::dispatchInput(const InputEvent& event) {
    switch (event.action) {
        case 0: touchDown(event.x, event.y, event.timeNs); break;
        case 1: touchUp(); break;
        case 2: touchMove(event.x, event.y, event.timeNs); break;
        case 3: touchCancel(); break;
        default: break;
    }
}

void Sim::touch(int action, double x, double y, int64_t timeNs) {
    if (!std::isfinite(x) || !std::isfinite(y)) return;
    if (action < 0 || action > 3) return;
    enqueueInput(InputEvent{action, x, y, timeNs});
}

void Sim::touchDown(double x, double y, int64_t timeNs) {
    if (pointer.active) return;
    sleeping_ = false;
    idleFor_ = 0.0;
    tailRub_.reset();
    const double cx = cssX(x);
    const double cy = cssY(y);
    const PawDown down = pawDownHit(x, y, timeNs);
    bool started = false;
    int capture = 0;
    bool sourceCurrent = false;
    if (down.ok) {
        started = paw_.begin(*limbs_, x, y, cx, cy, down.side, pawWorldPerCss());
        if (started) {
            capture = down.side;
            sourceCurrent = down.current;
        }
    }
    captureSide_ = capture;
    pawContact_ = started && sourceCurrent;
    if (!started) sampleTailRub(cx, cy, timeNs, tailContactAt(x, y));

    pointer.x = pointer.lastTickX = x;
    pointer.y = pointer.lastTickY = y;
    pointer.active = true;
    pointer.dragging = true;
    pointer.targetPress = 1.0;
    pointer.speed = 0.0;
    pointer.cssSpeed = 0.0;
    pointer.eventSpeed = 0.0;
    pointer.hasEventTime = false;
    pointer.lastEventNs = 0;
    pointer.lastMoveNs = timeNs;
    pointer.hasMove = true;
    pointer.lastCssX = cx;
    pointer.lastCssY = cy;
    pointer.vx = pointer.vy = 0.0;
    pointer.zone = captureSide_ != 0 ? PointerState::Paw : PointerState::None;
}

void Sim::touchMove(double x, double y, int64_t timeNs) {
    if (!pointer.active) return;
    const double cx = cssX(x);
    const double cy = cssY(y);
    if (captureSide_ != 0) {
        pawContact_ = pawSideAt(x, y) == captureSide_;
        paw_.move(x, y, cx, cy, pawContact_, pawWorldPerCss());
    } else if (P.tailPet > 0.0 && tail_ && tail_->present) {
        sampleTailRub(cx, cy, timeNs, tailContactAt(x, y));
    }

    if (pointer.hasMove) {
        const double dts = static_cast<double>(timeNs - pointer.lastMoveNs) * 1e-9;
        if (dts > 0.0005) {
            const double inst = std::hypot(cx - pointer.lastCssX, cy - pointer.lastCssY) / dts;
            pointer.eventSpeed = pointer.eventSpeed * 0.35 + inst * 0.65;
            pointer.lastEventNs = timeNs;
            pointer.hasEventTime = true;
        }
    }
    pointer.lastMoveNs = timeNs;
    pointer.lastCssX = cx;
    pointer.lastCssY = cy;
    pointer.hasMove = true;
    pointer.x = x;
    pointer.y = y;
}

void Sim::touchUp() {
    if (!pointer.active) return;
    tailRub_.reset();
    if (captureSide_ != 0) paw_.release();
    captureSide_ = 0;
    pawContact_ = false;
    pointer.active = false;
    pointer.dragging = false;
    pointer.targetPress = 0.0;
    pointer.zone = PointerState::None;
    pointer.speed = 0.0;
    pointer.eventSpeed = 0.0;
    pointer.hasEventTime = false;
    pointer.lastEventNs = 0;
    pointer.lastMoveNs = 0;
    pointer.hasMove = false;
    pointer.vx = pointer.vy = 0.0;
    idleFor_ = 0.0;
}

void Sim::touchCancel() {
    if (!pointer.active) return;
    tailRub_.reset();
    paw_.reset(limbs_);
    clearPawDrawFrames();
    cachePawHitBounds();
    pointer.press = 0.0;
    pointer.vx = pointer.vy = 0.0;
    pointer.cssSpeed = 0.0;
    mood.speed = 0.0;
    mood.cssSpeed = 0.0;
    captureSide_ = 0;
    pawContact_ = false;
    pointer.active = false;
    pointer.dragging = false;
    pointer.targetPress = 0.0;
    pointer.zone = PointerState::None;
    pointer.speed = 0.0;
    pointer.eventSpeed = 0.0;
    pointer.hasEventTime = false;
    pointer.lastEventNs = 0;
    pointer.lastMoveNs = 0;
    pointer.hasMove = false;
    idleFor_ = 0.0;
}

void Sim::setWorldPerCss(float value) {
    if (!std::isfinite(value) || value <= 0.0f) return;
    worldPerCss_ = value;
    if (!viewportSet_) unitsPerDp_ = value;
}

void Sim::setViewport(float left, float top, float right, float bottom, float units) {
    if (!std::isfinite(left) || !std::isfinite(top) || !std::isfinite(right) ||
        !std::isfinite(bottom) || !std::isfinite(units) || units <= 0.0f) {
        return;
    }
    viewLeft_ = left;
    viewTop_ = top;
    viewRight_ = right;
    viewBottom_ = bottom;
    unitsPerDp_ = units;
    viewportSet_ = true;
}

void Sim::setIdleSleep(bool enabled) {
    idleSleepEnabled_ = enabled;
    if (!enabled) sleeping_ = false;
}

void Sim::reset() {
    resetState();
}

#include "simulation_hit.inc"

} // namespace

struct Simulation::Impl {
    Sim sim;
};

Simulation::Simulation() : impl_(std::make_unique<Impl>()) {}
Simulation::~Simulation() = default;
Simulation::Simulation(Simulation&&) noexcept = default;
Simulation& Simulation::operator=(Simulation&&) noexcept = default;

void Simulation::touch(int action, float worldX, float worldY, int64_t timeNs) {
    impl_->sim.touch(action, worldX, worldY, timeNs);
}

int Simulation::advance(int64_t frameTimeNs) {
    return impl_->sim.advance(frameTimeNs);
}

const Mesh& Simulation::mesh(int part) const {
    static const Mesh empty;
    if (part < 0 || part >= model::PartCount) return empty;
    return impl_->sim.meshes[part].out;
}

Pose Simulation::pose() const {
    return impl_->sim.pose();
}

DebugState Simulation::debug() const {
    return impl_->sim.debug();
}

void Simulation::setWorldPerCss(float value) {
    impl_->sim.setWorldPerCss(value);
}

void Simulation::setViewport(float left, float top, float right, float bottom, float unitsPerDp) {
    impl_->sim.setViewport(left, top, right, bottom, unitsPerDp);
}

void Simulation::setIdleSleep(bool enabled) {
    impl_->sim.setIdleSleep(enabled);
}

void Simulation::reset() {
    impl_->sim.reset();
}

} // namespace mera
