"""Surgical Build 42 patches applied on top of pinned Glowmotion Astra 1.4 Build 40.

Preserves all Build 41 improvements (zero RuntimeShader, tight Pass 3 bloom,
unobstructed canvas + scrollable Camera Move dock, unlimited separate Camera/Null
layers, DetailPass) and eliminates the remaining Android 15 video-only blur/halo:
  1. ColorAdjustmentEngine.buildGpuRenderEffect returns null whenever blur <= 0.1f
     (zero RenderEffect offscreen RenderNode FBO on Main Video, Overlay Video, and
     Fullscreen Video; all three automatically fall back to direct single-pass
     Image(..., colorFilter = toComposeColorFilterOrNull(params)), matching Photos).
  2. EditorCanvasViewKt.applyTextureViewColorAdjust clears setRenderEffect(null)
     and applies direct TextureView.setLayerType(LAYER_TYPE_HARDWARE, paint)
     (TextureView.mLayerPaint in one GPU SurfaceTexture pass) when blur <= 0.1f,
     using buildFastColorMatrix when !needsAdvancedPixelPass() else buildPreviewColorMatrix.
  3. Upgrades Overlay & Fullscreen video frame fetches from frameHeight() to
     pausedHeight() (now >= 1440 with native getFrameAtTime first in PreviewRuntime).
  4. Keeps ExoPlayer DefaultTrackSelector uncapped in both DETAIL (0) and BALANCED (1)
     modes so only explicit SMOOTH (2) caps playback resolution.
"""
from pathlib import Path
import struct

ASTRA40_SHA256 = "d50dadd9e473faaacb06b4d6af3721f5fa4483af386e4ce5c55e9c1aeda691b0"
OLD_VER_STR = "1.0.40"
NEW_VER_STR = "1.0.42"
OLD_VER_CODE = 40
NEW_VER_CODE = 42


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
    # 1. Bump version metadata (keeps applicationId com.aistudio.glowmation.astra7).
    build_cfg_hits = list(editor_dir.rglob("com/example/BuildConfig.smali"))
    assert len(build_cfg_hits) == 1, build_cfg_hits
    bc = build_cfg_hits[0]
    t = bc.read_text()
    t = exact(t, "VERSION_CODE:I = 0x28", "VERSION_CODE:I = 0x2a", 1)
    t = exact(t, "1.0.40", "1.0.42", 1)
    bc.write_text(t)

    app_hits = list(editor_dir.rglob("com/example/GlowmotionApplication$Companion.smali"))
    if app_hits:
        ap = app_hits[0]
        at = ap.read_text()
        if "1.0.40 (40)" in at:
            ap.write_text(at.replace("1.0.40 (40)", "1.0.42 (42)"))

    # 2. ColorAdjustmentEngine.smali: return null from buildGpuRenderEffect when blur <= 0.1f
    #    so ALL video Image previews use direct ColorFilter (identical to crisp Photos)
    #    with zero Compose GraphicsLayer RenderEffect offscreen FBO.
    ce_hits = list(editor_dir.rglob("com/example/utils/ColorAdjustmentEngine.smali"))
    assert len(ce_hits) == 1, ce_hits
    ce = ce_hits[0]
    src = ce.read_text()

    sig = ".method public final buildGpuRenderEffect(Lcom/example/utils/ColorAdjustParams;FF)Landroid/graphics/RenderEffect;"
    start = src.index(sig)
    end = src.index(".end method", start) + len(".end method")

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

    if-eqz v0, :cond_check_blur

    return-object v1

    :cond_check_blur
    invoke-virtual {p1}, Lcom/example/utils/ColorAdjustParams;->getBlur()F

    move-result v3

    const v4, 0x3dcccccd    # 0.1f

    cmpl-float v3, v3, v4

    if-lez v3, :cond_return_null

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

    if-lez v5, :cond_return_null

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

    sget-object v5, Landroid/graphics/Shader$TileMode;->CLAMP:Landroid/graphics/Shader$TileMode;

    invoke-static {v4, v4, v5}, Landroid/graphics/RenderEffect;->createBlurEffect(FFLandroid/graphics/Shader$TileMode;)Landroid/graphics/RenderEffect;

    move-result-object v4

    invoke-static {v4, v2}, Landroid/graphics/RenderEffect;->createChainEffect(Landroid/graphics/RenderEffect;Landroid/graphics/RenderEffect;)Landroid/graphics/RenderEffect;

    move-result-object v2

    return-object v2

    :cond_return_null
    return-object v1
.end method"""

    src = src[:start] + clean_method + src[end:]

    # 3. Tighten CPU Pass 3 highlight bloom constants (preserve Build 41 fix).
    for old, new in [
        ("const v4, 0x3f051eb8    # 0.52f", "const v4, 0x3e4ccccd    # 0.20f"),
        ("const v16, 0x3f47ae14    # 0.78f", "const v16, 0x3f666666    # 0.90f"),
        ("const v12, 0x3d75c28f    # 0.06f", "const v12, 0x3d23d70a    # 0.04f"),
        ("const v11, 0x3c1374bc    # 0.009f", "const v11, 0x3ba3d70a    # 0.005f"),
        ("const v16, 0x3b449ba6    # 0.003f", "const v16, 0x3b03126f    # 0.002f"),
    ]:
        src = exact(src, old, new, 1)

    ce.write_text(src)

    # 4. EditorCanvasViewKt.smali: patch applyTextureViewColorAdjust so that when
    #    buildGpuRenderEffect returns null (no explicit blur > 0.1f), we clear
    #    TextureView.setRenderEffect(null) and apply ColorMatrixColorFilter directly
    #    via TextureView.setLayerType(LAYER_TYPE_HARDWARE, paint) (mLayerPaint on the
    #    single SurfaceTexture quad — zero extra offscreen RenderNode FBO).
    ec_hits = list(editor_dir.rglob("com/example/ui/screens/EditorCanvasViewKt.smali"))
    assert len(ec_hits) == 1, ec_hits
    ec = ec_hits[0]
    esrc = ec.read_text()

    tv_sig = ".method public static final applyTextureViewColorAdjust(Landroid/view/TextureView;Lcom/example/utils/ColorAdjustParams;)V"
    tstart = esrc.index(tv_sig)
    tend = esrc.index(".end method", tstart) + len(".end method")

    clean_tv = """.method public static final applyTextureViewColorAdjust(Landroid/view/TextureView;Lcom/example/utils/ColorAdjustParams;)V
    .locals 9
    .param p0, "textureView"    # Landroid/view/TextureView;
    .param p1, "params"    # Lcom/example/utils/ColorAdjustParams;

    const-string v0, "textureView"

    invoke-static {p0, v0}, Lkotlin/jvm/internal/Intrinsics;->checkNotNullParameter(Ljava/lang/Object;Ljava/lang/String;)V

    const-string v0, "params"

    invoke-static {p1, v0}, Lkotlin/jvm/internal/Intrinsics;->checkNotNullParameter(Ljava/lang/Object;Ljava/lang/String;)V

    invoke-virtual {p0}, Landroid/view/TextureView;->getWidth()I

    move-result v0

    int-to-float v0, v0

    invoke-virtual {p0}, Landroid/view/TextureView;->getHeight()I

    move-result v1

    int-to-float v1, v1

    invoke-virtual {p1}, Lcom/example/utils/ColorAdjustParams;->isNeutral()Z

    move-result v2

    if-eqz v2, :cond_sig

    const-string v2, ""

    goto :goto_sig_done

    :cond_sig
    invoke-virtual {p1}, Lcom/example/utils/ColorAdjustParams;->signatureKey()Ljava/lang/String;

    move-result-object v2

    float-to-int v3, v0

    float-to-int v4, v1

    new-instance v5, Ljava/lang/StringBuilder;

    invoke-direct {v5}, Ljava/lang/StringBuilder;-><init>()V

    invoke-virtual {v5, v2}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;

    move-result-object v2

    const-string v5, "_"

    invoke-virtual {v2, v5}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;

    move-result-object v2

    invoke-virtual {v2, v3}, Ljava/lang/StringBuilder;->append(I)Ljava/lang/StringBuilder;

    move-result-object v2

    const-string v3, "x"

    invoke-virtual {v2, v3}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;

    move-result-object v2

    invoke-virtual {v2, v4}, Ljava/lang/StringBuilder;->append(I)Ljava/lang/StringBuilder;

    move-result-object v2

    invoke-virtual {v2}, Ljava/lang/StringBuilder;->toString()Ljava/lang/String;

    move-result-object v2

    :goto_sig_done
    sget-object v3, Lcom/example/ui/screens/EditorCanvasViewKt;->appliedTextureViewAdjustSigs:Ljava/util/WeakHashMap;

    invoke-virtual {v3, p0}, Ljava/util/WeakHashMap;->get(Ljava/lang/Object;)Ljava/lang/Object;

    move-result-object v3

    invoke-static {v3, v2}, Lkotlin/jvm/internal/Intrinsics;->areEqual(Ljava/lang/Object;Ljava/lang/Object;)Z

    move-result v3

    if-eqz v3, :cond_apply

    return-void

    :cond_apply
    sget-object v3, Lcom/example/ui/screens/EditorCanvasViewKt;->appliedTextureViewAdjustSigs:Ljava/util/WeakHashMap;

    check-cast v3, Ljava/util/Map;

    invoke-interface {v3, p0, v2}, Ljava/util/Map;->put(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;

    invoke-virtual {p1}, Lcom/example/utils/ColorAdjustParams;->isNeutral()Z

    move-result v3

    const/4 v4, 0x0

    const/16 v5, 0x1f

    const/4 v6, 0x0

    if-eqz v3, :cond_non_neutral

    sget v3, Landroid/os/Build$VERSION;->SDK_INT:I

    if-lt v3, v5, :cond_clear_layer

    :try_start_0
    invoke-virtual {p0, v6}, Landroid/view/TextureView;->setRenderEffect(Landroid/graphics/RenderEffect;)V
    :try_end_0
    .catchall {:try_start_0 .. :try_end_0} :catchall_0

    goto :goto_clear_layer

    :catchall_0
    move-exception v3

    :cond_clear_layer
    :goto_clear_layer
    invoke-virtual {p0}, Landroid/view/TextureView;->getLayerType()I

    move-result v3

    if-eqz v3, :cond_neutral_ret

    invoke-virtual {p0, v4, v6}, Landroid/view/TextureView;->setLayerType(ILandroid/graphics/Paint;)V

    :cond_neutral_ret
    return-void

    :cond_non_neutral
    sget v3, Landroid/os/Build$VERSION;->SDK_INT:I

    if-lt v3, v5, :cond_direct_paint

    const/high16 v3, 0x3f800000    # 1.0f

    cmpg-float v5, v0, v3

    if-lez v5, :cond_post_retry

    cmpg-float v3, v1, v3

    if-gtz v3, :cond_try_fx

    :cond_post_retry
    :try_start_1
    new-instance v3, Lcom/example/ui/screens/EditorCanvasViewKt$$ExternalSyntheticLambda73;

    invoke-direct {v3, p0, p1}, Lcom/example/ui/screens/EditorCanvasViewKt$$ExternalSyntheticLambda73;-><init>(Landroid/view/TextureView;Lcom/example/utils/ColorAdjustParams;)V

    invoke-virtual {p0, v3}, Landroid/view/TextureView;->post(Ljava/lang/Runnable;)Z

    :cond_try_fx
    sget-object v3, Lcom/example/utils/ColorAdjustmentEngine;->INSTANCE:Lcom/example/utils/ColorAdjustmentEngine;

    invoke-virtual {v3, p1, v0, v1}, Lcom/example/utils/ColorAdjustmentEngine;->buildGpuRenderEffect(Lcom/example/utils/ColorAdjustParams;FF)Landroid/graphics/RenderEffect;

    move-result-object v3

    if-eqz v3, :cond_no_blur_fx

    invoke-virtual {p0, v3}, Landroid/view/TextureView;->setRenderEffect(Landroid/graphics/RenderEffect;)V

    invoke-virtual {p0}, Landroid/view/TextureView;->getLayerType()I

    move-result v5

    if-eqz v5, :cond_fx_ret

    invoke-virtual {p0, v4, v6}, Landroid/view/TextureView;->setLayerType(ILandroid/graphics/Paint;)V

    :cond_fx_ret
    return-void

    :cond_no_blur_fx
    invoke-virtual {p0, v6}, Landroid/view/TextureView;->setRenderEffect(Landroid/graphics/RenderEffect;)V
    :try_end_1
    .catchall {:try_start_1 .. :try_end_1} :catchall_1

    goto :cond_direct_paint

    :catchall_1
    move-exception v3

    :cond_direct_paint
    sget-object v3, Lcom/example/utils/ColorAdjustmentEngine;->INSTANCE:Lcom/example/utils/ColorAdjustmentEngine;

    invoke-virtual {p1}, Lcom/example/utils/ColorAdjustParams;->needsAdvancedPixelPass()Z

    move-result v4

    if-nez v4, :cond_adv_cm

    invoke-virtual {v3, p1}, Lcom/example/utils/ColorAdjustmentEngine;->buildFastColorMatrix(Lcom/example/utils/ColorAdjustParams;)Landroid/graphics/ColorMatrix;

    move-result-object v3

    goto :goto_cm_ready

    :cond_adv_cm
    invoke-virtual {v3, p1}, Lcom/example/utils/ColorAdjustmentEngine;->buildPreviewColorMatrix(Lcom/example/utils/ColorAdjustParams;)Landroid/graphics/ColorMatrix;

    move-result-object v3

    :goto_cm_ready
    new-instance v4, Landroid/graphics/ColorMatrixColorFilter;

    invoke-direct {v4, v3}, Landroid/graphics/ColorMatrixColorFilter;-><init>(Landroid/graphics/ColorMatrix;)V

    new-instance v5, Landroid/graphics/Paint;

    invoke-direct {v5}, Landroid/graphics/Paint;-><init>()V

    const/4 v6, 0x1

    invoke-virtual {v5, v6}, Landroid/graphics/Paint;->setDither(Z)V

    check-cast v4, Landroid/graphics/ColorFilter;

    invoke-virtual {v5, v4}, Landroid/graphics/Paint;->setColorFilter(Landroid/graphics/ColorFilter;)Landroid/graphics/ColorFilter;

    const/4 v6, 0x2

    invoke-virtual {p0, v6, v5}, Landroid/view/TextureView;->setLayerType(ILandroid/graphics/Paint;)V

    return-void
.end method"""

    esrc = esrc[:tstart] + clean_tv + esrc[tend:]
    ec.write_text(esrc)

    # 5. Upgrade Overlay & Fullscreen video frame fetches from frameHeight() to pausedHeight().
    frame_upgraded = 0
    for pattern in (
        "com/example/ui/screens/EditorCanvasViewKt$EditorCanvasView$2$3$3$1$8$7$3$2$3$1$2.smali",
        "com/example/ui/screens/FullscreenPreviewOverlayKt$FullscreenPreviewOverlay$3$1$2$1$3$1$7$2$2$3$1.smali",
        "com/example/ui/screens/FullscreenPreviewOverlayKt$FullscreenPreviewOverlay$3$1$2$1$3$1$8$5$2$2$3$1.smali",
    ):
        hits = list(editor_dir.rglob(pattern))
        if len(hits) == 1:
            txt = hits[0].read_text()
            old_call = "Lcom/example/astra/PreviewRuntime;->frameHeight()I"
            new_call = "Lcom/example/astra/PreviewRuntime;->pausedHeight()I"
            if old_call in txt:
                hits[0].write_text(exact(txt, old_call, new_call, 1))
                frame_upgraded += 1

    # 6. Keep ExoPlayer DefaultTrackSelector uncapped in both DETAIL (0) and BALANCED (1)
    #    modes; only explicit SMOOTH (2) caps video playback size.
    esk_hits = list(editor_dir.rglob("com/example/ui/screens/EditorScreenKt.smali"))
    assert len(esk_hits) == 1, esk_hits
    esk = esk_hits[0]
    ksrc = esk.read_text()
    old_cap = """    invoke-static {}, Lcom/example/astra/PreviewRuntime;->mode()I

    move-result v7

    if-nez v7, :cond_0

    const v6, 0x7fffffff

    :cond_0"""
    new_cap = """    invoke-static {}, Lcom/example/astra/PreviewRuntime;->mode()I

    move-result v7

    const/4 v4, 0x2

    if-ge v7, v4, :cond_0

    const v6, 0x7fffffff

    :cond_0"""
    ksrc = exact(ksrc, old_cap, new_cap, 1)
    esk.write_text(ksrc)

    print(
        f"build42.py: patched 1.0.42 (42); buildGpuRenderEffect returns null when blur<=0.1; "
        f"TextureView direct mLayerPaint; upgraded {frame_upgraded} frameHeight->pausedHeight; "
        f"uncapped TrackSelector in DETAIL/BALANCED."
    )


if __name__ == "__main__":
    import sys
    patch_editor(Path(sys.argv[1]))
