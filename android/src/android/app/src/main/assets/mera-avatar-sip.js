/*
 * Mera work avatar sip scene.
 *
 * Injected into the packaged mera.html?embed=avatar page after it is ready. A drink-capable
 * header makes the WebView rectangular (W x D). The scene keeps the round D x D workspace in the
 * middle, adds an unclipped layer for the cup and the avatar's own typing paws, and animates the
 * laptop, cup and paws on one clock. No new paws are created and no permanent frame loop is
 * installed: the static cup has no rAF, and the sip schedules frames only while it runs.
 */
(function () {
  'use strict';

  var SVG_NS = 'http://www.w3.org/2000/svg';
  var CLASS_READY = 'mera-care-sip-ready';
  var CLASS_AWAY = 'mera-care-sip-away';
  var STYLE_ID = 'mera-care-sip-style';
  var LAYER_ID = 'mera-care-sip-layer';
  var VIEW_ID = 'mera-care-sip-view';
  var STAGE_ID = 'mera-care-sip-stage';
  var CUP_ID = 'mera-care-sip-cup';
  var CUP_IMAGE_ID = 'mera-care-sip-cup-image';
  var PAW_ID_PREFIX = 'mera-care-sip-paw-';

  // Total 4600 ms. The host shows the bubble at 1970 ms and hides it at 3230 ms.
  var DURATION = 4600;
  var T = {
    settleEnd: 160,
    pushEnd: 760,
    reachEnd: 1430,
    slideStart: 1080,
    slideEnd: 1380,
    raiseEnd: 2050,
    holdEnd: 3150,
    lowerEnd: 3400,
    replaceStart: 3510,
    replaceEnd: 3720,
    returnStart: 3760,
    returnEnd: 4020,
    pullStart: 4020,
    pullEnd: 4500,
    typingBlendStart: 4500,
    typingBlendEnd: 4580,
    total: DURATION
  };

  // Art geometry (world coordinates, the 1280 x 900 design space).
  var PAWS = {
    left: {pivotX: 352, pivotY: 663, contactX: 357, contactY: 751},
    right: {pivotX: 457, pivotY: 662, contactX: 442, contactY: 759}
  };
  var BREATH_PIVOT = {x: 364, y: 573.05};
  var LAPTOP_PIVOT = {x: 330, y: 710};
  var LAPTOP_PUSH = 105;
  var LAPTOP_LIFT = 10;

  // The drink PNG is a 256 square; these are the outer alpha bounds shared by the four drinks.
  // The cup is drawn a little smaller than .5 so that both paws reach it without leaving the slot.
  var CUP_SIZE_RATIO = 0.44;
  var CUP_VISIBLE = {left: 0.199, right: 0.868, top: 0.078, bottom: 0.883};
  var GRIP_LEFT = {x: 78 / 256, y: 149 / 256};
  var GRIP_RIGHT = {x: 178 / 256, y: 149 / 256};
  var STRAW = {x: 128 / 256, y: 24 / 256};
  // The actual mouth opening in face.svg, not the old .42/.58 approximation.
  var MOUTH = {x: 364, y: 576};
  var MOUTH_ROTATION = -7;
  var HOLD_ROCK = 1.5;
  var HOLD_LEFT_ROTATION = 16;
  var HOLD_RIGHT_ROTATION = -38;
  var REACH_RIGHT_ROTATION = -78;
  var NEAR_LEFT_RELEASE = {x: 342, y: 728, rot: 5};

  // The Android 16 software scene centers the square in layout and rounds its overflow.
  // The cup and reaching paws stay outside that clip in their sibling SVG.
  var simpleClip = window.__meraCareSimpleClip === true;
  var CSS = [
    'html.' + CLASS_READY + ' .wrap {',
    simpleClip ? '  left: calc(50% - 50vh) !important;' : '  left: 50% !important;',
    '  top: 0 !important;',
    '  right: auto !important;',
    '  bottom: auto !important;',
    '  width: 100vh !important;',
    '  height: 100vh !important;',
    simpleClip ? '  border-radius: 50% !important;' : [
      '  transform: translateX(-50%) !important;',
      '  clip-path: circle(50% at 50% 50%) !important;',
      '  -webkit-clip-path: circle(50% at 50% 50%) !important;'
    ].join('\n'),
    '  overflow: hidden !important;',
    '}',
    '.' + CLASS_AWAY + ' [data-typing-shadow] { opacity: 0 !important; }'
  ].join('\n');

  var state = {
    installed: false,
    playing: false,
    url: null,
    moved: false,
    rafId: 0,
    startedAt: 0,
    warning: '',
    html: null,
    styleEl: null,
    overlay: null,
    view: null,
    stageGroup: null,
    cupGroup: null,
    cupImage: null,
    pawWraps: {left: null, right: null},
    typingGroup: null,
    laptop: null,
    stage: null,
    captured: {left: null, right: null},
    layout: null,
    lastCamera: '',
    lastPhase: '',
    lastCupKey: ''
  };

  /* ------------------------------------------------------------------ */
  /* Small helpers                                                       */
  /* ------------------------------------------------------------------ */

  function clamp(value, low, high) {
    return Math.min(high, Math.max(low, value));
  }

  function clamp01(value) {
    return clamp(value, 0, 1);
  }

  function mix(a, b, t) {
    return a + (b - a) * t;
  }

  function smooth(value) {
    var t = clamp01(value);
    return t * t * (3 - 2 * t);
  }

  function easeInOut(value) {
    var t = clamp01(value);
    return t < 0.5 ? 4 * t * t * t : 1 - Math.pow(-2 * t + 2, 3) / 2;
  }

  function rad(degrees) {
    return degrees * Math.PI / 180;
  }

  function rotatePoint(x, y, degrees) {
    var r = rad(degrees);
    var c = Math.cos(r);
    var s = Math.sin(r);
    return {x: x * c - y * s, y: x * s + y * c};
  }

  function bezier(p0, p1, p2, p3, t) {
    var u = 1 - t;
    var uu = u * u;
    var tt = t * t;
    return {
      x: uu * u * p0.x + 3 * uu * t * p1.x + 3 * u * tt * p2.x + tt * t * p3.x,
      y: uu * u * p0.y + 3 * uu * t * p1.y + 3 * u * tt * p2.y + tt * t * p3.y
    };
  }

  function applyRotated(point, pivot, degrees) {
    var r = rotatePoint(point.x - pivot.x, point.y - pivot.y, degrees);
    return {x: pivot.x + r.x, y: pivot.y + r.y};
  }

  /* ------------------------------------------------------------------ */
  /* Pure scene model (same clock for every prop)                        */
  /* ------------------------------------------------------------------ */

  function cupScaleFor(width, diameter) {
    if (!(diameter > 0)) return 0.82;
    var sideRoom = Math.max(0, (width - diameter) / 2) / diameter;
    var room = clamp(sideRoom, 0.09, 0.30);
    return 0.82 + 0.18 * ((room - 0.09) / 0.21);
  }

  function cupCenterFromMouth(tip, angle, size) {
    // The straw tip is 24/256 from the top; its offset from the cup centre is (0, -h) at 0 deg.
    var h = (0.5 - STRAW.y) * size;
    var r = rad(angle);
    return {x: tip.x - h * Math.sin(r), y: tip.y + h * Math.cos(r)};
  }

  function cupPoint(cup, size, fx, fy) {
    var local = rotatePoint((fx - 0.5) * size, (fy - 0.5) * size, cup.rot);
    return {x: cup.x + local.x, y: cup.y + local.y};
  }

  function cupGrip(cup, size, side) {
    var g = side === 'left' ? GRIP_LEFT : GRIP_RIGHT;
    return cupPoint(cup, size, g.x, g.y);
  }

  function laptopPoint(point, laptop) {
    var p = applyRotated(point, LAPTOP_PIVOT, laptop.rot);
    return {x: p.x + laptop.dx, y: p.y + laptop.dy};
  }

  /**
   * Static and moving cup geometry from the current viewport and fitted camera.
   * camera: {s, tx, ty} in the stage's device pixels; dpr is capped at 2 like fitCamera.
   */
  function computeLayout(width, height, dpr, camera) {
    var workLeft = (width - height) / 2;
    var cupScale = cupScaleFor(width, height);
    var cupCss = CUP_SIZE_RATIO * height * cupScale;
    var cupSize = cupCss * dpr / camera.s;
    var pad = Math.max(1, Math.min(3, height * 0.01));

    function toWorld(css) {
      return {
        x: ((css.x - workLeft) * dpr - camera.tx) / camera.s,
        y: (css.y * dpr - camera.ty) / camera.s
      };
    }
    function toCss(world) {
      return {
        x: workLeft + (camera.tx + camera.s * world.x) / dpr,
        y: (camera.ty + camera.s * world.y) / dpr
      };
    }
    var minX = pad + (0.5 - CUP_VISIBLE.left) * cupCss;
    var maxX = width - pad - (CUP_VISIBLE.right - 0.5) * cupCss;
    var minY = pad + (0.5 - CUP_VISIBLE.top) * cupCss;
    var maxY = height - pad - (CUP_VISIBLE.bottom - 0.5) * cupCss;
    function fitCss(center) {
      return {
        x: minX <= maxX ? clamp(center.x, minX, maxX) : (minX + maxX) / 2,
        y: minY <= maxY ? clamp(center.y, minY, maxY) : (minY + maxY) / 2
      };
    }
    function fitWorld(world) {
      return toWorld(fitCss(toCss(world)));
    }

    // cup centre relative to the circle centre (+0.38D, +0.34D), kept wholly inside the slot.
    var restTargetCss = {
      x: width / 2 + 0.38 * height,
      y: height / 2 + 0.34 * height
    };
    var restCss = fitCss(restTargetCss);
    var restWorld = toWorld(restCss);
    var near = fitWorld({
      x: MOUTH.x + 0.32 * cupSize,
      y: MOUTH.y + 0.54 * cupSize
    });
    return {
      width: width,
      height: height,
      dpr: dpr,
      workLeft: workLeft,
      pad: pad,
      cupScale: cupScale,
      cupCss: cupCss,
      cupSize: cupSize,
      rest: {x: restWorld.x, y: restWorld.y, rot: 0},
      restCss: restCss,
      near: near,
      nearCss: toCss(near),
      toWorld: toWorld,
      toCss: toCss
    };
  }

  function laptopAt(ms) {
    if (ms <= T.settleEnd) return {dx: 0, dy: 0, rot: 0};
    if (ms < T.pushEnd) {
      var pushRaw = clamp01((ms - T.settleEnd) / (T.pushEnd - 40 - T.settleEnd));
      var push = easeInOut(pushRaw);
      return {
        dx: -LAPTOP_PUSH * push,
        dy: -LAPTOP_LIFT * Math.sin(Math.PI * push),
        rot: -1.6 * Math.sin(Math.PI * push)
      };
    }
    if (ms <= T.pullStart) return {dx: -LAPTOP_PUSH, dy: 0, rot: 0};
    if (ms < T.pullEnd) {
      var pullRaw = clamp01((ms - T.pullStart) / (T.pullEnd - 40 - T.pullStart));
      var pull = easeInOut(pullRaw);
      return {
        dx: -LAPTOP_PUSH * (1 - pull),
        dy: -LAPTOP_LIFT * Math.sin(Math.PI * pull),
        rot: -1.6 * Math.sin(Math.PI * pull)
      };
    }
    return {dx: 0, dy: 0, rot: 0};
  }

  function cupAt(ms, layout) {
    var rest = layout.rest;
    var near = layout.near;
    var size = layout.cupSize;
    if (ms <= T.slideStart) return {x: rest.x, y: rest.y, rot: 0};
    if (ms < T.slideEnd) {
      var slide = easeInOut((ms - T.slideStart) / (T.slideEnd - T.slideStart));
      return {
        x: mix(rest.x, near.x, slide),
        y: mix(rest.y, near.y, slide) - 4 * Math.sin(Math.PI * slide),
        rot: -2.2 * Math.sin(Math.PI * slide)
      };
    }
    if (ms <= T.reachEnd) return {x: near.x, y: near.y, rot: 0};
    if (ms < T.raiseEnd) {
      var target = cupCenterFromMouth(MOUTH, MOUTH_ROTATION, size);
      var raise = easeInOut((ms - T.reachEnd) / (T.raiseEnd - T.reachEnd));
      var center = bezier(
        {x: near.x, y: near.y},
        {x: near.x - 0.10 * size, y: near.y - 0.20 * size},
        {x: target.x + 0.16 * size, y: target.y + 0.20 * size},
        target,
        raise
      );
      return {x: center.x, y: center.y, rot: mix(0, MOUTH_ROTATION, raise)};
    }
    if (ms <= T.holdEnd) {
      var hold = clamp01((ms - T.raiseEnd) / (T.holdEnd - T.raiseEnd));
      var angle = MOUTH_ROTATION - HOLD_ROCK * Math.sin(Math.PI * hold);
      var anchor = cupCenterFromMouth(MOUTH, angle, size);
      return {x: anchor.x, y: anchor.y, rot: angle};
    }
    if (ms < T.lowerEnd) {
      var mouthCenter = cupCenterFromMouth(MOUTH, MOUTH_ROTATION, size);
      var lower = easeInOut((ms - T.holdEnd) / (T.lowerEnd - T.holdEnd));
      var dropped = bezier(
        mouthCenter,
        {x: mouthCenter.x + 0.10 * size, y: mouthCenter.y + 0.14 * size},
        {x: near.x - 0.12 * size, y: near.y - 0.14 * size},
        near,
        lower
      );
      return {x: dropped.x, y: dropped.y, rot: mix(MOUTH_ROTATION, 0, lower)};
    }
    if (ms <= T.replaceStart) return {x: near.x, y: near.y, rot: 0};
    if (ms < T.replaceEnd) {
      var replace = easeInOut((ms - T.replaceStart) / (T.replaceEnd - T.replaceStart));
      return {
        x: mix(near.x, rest.x, replace),
        y: mix(near.y, rest.y, replace) - 4 * Math.sin(Math.PI * replace),
        rot: -2.4 * Math.sin(Math.PI * replace)
      };
    }
    return {x: rest.x, y: rest.y, rot: 0};
  }

  function phaseAt(ms) {
    if (ms < T.settleEnd) return 'settle';
    if (ms < T.pushEnd) return 'push';
    if (ms < T.slideStart) return 'reach';
    if (ms < T.reachEnd) return 'slide';
    if (ms < T.raiseEnd) return 'raise';
    if (ms < T.holdEnd) return 'drink';
    if (ms < T.lowerEnd) return 'lower';
    if (ms < T.returnStart) return 'replace';
    if (ms < T.returnEnd) return 'return';
    if (ms < T.pullEnd) return 'pull';
    if (ms < T.total) return 'settle-back';
    return 'rest';
  }

  /** The contact point is used as the hand's target; the root stays on the avatar side. */
  function poseMatrix(side, pose) {
    var paw = PAWS[side];
    var r = rad(pose.rot);
    var c = Math.cos(r);
    var s = Math.sin(r);
    return [
      c,
      s,
      -s,
      c,
      pose.x - (c * paw.contactX - s * paw.contactY),
      pose.y - (s * paw.contactX + c * paw.contactY)
    ];
  }

  function pawTargets(ms, layout) {
    var cup = cupAt(ms, layout);
    var size = layout.cupSize;
    var laptop = laptopAt(ms);
    var leftStart = laptopPoint({x: PAWS.left.contactX, y: PAWS.left.contactY}, laptop);
    var rightStart = laptopPoint({x: PAWS.right.contactX, y: PAWS.right.contactY}, laptop);

    // Right paw: keyboard -> nearest (left) grip of the resting cup -> around the bottom while
    // the cup is drawn in -> right grip for drinking -> back via the near grip to replace it.
    var right;
    if (ms <= T.pushEnd) {
      right = {x: rightStart.x, y: rightStart.y, rot: laptop.rot};
    } else if (ms < T.slideStart) {
      var restCup = cupAt(0, layout);
      var reachFrom = laptopPoint({x: PAWS.right.contactX, y: PAWS.right.contactY}, laptopAt(T.pushEnd));
      var reachTo = cupGrip(restCup, size, 'left');
      var reach = easeInOut((ms - T.pushEnd) / (T.slideStart - T.pushEnd));
      var reachCenter = bezier(
        reachFrom,
        {x: reachFrom.x + 140, y: reachFrom.y - 95},
        {x: reachTo.x - 105, y: reachTo.y - 85},
        reachTo,
        reach
      );
      right = {x: reachCenter.x, y: reachCenter.y, rot: mix(0, REACH_RIGHT_ROTATION, reach)};
    } else if (ms < T.slideEnd) {
      var arc = easeInOut(clamp01((ms - (T.slideStart + 40)) / 300));
      var arcPoint = cupPoint(
        cup,
        size,
        mix(GRIP_LEFT.x, GRIP_RIGHT.x, arc),
        GRIP_LEFT.y + 0.12 * Math.sin(Math.PI * arc)
      );
      right = {x: arcPoint.x, y: arcPoint.y, rot: mix(REACH_RIGHT_ROTATION, HOLD_RIGHT_ROTATION, arc)};
    } else if (ms < T.lowerEnd) {
      // Raise, drink, lower: the right paw keeps its cup grip and follows the same clock.
      var rightHold = cupGrip(cup, size, 'right');
      right = {x: rightHold.x, y: rightHold.y, rot: HOLD_RIGHT_ROTATION};
    } else if (ms < T.replaceStart) {
      var swap = easeInOut(clamp01((ms - 3420) / (T.replaceStart - 3420)));
      var swapPoint = cupPoint(
        cup,
        size,
        mix(GRIP_RIGHT.x, GRIP_LEFT.x, swap),
        GRIP_LEFT.y + 0.12 * Math.sin(Math.PI * swap)
      );
      right = {x: swapPoint.x, y: swapPoint.y, rot: mix(HOLD_RIGHT_ROTATION, REACH_RIGHT_ROTATION, swap)};
    } else if (ms < T.returnStart) {
      var rightPush = cupGrip(cup, size, 'left');
      right = {x: rightPush.x, y: rightPush.y, rot: REACH_RIGHT_ROTATION};
    } else if (ms < T.returnEnd) {
      var restCupForReturn = cupAt(0, layout);
      var returnFrom = cupGrip(restCupForReturn, size, 'left');
      var returnTo = laptopPoint({x: PAWS.right.contactX, y: PAWS.right.contactY}, laptopAt(T.returnEnd));
      var returnT = easeInOut((ms - T.returnStart) / (T.returnEnd - T.returnStart));
      var returnCenter = bezier(
        returnFrom,
        {x: returnFrom.x - 110, y: returnFrom.y - 75},
        {x: returnTo.x + 130, y: returnTo.y - 85},
        returnTo,
        returnT
      );
      right = {x: returnCenter.x, y: returnCenter.y, rot: mix(REACH_RIGHT_ROTATION, 0, returnT)};
    } else {
      var rightLaptop = laptopPoint({x: PAWS.right.contactX, y: PAWS.right.contactY}, laptop);
      right = {x: rightLaptop.x, y: rightLaptop.y, rot: laptop.rot};
    }

    // Left paw: stays on the pushed laptop until the cup is drawn in, joins the left grip,
    // follows it through the drink and the set-down, then waits beside the body for the return.
    var left;
    if (ms < T.slideStart) {
      left = {x: leftStart.x, y: leftStart.y, rot: laptop.rot};
    } else if (ms < T.slideEnd) {
      var nearCup = cupAt(T.slideEnd, layout);
      var joinTo = cupGrip(nearCup, size, 'left');
      var joinFrom = laptopPoint({x: PAWS.left.contactX, y: PAWS.left.contactY}, laptopAt(T.slideStart));
      var join = easeInOut(clamp01((ms - (T.slideStart + 60)) / (T.slideEnd - (T.slideStart + 60))));
      var joinCenter = bezier(
        joinFrom,
        {x: joinFrom.x + 75, y: joinFrom.y - 80},
        {x: joinTo.x - 95, y: joinTo.y - 70},
        joinTo,
        join
      );
      left = {x: joinCenter.x, y: joinCenter.y, rot: mix(0, HOLD_LEFT_ROTATION, join)};
    } else if (ms < T.lowerEnd) {
      // Raise, drink, lower, then open the left paw towards its resting hover.
      var leftHold = cupGrip(cup, size, 'left');
      left = {x: leftHold.x, y: leftHold.y, rot: HOLD_LEFT_ROTATION};
    } else if (ms < T.lowerEnd + 100) {
      var nearGrip = cupGrip(cupAt(T.lowerEnd, layout), size, 'left');
      var release = easeInOut((ms - T.lowerEnd) / 100);
      left = {
        x: mix(nearGrip.x, NEAR_LEFT_RELEASE.x, release),
        y: mix(nearGrip.y, NEAR_LEFT_RELEASE.y, release),
        rot: mix(HOLD_LEFT_ROTATION, NEAR_LEFT_RELEASE.rot, release)
      };
    } else if (ms < T.returnStart) {
      left = {x: NEAR_LEFT_RELEASE.x, y: NEAR_LEFT_RELEASE.y, rot: NEAR_LEFT_RELEASE.rot};
    } else if (ms < T.returnEnd) {
      var leftReturnTo = laptopPoint({x: PAWS.left.contactX, y: PAWS.left.contactY}, laptopAt(T.returnEnd));
      var leftReturnT = easeInOut((ms - T.returnStart) / (T.returnEnd - T.returnStart));
      var leftReturn = bezier(
        NEAR_LEFT_RELEASE,
        {x: NEAR_LEFT_RELEASE.x + 30, y: NEAR_LEFT_RELEASE.y - 75},
        {x: leftReturnTo.x + 95, y: leftReturnTo.y - 70},
        leftReturnTo,
        leftReturnT
      );
      left = {x: leftReturn.x, y: leftReturn.y, rot: mix(NEAR_LEFT_RELEASE.rot, 0, leftReturnT)};
    } else {
      var leftLaptop = laptopPoint({x: PAWS.left.contactX, y: PAWS.left.contactY}, laptop);
      left = {x: leftLaptop.x, y: leftLaptop.y, rot: laptop.rot};
    }

    return {cup: cup, laptop: laptop, paws: {left: left, right: right}, phase: phaseAt(ms)};
  }

  function frameAt(ms, layout) {
    var time = clamp(ms, 0, T.total);
    var frame = pawTargets(time, layout);
    frame.matrices = {
      left: poseMatrix('left', frame.paws.left),
      right: poseMatrix('right', frame.paws.right)
    };
    return frame;
  }

  /* ------------------------------------------------------------------ */
  /* SVG / string helpers                                                */
  /* ------------------------------------------------------------------ */

  function multiplyMatrix(m, n) {
    return [
      m[0] * n[0] + m[2] * n[1],
      m[1] * n[0] + m[3] * n[1],
      m[0] * n[2] + m[2] * n[3],
      m[1] * n[2] + m[3] * n[3],
      m[0] * n[4] + m[2] * n[5] + m[4],
      m[1] * n[4] + m[3] * n[5] + m[5]
    ];
  }

  /** Parses the small SVG transform subsets the page and this scene use. */
  function parseSvgTransform(text) {
    var result = [1, 0, 0, 1, 0, 0];
    if (!text) return result;
    var re = /([a-zA-Z]+)\s*\(([^)]*)\)/g;
    var match;
    while ((match = re.exec(text))) {
      var name = match[1].toLowerCase();
      var values = match[2].trim().split(/[\s,]+/).map(Number);
      if (!values.length || values.some(function (value) { return !isFinite(value); })) continue;
      var op = null;
      if (name === 'matrix' && values.length >= 6) {
        op = values.slice(0, 6);
      } else if (name === 'translate' && values.length >= 1) {
        op = [1, 0, 0, 1, values[0], values.length > 1 ? values[1] : 0];
      } else if (name === 'scale' && values.length >= 1) {
        var sx = values[0];
        var sy = values.length > 1 ? values[1] : sx;
        op = [sx, 0, 0, sy, 0, 0];
      } else if (name === 'rotate' && values.length >= 1) {
        var r = rad(values[0]);
        var c = Math.cos(r);
        var s = Math.sin(r);
        if (values.length >= 3) {
          var cx = values[1];
          var cy = values[2];
          op = [c, s, -s, c, cx - c * cx + s * cy, cy - s * cx - c * cy];
        } else {
          op = [c, s, -s, c, 0, 0];
        }
      }
      if (op) result = multiplyMatrix(result, op);
    }
    return result;
  }

  function matrixText(matrix) {
    return 'matrix(' + matrix.map(function (value) {
      return Number(value.toFixed(5));
    }).join(' ') + ')';
  }

  function mixMatrix(from, to, t) {
    var out = [];
    for (var i = 0; i < 6; i++) out.push(mix(from[i], to[i], t));
    return out;
  }

  function cupTransform(cup, size) {
    return 'translate(' + cup.x.toFixed(4) + ' ' + cup.y.toFixed(4) + ') rotate(' +
      cup.rot.toFixed(4) + ') translate(' + (-size / 2).toFixed(4) + ' ' + (-size / 2).toFixed(4) + ')';
  }

  function laptopTransform(laptop) {
    return 'translate(' + laptop.dx.toFixed(4) + ' ' + laptop.dy.toFixed(4) + ') rotate(' +
      laptop.rot.toFixed(4) + ' ' + LAPTOP_PIVOT.x + ' ' + LAPTOP_PIVOT.y + ')';
  }

  function svg(tag) {
    return document.createElementNS(SVG_NS, tag);
  }

  function setAttribute(element, name, value) {
    if (element.getAttribute(name) !== value) element.setAttribute(name, value);
  }

  function removeElement(node) {
    if (node && node.parentNode) node.parentNode.removeChild(node);
  }

  function isCupUrl(url) {
    return typeof url === 'string' && url.indexOf('data:image/png;base64,') === 0 && url.length > 22;
  }

  /* ------------------------------------------------------------------ */
  /* DOM reading                                                         */
  /* ------------------------------------------------------------------ */

  function readCamera() {
    if (!state.stage) return null;
    var cameraEl = state.stage.querySelector('[data-mera-camera]');
    if (!cameraEl) return null;
    var text = cameraEl.getAttribute('transform');
    if (!text) return null;
    var m = parseSvgTransform(text);
    if (!(m[0] > 0) || Math.abs(m[1]) > 1e-6 || Math.abs(m[2]) > 1e-6) return null;
    return {s: m[0], tx: m[4], ty: m[5]};
  }

  function readBreath() {
    if (!state.stage) return 1;
    var match = /scale\(\s*([-\d.eE]+)/.exec(state.stage.style.transform || '');
    if (!match) return 1;
    var value = Number(match[1]);
    return isFinite(value) && value > 0 ? value : 1;
  }

  function currentMetrics() {
    return {
      width: window.innerWidth,
      height: window.innerHeight,
      dpr: Math.min(window.devicePixelRatio || 1, 2)
    };
  }

  function syncView(camera) {
    var metrics = currentMetrics();
    if (!(metrics.width > 0) || !(metrics.height > 0) || !camera) return null;
    var layout = computeLayout(metrics.width, metrics.height, metrics.dpr, camera);
    state.layout = layout;
    state.lastCamera = camera.tx.toFixed(5) + ',' + camera.ty.toFixed(5) + ',' + camera.s.toFixed(8);
    setAttribute(state.overlay, 'viewBox', '0 0 ' + (metrics.width * metrics.dpr) + ' ' + (metrics.height * metrics.dpr));
    setAttribute(state.cupImage, 'width', String(layout.cupSize));
    setAttribute(state.cupImage, 'height', String(layout.cupSize));
    setAttribute(state.view, 'transform', 'translate(' + (camera.tx + layout.workLeft * metrics.dpr).toFixed(5) + ' ' +
      camera.ty.toFixed(5) + ') scale(' + camera.s.toFixed(8) + ')');
    updateBreath();
    return layout;
  }

  function updateGeometry(renderNow) {
    if (!state.installed || !state.overlay) return false;
    var camera = readCamera();
    if (!camera) return false;
    syncView(camera);
    if (renderNow && state.playing) {
      applyFrame(Math.max(0, performance.now() - state.startedAt));
    } else if (!state.playing) {
      renderStaticCup();
    }
    return true;
  }

  function updateBreath() {
    if (!state.stageGroup) return;
    var breath = readBreath();
    setAttribute(state.stageGroup, 'transform', 'translate(' + BREATH_PIVOT.x + ' ' + BREATH_PIVOT.y + ') scale(' +
      breath.toFixed(6) + ') translate(' + (-BREATH_PIVOT.x) + ' ' + (-BREATH_PIVOT.y) + ')');
  }

  /* ------------------------------------------------------------------ */
  /* Frame application                                                   */
  /* ------------------------------------------------------------------ */

  function liveTypingMatrix(side) {
    var record = state.captured[side];
    if (!record) return [1, 0, 0, 1, 0, 0];
    return parseSvgTransform(record.motion.getAttribute('transform'));
  }

  function applyFrame(ms) {
    if (!state.playing || !state.layout) return;
    var camera = readCamera();
    var cameraChanged = false;
    if (camera) {
      var cameraText = camera.tx.toFixed(5) + ',' + camera.ty.toFixed(5) + ',' + camera.s.toFixed(8);
      if (cameraText !== state.lastCamera) {
        syncView(camera);
        cameraChanged = true;
      }
    }
    if (!cameraChanged) updateBreath();
    var frame = frameAt(ms, state.layout);
    setAttribute(state.cupGroup, 'transform', cupTransform(frame.cup, state.layout.cupSize));
    setAttribute(state.laptop, 'transform', laptopTransform(frame.laptop));

    for (var i = 0; i < 2; i++) {
      var side = i === 0 ? 'left' : 'right';
      var record = state.captured[side];
      if (!record) continue;
      var matrix = frame.matrices[side].slice();
      if (ms <= T.settleEnd) {
        matrix = mixMatrix(record.typingMatrix, matrix, smooth(ms / T.settleEnd));
      } else if (ms >= T.typingBlendStart) {
        var typing = liveTypingMatrix(side);
        matrix = mixMatrix(matrix, typing, smooth((ms - T.typingBlendStart) / (T.typingBlendEnd - T.typingBlendStart)));
      }
      setAttribute(state.pawWraps[side], 'transform', matrixText(matrix));
    }

    var phase = frame.phase;
    if (phase !== state.lastPhase) {
      state.lastPhase = phase;
      state.overlay.setAttribute('data-mera-sip-phase', phase);
    }
    state.overlay.setAttribute('data-mera-sip-playing', 'true');
    var cupKey = frame.cup.x.toFixed(2) + ',' + frame.cup.y.toFixed(2) + ',' + frame.cup.rot.toFixed(2);
    if (cupKey !== state.lastCupKey) {
      state.lastCupKey = cupKey;
      state.overlay.setAttribute('data-mera-sip-cup', cupKey);
    }
  }

  function renderStaticCup() {
    if (!state.layout || !state.cupGroup) return;
    var cup = state.layout.rest;
    setAttribute(state.cupGroup, 'transform', cupTransform(cup, state.layout.cupSize));
    setAttribute(state.overlay, 'data-mera-sip-playing', 'false');
    setAttribute(state.overlay, 'data-mera-sip-phase', 'rest');
    state.lastPhase = 'rest';
    state.lastCupKey = '';
    if (state.laptop) {
      state.laptop.removeAttribute('transform');
    }
  }

  function restoreActors() {
    if (!state.moved) return;
    for (var i = 0; i < 2; i++) {
      var side = i === 0 ? 'left' : 'right';
      var record = state.captured[side];
      if (!record) continue;
      if (record.motion.style && record.motion.style.removeProperty) {
        record.motion.style.removeProperty('transform');
      }
      if (record.next && record.next.parentNode === record.parent) {
        record.parent.insertBefore(record.motion, record.next);
      } else {
        record.parent.appendChild(record.motion);
      }
    }
    if (state.typingGroup) state.typingGroup.classList.remove(CLASS_AWAY);
    if (state.laptop) state.laptop.removeAttribute('transform');
    state.moved = false;
  }

  function finishSip() {
    if (!state.playing) return;
    if (state.rafId) {
      try { window.cancelAnimationFrame(state.rafId); } catch (error) { /* ignore */ }
      state.rafId = 0;
    }
    state.playing = false;
    restoreActors();
    if (state.overlay) {
      state.overlay.setAttribute('data-mera-sip-playing', 'false');
      state.overlay.setAttribute('data-mera-sip-phase', 'rest');
    }
    state.lastPhase = 'rest';
    state.lastCupKey = '';
    renderStaticCup();
  }

  function step(now) {
    state.rafId = 0;
    if (!state.playing) return;
    var time = typeof now === 'number' ? now : performance.now();
    var elapsed = time - state.startedAt;
    if (!isFinite(elapsed) || elapsed < 0) elapsed = 0;
    try {
      if (elapsed >= T.total) {
        applyFrame(T.total);
        finishSip();
        return;
      }
      applyFrame(elapsed);
      state.rafId = window.requestAnimationFrame(step);
    } catch (error) {
      finishSip();
      state.warning = String(error && error.message || error);
    }
  }

  function startSip() {
    if (state.playing) return false;
    if (!state.installed || !state.url || !state.layout || !state.overlay) return false;
    if (typeof window.requestAnimationFrame !== 'function') return false;

    var records = {};
    for (var i = 0; i < 2; i++) {
      var side = i === 0 ? 'left' : 'right';
      var pawWrap = state.typingGroup.querySelector('[data-typing-paw="' + side + '"]');
      var motion = pawWrap && pawWrap.querySelector('[data-typing-motion]');
      if (!motion || !state.pawWraps[side]) {
        restoreActors();
        return false;
      }
      records[side] = {
        motion: motion,
        parent: motion.parentNode,
        next: motion.nextSibling,
        wrap: pawWrap,
        typingMatrix: parseSvgTransform(motion.getAttribute('transform'))
      };
    }
    // Move only the original motion groups; the keyboard contact shadows stay behind and fade.
    for (var j = 0; j < 2; j++) {
      var key = j === 0 ? 'left' : 'right';
      var rec = records[key];
      state.pawWraps[key].appendChild(rec.motion);
      if (rec.motion.style && rec.motion.style.setProperty) {
        rec.motion.style.setProperty('transform', 'none', 'important');
      }
      state.captured[key] = rec;
    }
    state.typingGroup.classList.add(CLASS_AWAY);
    state.moved = true;
    state.warning = '';
    state.startedAt = performance.now();
    state.playing = true;
    state.lastPhase = '';
    state.lastCupKey = '';
    if (state.overlay) {
      state.overlay.setAttribute('data-mera-sip-playing', 'true');
      state.overlay.setAttribute('data-mera-sip-phase', 'settle');
    }
    applyFrame(0);
    state.rafId = window.requestAnimationFrame(step);
    return true;
  }

  /* ------------------------------------------------------------------ */
  /* Install / teardown                                                  */
  /* ------------------------------------------------------------------ */

  function requiredElements() {
    var html = document.documentElement;
    if (!html || !html.classList || !html.classList.contains('embed-avatar')) return null;
    var stage = document.getElementById('stage');
    var wrap = stage && stage.parentNode;
    if (!stage || !wrap) return null;
    var camera = stage.querySelector('[data-mera-camera]');
    var typingGroup = stage.querySelector('[data-avatar-prop="typing-paws"]');
    var laptop = stage.querySelector('[data-avatar-prop="laptop"]');
    if (!camera || !camera.getAttribute('transform') || !typingGroup || !laptop) return null;
    for (var i = 0; i < 2; i++) {
      var side = i === 0 ? 'left' : 'right';
      var paw = typingGroup.querySelector('[data-typing-paw="' + side + '"]');
      if (!paw || !paw.querySelector('[data-typing-motion]')) return null;
    }
    return {html: html, stage: stage, wrap: wrap, typingGroup: typingGroup, laptop: laptop, camera: camera};
  }

  function install() {
    var elements = requiredElements();
    if (!elements) return false;
    state.html = elements.html;
    state.stage = elements.stage;
    state.typingGroup = elements.typingGroup;
    state.laptop = elements.laptop;

    var styleEl = document.createElement('style');
    styleEl.setAttribute('id', STYLE_ID);
    styleEl.textContent = CSS;
    (document.head || document.documentElement).appendChild(styleEl);
    state.styleEl = styleEl;

    var overlay = svg('svg');
    overlay.setAttribute('id', LAYER_ID);
    overlay.setAttribute('xmlns', SVG_NS);
    overlay.setAttribute('aria-hidden', 'true');
    overlay.setAttribute('preserveAspectRatio', 'none');
    overlay.setAttribute('data-mera-sip-playing', 'false');
    overlay.setAttribute('data-mera-sip-phase', 'rest');
    overlay.setAttribute('style', 'position:fixed;left:0;top:0;width:100%;height:100%;' +
      'overflow:visible;pointer-events:none;z-index:5;display:block;');
    state.overlay = overlay;

    var view = svg('g');
    view.setAttribute('id', VIEW_ID);
    state.view = view;
    var cupGroup = svg('g');
    cupGroup.setAttribute('id', CUP_ID);
    state.cupGroup = cupGroup;
    var cupImage = svg('image');
    cupImage.setAttribute('id', CUP_IMAGE_ID);
    cupImage.setAttribute('preserveAspectRatio', 'xMidYMid meet');
    cupImage.setAttribute('x', '0');
    cupImage.setAttribute('y', '0');
    cupImage.setAttribute('width', '1');
    cupImage.setAttribute('height', '1');
    state.cupImage = cupImage;
    cupGroup.appendChild(cupImage);
    view.appendChild(cupGroup);

    var stageGroup = svg('g');
    stageGroup.setAttribute('id', STAGE_ID);
    state.stageGroup = stageGroup;
    for (var i = 0; i < 2; i++) {
      var side = i === 0 ? 'left' : 'right';
      var pawWrap = svg('g');
      pawWrap.setAttribute('id', PAW_ID_PREFIX + side);
      pawWrap.setAttribute('data-mera-sip-paw', side);
      state.pawWraps[side] = pawWrap;
      stageGroup.appendChild(pawWrap);
    }
    view.appendChild(stageGroup);
    overlay.appendChild(view);
    document.body.appendChild(overlay);

    // 100vh makes the square current before the page's resize handler measures the workspace,
    // whatever order the host changes the WebView size in.
    state.html.classList.add(CLASS_READY);
    state.installed = true;
    // Let the page's own resize handler refit its camera to the centered square and repaint.
    window.dispatchEvent(new Event('resize'));
    if (!updateGeometry(false)) throw new Error('camera unavailable');
    window.addEventListener('resize', onResize);
    return true;
  }

  function teardown() {
    if (!state.installed) return;
    window.removeEventListener('resize', onResize);
    if (state.playing) {
      state.playing = false;
      if (state.rafId) {
        try { window.cancelAnimationFrame(state.rafId); } catch (error) { /* ignore */ }
        state.rafId = 0;
      }
      restoreActors();
    }
    if (state.laptop) state.laptop.removeAttribute('transform');
    removeElement(state.overlay);
    removeElement(state.styleEl);
    if (state.html) {
      state.html.classList.remove(CLASS_READY);
    }
    state.installed = false;
    state.playing = false;
    state.moved = false;
    state.url = null;
    state.layout = null;
    state.overlay = null;
    state.styleEl = null;
    state.view = null;
    state.stageGroup = null;
    state.cupGroup = null;
    state.cupImage = null;
    state.pawWraps = {left: null, right: null};
    state.stage = null;
    state.typingGroup = null;
    state.laptop = null;
    state.captured = {left: null, right: null};
    state.lastPhase = 'rest';
    state.lastCupKey = '';
    state.lastCamera = '';
    window.dispatchEvent(new Event('resize'));
  }

  // The page's own resize handler runs first (registered at boot), so fitCamera has already
  // measured the square by the time this updates the overlay. 100vh keeps the CSS square current.
  function onResize() {
    if (!state.installed) return;
    try {
      updateGeometry(true);
    } catch (error) {
      state.warning = String(error && error.message || error);
    }
  }

  function setCup(url) {
    if (url === null) {
      if (state.installed) teardown();
      return true;
    }
    if (!isCupUrl(url)) return false;
    if (!state.installed) {
      try {
        if (!install()) return false;
      } catch (error) {
        state.warning = String(error && error.message || error);
        var partiallyInstalled = state.installed;
        if (partiallyInstalled) teardown();
        else {
          removeElement(state.overlay);
          removeElement(state.styleEl);
          if (state.html) {
            state.html.classList.remove(CLASS_READY);
                }
          state.overlay = null;
          state.styleEl = null;
          state.installed = false;
        }
        return false;
      }
    }
    if (state.url !== url) {
      if (state.playing) finishSip();
      state.url = url;
      setAttribute(state.cupImage, 'href', url);
      renderStaticCup();
    }
    return true;
  }

  function sip(active) {
    if (active === false) {
      if (state.playing) finishSip();
      return state.installed;
    }
    if (active !== true) return false;
    if (!state.installed || !state.url) return false;
    if (state.playing) return false;
    return startSip();
  }

  // Read-only state for QA and host diagnostics (no extra frame loop or timer).
  function sipState() {
    return {
      installed: state.installed,
      playing: state.playing,
      phase: state.overlay ? state.overlay.getAttribute('data-mera-sip-phase') : 'unavailable',
      cup: Boolean(state.url),
      moved: state.moved,
      warning: state.warning
    };
  }

  /* ------------------------------------------------------------------ */
  /* Public surface                                                      */
  /* ------------------------------------------------------------------ */

  window.__meraCareSetCup = setCup;
  window.__meraCareSip = sip;
  window.__meraCareSipState = sipState;

  if (window.__meraCareSipTest) {
    window.__meraCareSipModels = {
      DURATION: DURATION,
      T: T,
      PAWS: PAWS,
      MOUTH: MOUTH,
      CUP_SIZE_RATIO: CUP_SIZE_RATIO,
      CUP_VISIBLE: CUP_VISIBLE,
      cupScaleFor: cupScaleFor,
      computeLayout: computeLayout,
      cupAt: cupAt,
      cupCenterFromMouth: cupCenterFromMouth,
      cupGrip: cupGrip,
      cupPoint: cupPoint,
      laptopAt: laptopAt,
      frameAt: frameAt,
      phaseAt: phaseAt,
      poseMatrix: poseMatrix,
      parseSvgTransform: parseSvgTransform,
      matrixText: matrixText
    };
  }
})();
