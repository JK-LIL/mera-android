# Mera care sprites

These original SVG masters contain only the care props. The character master, bundled page, and renderer are independent of them.

- [Drink sheet](care-drinks.svg): four 256 × 256 artboards in orange, boba, strawberry milk, matcha order. The glass, highlights, and ice are shared. Fruit, pearls, tea, milk, and straws are separate vector layers.
- [Coin](care-coin.svg): a 128 × 128 embossed paw token.
- [Paw](care-paw.svg): a 128 × 96 left-side grip with the wrist at the left. Mirror it for the right-side grip.

## Drawables

Run from the repository root with Python 3.10 or later and `rsvg-convert` on `PATH`:

```sh
python3 scripts/mera/art/export-care.py
python3 scripts/mera/art/export-care.py --check
```

The [exporter](export-care.py) crops the drink sheet by its viewBox, preserves transparent margins, and writes 8-bit RGBA PNGs into Android's `drawable-nodpi` under `mera_care_*`. Do not crop to the painted bounds: the transparent pixels are part of the alignment. The byte check uses the export toolchain: Ubuntu 24.04 arm64, librsvg 2.58.0 (`2.58.0+dfsg-1ubuntu0.1`), Cairo `1.18.0-3build1`, libpng `1.6.43-5ubuntu0.7`, and zlib `1:1.3.dfsg-3.1ubuntu2.3`. Other builds may encode PNG bytes differently.

## Grip registration

Every cup uses the same source coordinates, with the origin at its artboard's top left:

| Point | X | Y |
| --- | ---: | ---: |
| Opening of the straw | 128 | 24 |
| Centre of the glass rim | 128 | 95 |
| Centre of the base | 128 | 223 |
| Suggested left contact on the glass | 78 | 149 |
| Suggested right contact on the glass | 178 | 149 |

Align `(128,24)` to the character's mouth. If `s` is the scale from drink pixels to screen units, place both paws in front of the glass at `0.76 × s`; align `(98,49)` on the left paw and `(30,49)` on the mirrored right paw to their respective contacts. For example, drawing the drink artboard at half the disc diameter uses a width of `0.19 × disc diameter` for each paw. These coordinates were checked on static header composites, not by measuring animated Android frames.
