# Mera Lab source

Mera's character artwork, SVG parts, expressions, and touch-driven motion come from [Mera Lab](https://github.com/JK-LIL/mpet).

This Android repository carries the built offline bundle at `android/src/android/app/src/main/assets/mera/mera.html`. Alongside it, `android/src/android/app/src/main/assets/mera/gpu-atlas-prebuilt.js` carries the four prebuilt lossless WebP expression atlases requested by the pet page with `gpuAtlas=prebuilt`. The editable Lab sources, SVG artwork, motion code, and visual tests remain in [JK-LIL/mpet](https://github.com/JK-LIL/mpet); this repository holds the Android shell and the packaged bundle used by the app.

The pet page loads the atlas script as a classic local script from the same `assets/mera/` folder, without network access. The WebView keeps its existing local-only policy: only that asset tree, inline `data:` modules and local `blob:` URLs are allowed, and `allowFileAccessFromFileURLs` remains false. Regenerate the page and the atlas script together when updating the packaged assets.

The upstream `scripts/rebrand.py` script is not used by this build. Do not run it directly, because it still targets the nanoMuse application ID and branding and would overwrite Mera's values.

The nanoMuse and OpenMinis code around it remains under its own GPL licences and notices. See [README.md](README.md), [LICENSE](LICENSE), and [NOTICE](NOTICE).
