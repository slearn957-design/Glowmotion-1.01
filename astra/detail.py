"""One local detail algorithm for paused photos, processed video, and live previews."""
def install(utils,ui,change):
    helper='Lcom/example/astra/DetailPass;'
    photos=utils/'CutoutSegmentationHelper.smali'
    change(photos,'''    int-to-float v10, v8

    const v11, 0x3f933333    # 1.15f

    mul-float/2addr v10, v11

    invoke-static {v10}, Lkotlin/math/MathKt;->roundToInt(F)I''',
           '    invoke-static {v8}, '+helper+'->decodeCeiling(I)I')
    # Larger preview targets only apply to grading. Keep cutout, filmstrip and
    # all lower-memory decoder fallbacks. Do not upscale undersized sources.
    for kind in ['EditorCanvasViewKt','FullscreenPreviewOverlayKt']:
        path=ui/(kind+'.smali')
        import re
        matches=re.findall(r'invoke-virtual [^\n]*->getPhotoPreviewMaxDim\([^\n]+\n\n    move-result (v\d+)',path.read_text())
        assert len(matches)==2,matches
        s=path.read_text()
        s=re.sub(r'(invoke-virtual [^\n]*->getPhotoPreviewMaxDim\([^\n]+\n\n    move-result (v\d+))',
             r'\1\n    invoke-static/range {\2 .. \2}, Lcom/example/astra/PreviewRuntime;->gradeSide(I)I\n    move-result \2',s)
        path.write_text(s)
    engine=utils/'ColorAdjustmentEngine.smali'
    # Replace the old HDR downscale and large unsharp mask. High temporary
    # registers are dead at this point. Preserve the original blur/colour controls.
    s=engine.read_text()
    start=s.index('    :cond_23\n    :goto_1d',s.index('.method public final applyAdjustmentsToBitmap('))
    end=s.index('    :cond_39\n',start)
    assert 'hdrBlurSmall' in s[start:end] and '"boost"' in s[start:end]
    s=s[:start]+'''    :cond_23
    :goto_1d
    move-object/from16 v92, v15
    move/from16 v93, v13
    move/from16 v94, v11
    move/from16 v95, v20
    move/from16 v96, v22
    move/from16 v97, v23
    move/from16 v98, v24
    invoke-static/range {v92 .. v98}, Lcom/example/astra/DetailPass;->apply([IIIFFFF)V
'''+s[end:]
    # Matrix-only controls do not need neighbouring texels, an AGSL sampler
    # or a blur surface. Advanced controls use a single pixel-centred pass.
    k=s.index('    :cond_0\n',s.index('.method public final buildGpuRenderEffect('))+len('    :cond_0\n')
    s=s[:k]+'''    invoke-virtual {v2}, Lcom/example/utils/ColorAdjustParams;->needsAdvancedPixelPass()Z
    move-result v0
    if-nez v0, :advancedGrade
    invoke-virtual/range {p0 .. p1}, Lcom/example/utils/ColorAdjustmentEngine;->buildFastColorMatrix(Lcom/example/utils/ColorAdjustParams;)Landroid/graphics/ColorMatrix;
    move-result-object v0
    new-instance v1, Landroid/graphics/ColorMatrixColorFilter;
    invoke-direct {v1,v0}, Landroid/graphics/ColorMatrixColorFilter;-><init>(Landroid/graphics/ColorMatrix;)V
    invoke-static {v1}, Landroid/graphics/RenderEffect;->createColorFilterEffect(Landroid/graphics/ColorFilter;)Landroid/graphics/RenderEffect;
    move-result-object v0
    return-object v0
    :advancedGrade
'''+s[k:]
    start=s.index('// Pass 2: Resolution-normalized',k)
    end=s.index('// Pass 3: Smooth resolution-normalized',start)
    shader="""// Local detail. Only the centre texel carries colour.
            if (sharpenAmt > 0.002 || hdrAmt > 0.002 || clarityAmt != 0.0 || darkMetalAmt > 0.002) {
                float3 weight = float3(0.2126, 0.7152, 0.0722);
                float m = dot(cRaw, weight);
                float u = dot(sampleUnpremul(coord + float2(0.0, -1.0)), weight);
                float v = dot(sampleUnpremul(coord + float2(0.0, 1.0)), weight);
                float l = dot(sampleUnpremul(coord + float2(-1.0, 0.0)), weight);
                float r = dot(sampleUnpremul(coord + float2(1.0, 0.0)), weight);
                float lo = min(m,min(min(u,v),min(l,r)));
                float hi = max(m,max(max(u,v),max(l,r)));
                float span = hi-lo;
                float amount = sharpenAmt*0.558 + hdrAmt*0.29 + clarityAmt*0.304 + darkMetalAmt*0.12;
                float detail = (m-0.25*(u+v+l+r))*amount;
                detail *= smoothstep(0.008,0.016,span)*clamp((0.4392-span)/0.251,0.0,1.0);
                c = clamp(c+float3(clamp(detail,max(lo-m,-0.0392),min(hi-m,0.0392))),0.0,1.0);
            }
            """
    assert s.count(s[start:end])==2
    s=s.replace(s[start:end],shader.replace('\n','\\n'))
    engine.write_text(s)
    # Explicit Glow still blooms bright highlights. Do not haze the entire frame.
    for old,new in [('float thresh = 0.62 - 0.12 * glowRadius;', 'float thresh = 0.78 - 0.06 * glowRadius;'),
                    ('float maxR = minDim * (0.016 + 0.022 * glowRadius);','float maxR = minDim * (0.003 + 0.009 * glowRadius);'),
                    ('float threshSpan = max(1.0 - thresh, 0.28);','float threshSpan = max(1.0 - thresh, 0.22);'),
                    ('bloomAmt * 0.72','bloomAmt * 0.52'),
                    ('const v12, 0x3e0f5c29    # 0.14f','const v12, 0x3d75c28f    # 0.06f'),
                    ('const v16, 0x3f0a3d71    # 0.54f','const v16, 0x3f47ae14    # 0.78f'),
                    ('const v11, 0x3d1374bc    # 0.036f','const v11, 0x3c1374bc    # 0.009f'),
                    ('const v16, 0x3d2c0831    # 0.042f','const v16, 0x3b449ba6    # 0.003f'),
                    ('const v4, 0x3f70a3d7    # 0.94f','const v4, 0x3f051eb8    # 0.52f')]:
        change(engine,old,new,1 if old.startswith('const ') else 2)
