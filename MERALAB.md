# Mera Lab source

Mera's character artwork, SVG parts, expressions, and touch-driven motion come from [Mera Lab](https://github.com/JK-LIL/mpet).

## Native full-screen character

The app builds `libmera_engine.so` from `android/src/android/app/src/main/cpp/mera/` using the existing Android NDK toolchain. The Android host passes touch events and monotonic frame timestamps to a per-surface C++ simulation and renderer. Its transparent OpenGL ES 3 output sits above the app's theme gradient. The setup path decodes offline textures one at a time and releases each bitmap after upload. Position buffers can change during a gesture while rest coordinates, indices and textures stay on the GPU.

The `assets/mera/native/` directory relative to `app/src/main/` holds ten painted parts, four expression pages and one two-slot blush texture. The generated `model_generated.hpp` holds world bounds, hit data, image dimensions, draw order and expression coordinates. Update these together by running `python3 tools/export-native-mera.py ../mera-app/android/src/android/app/src/main` from a sibling checkout of Mera Lab. The [export guide](https://github.com/JK-LIL/mpet/blob/main/tools/export-native-mera.md) lists dependencies and checks. The expression shader blends up to four samples from the original atlas tracks. Interpolation happens in premultiplied RGBA, and atlas pages use linear filtering without mipmaps so adjacent expressions stay separate.

The solver advances at 120 Hz with at most six steps per callback. It consumes queued input at physical tick boundaries and interpolates the display pose between ticks. Subtle secondary motions use time-scaled impulses so a faster display does not double their strength. After the body settles, the ears, tail and hair still move. Native mesh positions can therefore differ slightly from a web replay that applies the same impulse once per browser callback.

## Offline fallback and header avatar

`android/src/android/app/src/main/assets/mera/mera.html` and `gpu-atlas-prebuilt.js` remain available without network access. The fallback first draws interactive SVG, then requests WebGL2 with `gpuAtlas=prebuilt`. Its classic local script supplies four lossless WebP pages. The existing WebView policy restricts resources to this asset tree, inline `data:` modules and local `blob:` URLs, with `allowFileAccessFromFileURLs` disabled. The small header avatar keeps its own SVG path. Regenerate both web files together when the reference assets change.

## Verification

Run `python3 scripts/mera/run-native-qa.py core --no-bench` to exercise camera and touch behavior using a host C++20 compiler. The [QA guide](scripts/mera/README.md) covers the EGL captures, three web replays. `normalized` applies the same time scaling to secondary motion as the native engine. `fixed` uses the original web equations at 120 Hz with one substep. `legacy` runs the historical two-substep 60 Hz version. Use the unmodified references when reviewing differences in feel and the normalized run for port consistency. The original web assets in the APK remain unchanged.

After assembling the APK, run `python3 scripts/mera/check-apk.py android/src/android/app/build/outputs/apk/release/app-release.apk` from this repository. It checks the arm64 shared object, the JNI exports, the Kotlin bridge, and all packaged pet textures and fallback files against the sources. For a device check, compare normal and game modes on the same phone. Record startup separately from sustained head, ear, tail and paw gestures. Compare the renderer timing panel with the Android frame timeline. A high refresh request or fast CPU submission alone does not establish the number of different frames presented on the display.

The Android test `io.github.nanomuse.ui.pet.MeraNativeInstrumentedTest` creates two EGL sessions on a pbuffer, decodes real APK textures with Android, reads the transparent margins and the opaque body, and moves a pointer through JNI. CI compiles this test. Running it requires a connected Android target with ES 3 support. It does not measure display speed.

Long-press *Character settings* to compare three readings. Android reports the display refresh rate, `Choreographer` provides callback timestamps on the render thread, and `TextureView` reports when the view updates its texture. The panel samples texture updates over intervals of at least half a second, only while open. CPU times exclude GPU completion and compositor time. Use a device frame timeline to confirm presentation.

The upstream `scripts/rebrand.py` script is not used by this build. Do not run it directly, because it still targets the nanoMuse application ID and branding and would overwrite Mera's values.

The nanoMuse and OpenMinis code around it remains under its own GPL licences and notices. See [README.md](README.md), [LICENSE](LICENSE), and [NOTICE](NOTICE).
