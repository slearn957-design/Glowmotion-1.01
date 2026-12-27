"""Surgical Build 41 patches applied on top of pinned Glowmotion Astra 1.4 Build 40."""
from pathlib import Path
import re, struct

ASTRA40_SHA256 = "d50dadd9e473faaacb06b4d6af3721f5fa4483af386e4ce5c55e9c1aeda691b0"
OLD_VER_STR = "1.0.40"
NEW_VER_STR = "1.0.41"
OLD_VER_CODE = 40
NEW_VER_CODE = 41


def exact(data, src, dst, count=1):
    actual = data.count(src)
    if actual != count:
        raise ValueError(f"Expected {count} occurrence(s) of {src!r}, found {actual}")
    return data.replace(src, dst)


def patch_manifest(buf: bytes) -> bytes:
    u = lambda s: s.encode("utf-16le")
    buf = exact(buf, u(OLD_VER_STR), u(NEW_VER_STR), 1)
    buf = exact(buf, struct.pack("<HBBI", 8, 0, 16, OLD_VER_CODE),
                struct.pack("<HBBI", 8, 0, 16, NEW_VER_CODE), 1)
    return buf


def patch_editor(editor_dir: Path) -> None:
    # 1. Bump version metadata (keeps applicationId com.aistudio.glowmation.astra7 so Build 41 updates Build 40 cleanly).
    build_cfg_hits = list(editor_dir.rglob("com/example/BuildConfig.smali"))
    assert len(build_cfg_hits) == 1, build_cfg_hits
    bc = build_cfg_hits[0]
    t = bc.read_text()
    t = exact(t, "VERSION_CODE:I = 0x28", "VERSION_CODE:I = 0x29", 1)
    t = exact(t, '1.0.40', '1.0.41', 1)
    bc.write_text(t)

    app_hits = list(editor_dir.rglob("com/example/GlowmotionApplication$Companion.smali"))
    if app_hits:
        ap = app_hits[0]
        at = ap.read_text()
        if "1.0.40 (40)" in at:
            ap.write_text(at.replace("1.0.40 (40)", "1.0.41 (41)"))

    # 2. Eliminate Android 15 TextureView / HWUI RuntimeShader downscale blur & halo completely.
    ce_hits = list(editor_dir.rglob("com/example/utils/ColorAdjustmentEngine.smali"))
    assert len(ce_hits) == 1, ce_hits
    ce = ce_hits[0]
    src = ce.read_text()

    sig = ".method public final buildGpuRenderEffect(Lcom/example/utils/ColorAdjustParams;FF)Landroid/graphics/RenderEffect;"
    start = src.index(sig)
    end = src.index(".end method", start) + len(".end method")

    # Replace buildGpuRenderEffect with a zero-shader, native-resolution ColorMatrixColorFilter pipeline.
    # Explicit Blur slider (> 0.1) still chains RenderEffect.createBlurEffect; zero halo on all adjustments/filters.
    clean_method = """.method public final buildGpuRenderEffect(Lcom/example/utils/ColorAdjustParams;FF)Landroid/graphics/RenderEffect;
    .locals 7
    .param p1, "params"    # Lcom/example/utils/ColorAdjustParams;
    .param p2, "widthPx"    # F
    .param p3, "heightPx"    # F

    const-string v0, "params"

    invoke-static {p1, v0}, Lkotlin/jvm/internal/Intrinsics;->checkNotNullParameter(Ljava/lang/Object;Ljava/lang/String;)V

    invoke-virtual {p1}, Lcom/example/utils/ColorAdjustParams;->isNeutral()Z

    move-result v0

    const/4 v1, 0x0

    if-eqz v0, :cond_neutral

    return-object v1

    :cond_neutral
    invoke-virtual {p1}, Lcom/example/utils/ColorAdjustParams;->needsAdvancedPixelPass()Z

    move-result v0

    if-nez v0, :cond_preview_cm

    invoke-virtual {p0, p1}, Lcom/example/utils/ColorAdjustmentEngine;->buildFastColorMatrix(Lcom/example/utils/ColorAdjustParams;)Landroid/graphics/ColorMatrix;

    move-result-object v0

    goto :goto_build_fx

    :cond_preview_cm
    invoke-virtual {p0, p1}, Lcom/example/utils/ColorAdjustmentEngine;->buildPreviewColorMatrix(Lcom/example/utils/ColorAdjustParams;)Landroid/graphics/ColorMatrix;

    move-result-object v0

    :goto_build_fx
    new-instance v2, Landroid/graphics/ColorMatrixColorFilter;

    invoke-direct {v2, v0}, Landroid/graphics/ColorMatrixColorFilter;-><init>(Landroid/graphics/ColorMatrix;)V

    check-cast v2, Landroid/graphics/ColorFilter;

    invoke-static {v2}, Landroid/graphics/RenderEffect;->createColorFilterEffect(Landroid/graphics/ColorFilter;)Landroid/graphics/RenderEffect;

    move-result-object v2

    invoke-virtual {p1}, Lcom/example/utils/ColorAdjustParams;->getBlur()F

    move-result v3

    const v4, 0x3dcccccd    # 0.1f

    cmpl-float v3, v3, v4

    if-lez v3, :cond_no_blur

    const/high16 v3, 0x3f800000    # 1.0f

    cmpl-float v4, p2, v3

    if-lez v4, :cond_scale_one

    cmpl-float v4, p3, v3

    if-lez v4, :cond_scale_one

    invoke-static {p2, p3}, Ljava/lang/Math;->min(FF)F

    move-result v3

    const/high16 v4, 0x44870000    # 1080.0f

    div-float/2addr v3, v4

    const v4, 0x3ee66666    # 0.45f

    const/high16 v5, 0x40000000    # 2.0f

    invoke-static {v3, v4, v5}, Lkotlin/ranges/RangesKt;->coerceIn(FFF)F

    move-result v3

    :cond_scale_one
    invoke-virtual {p1}, Lcom/example/utils/ColorAdjustParams;->getBlur()F

    move-result v4

    const/high16 v5, 0x42c80000    # 100.0f

    div-float/2addr v4, v5

    const/4 v5, 0x0

    const/high16 v6, 0x3f800000    # 1.0f

    invoke-static {v4, v5, v6}, Lkotlin/ranges/RangesKt;->coerceIn(FFF)F

    move-result v4

    const/high16 v5, 0x41600000    # 14.0f

    mul-float/2addr v4, v5

    mul-float/2addr v4, v3

    const/high16 v5, 0x3e800000    # 0.25f

    cmpl-float v5, v4, v5

    if-lez v5, :cond_no_blur

    sget-object v5, Landroid/graphics/Shader$TileMode;->CLAMP:Landroid/graphics/Shader$TileMode;

    invoke-static {v4, v4, v5}, Landroid/graphics/RenderEffect;->createBlurEffect(FFLandroid/graphics/Shader$TileMode;)Landroid/graphics/RenderEffect;

    move-result-object v4

    invoke-static {v4, v2}, Landroid/graphics/RenderEffect;->createChainEffect(Landroid/graphics/RenderEffect;Landroid/graphics/RenderEffect;)Landroid/graphics/RenderEffect;

    move-result-object v2

    :cond_no_blur
    return-object v2
.end method"""

    src = src[:start] + clean_method + src[end:]

    # 3. Tighten CPU Pass 3 highlight bloom constants so explicit Glow stays specular-tight with zero milky halo.
    for old, new in [
        ("const v4, 0x3f051eb8    # 0.52f", "const v4, 0x3e4ccccd    # 0.20f"),
        ("const v16, 0x3f47ae14    # 0.78f", "const v16, 0x3f666666    # 0.90f"),
        ("const v12, 0x3d75c28f    # 0.06f", "const v12, 0x3d23d70a    # 0.04f"),
        ("const v11, 0x3c1374bc    # 0.009f", "const v11, 0x3ba3d70a    # 0.005f"),
        ("const v16, 0x3b449ba6    # 0.003f", "const v16, 0x3b03126f    # 0.002f"),
    ]:
        src = exact(src, old, new, 1)

    ce.write_text(src)
    print("build41.py: patched version 1.0.41 (41), eliminated RuntimeShader RenderEffect, tightened Pass 3 bloom.")


if __name__ == "__main__":
    import sys
    patch_editor(Path(sys.argv[1]))
