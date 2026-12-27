"""Measure the existing bottom tool slot and bind each timed camera row to the ruler."""
def install(ui,change,add):
    screen=ui/'EditorScreenKt.smali'
    state='Lcom/example/ui/screens/VideoEditorState;'
    row='Lcom/example/ui/screens/TimelineTrackViewsKt;'
    editor='Lcom/example/astra/CameraKeys$Editor;'
    rows='Lcom/example/astra/ShotRows;'
    fn0='Lkotlin/jvm/functions/Function0;'
    fn1='Lkotlin/jvm/functions/Function1;'
    comp='Landroidx/compose/runtime/Composer;'
    setter='    invoke-static {p0, v0}, Lcom/example/ui/screens/EditorScreenKt;->EditorScreen$lambda$162(Landroidx/compose/runtime/MutableIntState;I)V'
    change(screen,setter,setter+'\n    invoke-static {v0}, Lcom/example/astra/CameraPanel;->measured(I)V')
    change(ui/'VideoEditorState.smali','.method private final astraObserve()V','.method public final astraObserve()V')
    change(ui/'VideoEditorState.smali','invoke-direct {p0}, '+state+'->astraObserve()V','invoke-virtual {p0}, '+state+'->astraObserve()V',2)
    sig=f'(FZZFF{state}{fn0}{comp}II)V'
    change(ui/'EditorTimelineSequencerKt.smali',row+'->NullCameraTrackRow-iHT-50w'+sig,row+'->astraShotRows'+sig)
    add(ui/'TimelineTrackViewsKt.smali',f"""
.method public static astraShotRows{sig}
    .locals 6
    invoke-virtual {{p5}}, {state}->astraObserve()V
    new-instance v0, {rows}
    invoke-direct {{v0,p5,p6,p0,p4}}, {rows}-><init>({editor}{fn0}FF)V
    const/4 v1, 0
    invoke-virtual {{v0}}, {rows}->updater(){fn1}
    move-result-object v2
    move-object v3, p7
    const/4 v4, 0
    const/4 v5, 2
    invoke-static/range {{v0 .. v5}}, Landroidx/compose/ui/viewinterop/AndroidView_androidKt;->AndroidView({fn1}Landroidx/compose/ui/Modifier;{fn1}{comp}II)V
    return-void
.end method
""")
