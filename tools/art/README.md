# Ink material pack (IW-06A)

Reusable, subject-agnostic paper and ink textures for the later art pass. These are assets only: no runtime code references them yet, and integration, UV orientation on real meshes and performance are still to be validated on device.

## Files

| Path | Purpose |
| --- | --- |
| `tools/art/ink_materials.py` | Deterministic generator, Python standard library only |
| `tools/art/check_ink_materials.py` | Standard-library checks with an independent PNG decoder |
| `pico/app/src/main/res/drawable-nodpi/ink_material_*.png` | Generated output, committed |

## Regenerate and check

```bash
python3 tools/art/ink_materials.py --out pico/app/src/main/res/drawable-nodpi
python3 tools/art/check_ink_materials.py
```

The default seed is `6061`. The checks decode each committed PNG, test size, channels, tone, alpha bounds and repeat seams, confirm that the seam test flags a deliberately cut tile, and regenerate the pack twice in separate temporary directories. The two runs must be byte-identical. If the committed bytes differ (for example under another zlib build), the decoded pixel hashes must still match. Generation takes about 10 seconds; the full check takes about 15.

## Assets

| Asset | Size | Format | Repeat | Bytes | SHA-256 |
| --- | --- | --- | --- | --- | --- |
| `ink_material_xuan.png` | 512×512 | RGB, opaque | U and V | 246946 | `eeec5a76a98125bd8cb4447218e9bd84c9f91d500955c97d03a6d7388b57195e` |
| `ink_material_sumi.png` | 512×512 | RGB, opaque | U and V | 252153 | `2edb42d2f496dc75648c8dc34d2fac4f5fd8ef80a3faf5f8863a874b2cda6f61` |
| `ink_material_brush_edge.png` | 512×128 | RGBA, straight alpha | U only | 40368 | `c431411f3d8289341ef7b2534b3993d8fc7223e16d053a1a6e353d9bffa7a8a5` |

Combined size is 539467 bytes. All are 8-bit, non-interlaced and contain no metadata chunks. Pixel hashes are printed by the check script.

### `ink_material_xuan.png` (paper)

Warm ivory Xuan ground (mean RGB about 241, 235, 224). Three scales of soft pulp cloudiness, fine grain, about 1,500 translucent light fibers, short darker strands, a few long faint bark fibers and soft pulp specks. It contains no hard blotches; luma stays between 215 and 250. It is isotropic, so it can be used at any rotation.

### `ink_material_sumi.png` (pigment for a ribbon or tube)

Neutral charcoal sumi (mean luma about 37, maximum 92) with soft wet pooling, dry patches and fine pigment grain. Brush-hair striation runs along **U**, so map U along the stroke and V around or across the ribbon. There is no specular highlight and no vertical gradient. Use it as an unlit base colour.

### `ink_material_brush_edge.png` (stroke band mask)

- **U (x, 512 px)** runs along the stroke and repeats seamlessly. Use `REPEAT` wrap on U. One tile is about 5 visible stroke widths long, so set U repeats to roughly `arc_length / (5.2 × stroke_width)`.
- **V (y, 128 px)** runs across the stroke. The centre line is at row 63.5, and the visible band spans about rows 16–112. Clamp V (`CLAMP_TO_EDGE`): rows 0–1 and 126–127 are fully transparent, so clamping cannot create a hard edge.
- **Flanks:** rows with smaller V form the dry flank, broken by flying-white bristle gaps with hair tips. The larger-V side is the wet flank, with a slightly darker rim and a faint bleed. Flip V to swap sides.
- **Alpha** is straight (non-premultiplied), as PNG defines. Android's decoder premultiplies by default, which is correct for normal blending. Alpha profile: 53% of texels ≥ 250, 18% partial (16–239), 22% zero. RGB stays dark ink (luma ≤ 69) everywhere, including fully transparent texels, so filtering and mipmaps cannot bleed a light fringe.
- No end caps are included. Stroke start and end tapers belong to the geometry or a later pass.

## Provenance and licence

Every pixel is computed by `ink_materials.py` from its seed. No photograph, scanned texture, third-party image, font or external code is used, and no network or model call is made. The algorithms (wrap-around box-blur noise, Gaussian splats along random-walk curves, SplitMix64) are standard textbook techniques, written fresh for Inkweaver. The output is therefore original and can be redistributed with the repository.

## Relation to existing work

`InkWashTextures.kt` on `feat/enter-painting` (IW-04) builds scene-specific sky, mountain, distant-ridge, mist and water bitmaps from gradients, sine bands and a sine-hash grain. `res/drawable/ink_paper_surface.xml` is a flat vector fill. Neither provides a tileable paper surface or a brush-mark material. This pack adds those, replaces no existing scene layer and does not change any current resource. An optional mist wash was not produced: the existing mist band is scene atmosphere, and the gap this task names is paper and mark materials.
