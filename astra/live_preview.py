"""Keep live video on its player, and decode a precise still only when paused."""
import re

def install(ui,change):
    canvas=ui/'EditorCanvasViewKt.smali'
    full=ui/'FullscreenPreviewOverlayKt.smali'
    player='Landroidx/media3/exoplayer/ExoPlayer;'
    preview='Lcom/example/astra/PreviewRuntime;'
    state='Lcom/example/ui/screens/VideoEditorState;'
    for suffix in ('7$3$2$2$1$1','8$7$3$2$2$1$1'):
        flow=ui/f'EditorCanvasViewKt$EditorCanvasView$2$3$3$1${suffix}.smali'
        # Gate the snapshot before it even observes time. Otherwise, while
        # waiting for the first frame the retriever competes with the player.
        check=re.search(r'    invoke-static \{p1\}, [^\n]+MutableState;\)Z\n\n    move-result v0\n\n    if-eqz v0, :cond_0\n',flow.read_text())
        assert check,flow
        change(flow,check[0],'')
        collector=flow.with_name(flow.stem+'$2.smali')
        change(collector,preview+'->frameHeight()I',preview+'->pausedHeight()I')
        # Drop a stale paused frame when playback starts. A delayed result
        # cannot cover a live surface because the draw has a separate gate.
        change(collector,'    if-eqz p1, :cond_2\n', '''    if-nez p1, :astraStill
    const/4 v1, 0x0
    goto :astraAssign
    :astraStill
''')
        anchor='    if-eqz v1, :cond_2\n'
        change(collector,anchor,anchor+'    :astraAssign\n')
    # The shared canvas may reattach while buffering. Avoid a seek to the
    # player's own position. Preserve real jumps and all paused scrubbing.
    change(canvas,player+'->isPlaying()Z',player+'->getPlayWhenReady()Z',2)
    change(canvas,'    invoke-interface {p2, v3, v4}, '+player+'->seekTo(J)V','    nop',2)

    # Keep the fullscreen request key stable as playback advances. The
    # ordinary timestamp remains available to the player and null keys.
    for suffix,reg,label in [('7$2$2','32','Main'),('8$5$2$2','174','Pip')]:
        prefix='FullscreenPreviewOverlayKt$FullscreenPreviewOverlay$3$1$2$1$3$1$'+suffix
        load=ui/(prefix+'$2$1$1.smali')
        change(load,preview+'->frameHeight()I',preview+'->pausedHeight()I')
        check=re.search(r'    if-eqz v1, :cond_0\n\n    iget-object v1, p0, [^\n]+FallbackBmp\$delegate:[^\n]+\n\n    invoke-static \{v1\}, [^\n]+Bitmap;\n\n    move-result-object v1\n\n    if-nez v1, :cond_2',load.read_text())
        assert check,load
        change(load,check[0],'''    if-eqz v1, :cond_0
    const/4 v0, 0x0
    goto :astraAssign''')
        anchor='    if-eqz v0, :cond_2\n'
        change(load,anchor,anchor+'    :astraAssign\n')
        anchor=f'    mul-long v1, v{reg}, v26\n'
        change(full,anchor,anchor+f'''    move/from16 v{reg}, p17
    if-eqz v{reg}, :astra{label}Paused
    const-wide/16 v1, 0x0
    :astra{label}Paused
''')
        attach=ui/(prefix+'$2$4$1$1$1.smali')
        change(attach,player+'->isPlaying()Z',player+'->getPlayWhenReady()Z')
    print('Installed paused-only frame retrieval for Main, PIP and fullscreen.')
