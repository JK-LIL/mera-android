# Mera Lab source

Mera's character artwork, SVG parts, expressions, and touch-driven motion come from [Mera Lab](https://github.com/JK-LIL/mpet).

This Android repository carries the built offline bundle at `android/src/android/app/src/main/assets/mera/mera.html`. The editable Lab sources, SVG artwork, motion code, and visual tests remain in [JK-LIL/mpet](https://github.com/JK-LIL/mpet); this repository holds the Android shell and the packaged bundle used by the app.

The upstream `scripts/rebrand.py` script is not used by this build. Do not run it directly, because it still targets the nanoMuse application ID and branding and would overwrite Mera's values.

The nanoMuse and OpenMinis code around it remains under its own GPL licences and notices. See [README.md](README.md), [LICENSE](LICENSE), and [NOTICE](NOTICE).
