// SPDX-License-Identifier: GPL-3.0-or-later
// Included inside simulation.cpp so hit tests share the solver's private data.
// Recover the pixel in the artwork from the triangle that actually moved.
// This also preserves the paw's original side when dragged across the midline.
bool Sim::warpedRestX(const SoftMesh& mesh, double x, double y, bool paw,
                      const std::vector<float>* framePositions, double* restX) const {
    if (framePositions && framePositions->size() != mesh.rest.size()) return false;
    const auto at = [&](int i) -> double {
        return framePositions ? (*framePositions)[i] : mesh.pos[i];
    };
    for (const auto& triangle : mesh.triangles) {
        const int a = triangle.a * 2, b = triangle.b * 2, c = triangle.c * 2;
        const double ax = at(a), bx = at(b), cx = at(c);
        if (x < std::min({ax, bx, cx}) || x > std::max({ax, bx, cx})) continue;
        const double ay = at(a+1), by = at(b+1), cy = at(c+1);
        if (y < std::min({ay, by, cy}) || y > std::max({ay, by, cy})) continue;
        const double ux = bx-ax, uy = by-ay, vx = cx-ax, vy = cy-ay;
        const double det = ux*vy - uy*vx;
        if (std::abs(det) < 1e-6) continue;
        const double s = ((x-ax)*vy - (y-ay)*vx) / det;
        const double t = (ux*(y-ay) - uy*(x-ax)) / det;
        if (s < -1e-6 || t < -1e-6 || s+t > 1.000001) continue;
        const auto restAt = [&](int k) {
            const auto& r = mesh.rest;
            return r[a+k] + s*(r[b+k]-r[a+k]) + t*(r[c+k]-r[a+k]);
        };
        const double rx = restAt(0), ry = restAt(1);
        if (!model::hit(mesh.part, rx, ry) || (paw && !insidePawArt(rx, ry))) continue;
        if (restX) *restX = rx;
        return true;
    }
    return false;
}

void Sim::cachePawHitBounds() {
    const auto& p = limbs_->pos;
    pawBounds_ = {p[0], p[1], p[0], p[1]};
    for (size_t i = 2; i < p.size(); i += 2) {
        pawBounds_.minX = std::min(pawBounds_.minX, p[i]);
        pawBounds_.maxX = std::max(pawBounds_.maxX, p[i]);
        pawBounds_.minY = std::min(pawBounds_.minY, p[i+1]);
        pawBounds_.maxY = std::max(pawBounds_.maxY, p[i+1]);
    }
}

HitResult Sim::hitTestAt(double x, double y, bool aboveTail, int* pawSideOut) const {
    const bool inPaws = x >= pawBounds_.minX && x <= pawBounds_.maxX &&
                        y >= pawBounds_.minY && y <= pawBounds_.maxY;
    if (pawSideOut) {
        *pawSideOut = 0;
        if (!inPaws) return {};
    }
    // All expression slots share one affine lookup. Compute the inverse only
    // if the point was not covered by a higher layer such as the hair.
    bool faceReady = false;
    double faceX = x, faceY = y;
    EyeState fx{};
    for (int i = model::PartCount-1; i >= 0; --i) {
        if (aboveTail && i == model::Tail) break;
        if (i == model::Shadow) continue;
        if (i == model::Limbs) {
            double rx = 0;
            if (inPaws && warpedRestX(*limbs_, x, y, true, nullptr, &rx)) {
                const int side = rx < PAW_SPLIT_X ? -1 : 1;
                if (pawSideOut) *pawSideOut = side;
                return {i, side};
            }
            if (pawSideOut) return {};
            continue;
        }
        if (i == model::Tail) {
            if (warpedRestX(*tail_, x, y, false, nullptr)) return {i, 0};
            continue;
        }
        if (i >= model::Face && i <= model::EyesClosed) {
            if (!faceReady) {
                faceReady = true;
                fx = eyeState(renderMood());
                const auto [a,b,c,d,tx,ty] = faceAffine();
                const double det = a*d - b*c;
                if (std::abs(det) > 1e-6) {
                    faceX = (d*(x-tx) - c*(y-ty)) / det;
                    faceY = (a*(y-ty) - b*(x-tx)) / det;
                }
            }
            if (fx.alpha[i] > 0.003 && model::hit(i, faceX, faceY)) return {i, 0};
            continue;
        }
        double rx = x, ry = y;
        const auto& mesh = meshes[i];
        if (mesh.present) {
            for (int k = 0; k < 2; ++k) {
                double dx, dy;
                mesh.sampleDisp(rx, ry, dx, dy);
                rx = x - dx;
                ry = y - dy;
            }
        }
        if (model::hit(i, rx, ry)) return {i, 0};
    }
    return {};
}

int Sim::pawSideAt(double x, double y) const {
    int side = 0;
    hitTestAt(x, y, false, &side);
    return side;
}
bool Sim::tailContactAt(double x, double y) const { return hitTestAt(x, y).part == model::Tail; }
bool Sim::tailOccludedAt(double x, double y) const { return hitTestAt(x, y, true).part >= 0; }

int Sim::zoneForHit(int part, double x, double y) const {
    using Z = PointerState;
    switch (part) {
        case model::Tail: return Z::Tail;
        case model::Ears: return x < EAR_SPLIT_X ? Z::EarLeft : Z::EarRight;
        case model::Limbs: return Z::Paw;
        case model::ChestRuff:
        case model::Haunches: return Z::Body;
        case model::Body: {
            const auto& b = model::bounds[model::Body];
            return y < b.y + 0.6*b.h ? Z::Head : Z::Body;
        }
        default: return part >= model::Face && part < model::PartCount ? Z::Head : Z::None;
    }
}

int Sim::findZoneAt(double x, double y) const {
    // A narrow gap between tufts should not interrupt a continuous stroke.
    constexpr int offsets[][2] = {{0,0},{0,18},{0,-18},{18,0},{-18,0},
                                  {18,18},{-18,18},{18,-18},{-18,-18}};
    for (const auto& [dx,dy] : offsets) {
        const double px = x+dx, py = y+dy;
        const int zone = zoneForHit(hitTestAt(px,py).part, px, py);
        if (zone != PointerState::None) return zone;
    }
    return PointerState::None;
}

void Sim::rememberPawDraw(int64_t nowNs) {
    if (!paw_.side || paw_.phase == PawReaction::Idle) {
        clearPawDrawFrames();
        return;
    }
    auto& frame = pawFrames_[nextPawFrame_];
    nextPawFrame_ ^= 1;
    frame.timeNs = nowNs;
    frame.side = paw_.side;
    const auto displayed = pose();
    frame.scale = displayed.breathScale;
    frame.px = displayed.pivotX;
    frame.py = displayed.pivotY;
    // Snapshot the interpolated vertices, which can differ from the newest tick.
    frame.positions = limbs_->out.positions;
    const auto& p = frame.positions;
    frame.minX = frame.maxX = p[0];
    frame.minY = frame.maxY = p[1];
    for (size_t i = 2; i < p.size(); i += 2) {
        frame.minX = std::min<double>(frame.minX,p[i]);
        frame.minY = std::min<double>(frame.minY,p[i+1]);
        frame.maxX = std::max<double>(frame.maxX,p[i]);
        frame.maxY = std::max<double>(frame.maxY,p[i+1]);
    }
}

PawDown Sim::pawDownHit(double x, double y, int64_t nowNs) const {
    int current = 0;
    const auto first = hitTestAt(x, y, false, &current);
    if (current) return {true, current, true};
    const int side = paw_.side;
    if (first.part >= 0 || !side || paw_.phase != PawReaction::Rebound || hitTestAt(x,y).part >= 0)
        return {};
    // A fast rebound can move the paw before the frame under the finger is
    // replaced. Only a new press may consult the last two submitted outlines.
    for (int index : {nextPawFrame_^1, nextPawFrame_}) {
        const auto& f = pawFrames_[index];
        if (f.side != side || f.timeNs == std::numeric_limits<int64_t>::min() ||
            nowNs < f.timeNs || nowNs-f.timeNs > 100000000) continue;
        const double ratio = pose().breathScale / f.scale;
        const double fx = f.px + (x-f.px)*ratio, fy = f.py + (y-f.py)*ratio;
        if (fx < f.minX || fx > f.maxX || fy < f.minY || fy > f.maxY) continue;
        double rx = 0;
        if (warpedRestX(*limbs_,fx,fy,true,&f.positions,&rx) && (rx < PAW_SPLIT_X ? -1 : 1) == side)
            return {true, side, false};
    }
    const double radius = 6 * pawWorldPerCss();
    if ((x-PAW_SPLIT_X)*side <= radius || x < pawBounds_.minX-radius || x > pawBounds_.maxX+radius ||
        y < pawBounds_.minY-radius || y > pawBounds_.maxY+radius ||
        warpedRestX(*limbs_,x,y,false,nullptr)) return {};
    constexpr double d = 0.7071067811865476;
    constexpr double dirs[][2] = {{1,0},{0,1},{-1,0},{0,-1},{d,d},{-d,d},{-d,-d},{d,-d}};
    bool inner = false, outer = false;
    for (const auto& [dx,dy] : dirs) {
        for (double distance : {radius/2, radius}) {
            const int near = pawSideAt(x+dx*distance, y+dy*distance);
            if (!near) continue;
            if (near != side) return {};
            (distance < radius ? inner : outer) = true;
        }
    }
    return inner && outer ? PawDown{true, side, false} : PawDown{};
}
