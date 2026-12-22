import re, sys
from pathlib import Path

cam_dir = Path(sys.argv[1])
maker_base = next(cam_dir.glob("smali*/com/samsung/android/camera/core2/maker/MakerBase.smali"))
src = maker_base.read_text()
pattern = re.compile(
    r"(    iget-object p0, p2, Lcom/samsung/android/camera/core2/container/DeviceConfiguration;->n:Lcom/samsung/android/camera/core2/container/PicCbImgSizeConfig;\n(?:\s*\.line \d+\n)*\s*invoke-static \{p0\}, Ljava/util/Optional;->ofNullable\(Ljava/lang/Object;\)Ljava/util/Optional;)"
)
if "cond_clear_second_done" not in src:
    assert pattern.search(src), "MakerBase secondPicCbImgSizeConfig block not found"
    replacement = """    iget-object p0, p2, Lcom/samsung/android/camera/core2/container/DeviceConfiguration;->n:Lcom/samsung/android/camera/core2/container/PicCbImgSizeConfig;

    if-eqz p0, :cond_clear_second_done

    invoke-virtual {p1, v0}, Lcom/samsung/android/camera/core2/CamCapability;->E(Ljava/lang/Integer;)Ljava/util/List;

    move-result-object v1

    iget-object v2, p0, Lcom/samsung/android/camera/core2/container/PicCbImgSizeConfig;->a:Landroid/util/Size;

    invoke-interface {v1, v2}, Ljava/util/List;->contains(Ljava/lang/Object;)Z

    move-result v1

    if-nez v1, :cond_clear_second_done

    const/4 p0, 0x0

    iput-object p0, p2, Lcom/samsung/android/camera/core2/container/DeviceConfiguration;->n:Lcom/samsung/android/camera/core2/container/PicCbImgSizeConfig;

    :cond_clear_second_done
    invoke-static {p0}, Ljava/util/Optional;->ofNullable(Ljava/lang/Object;)Ljava/util/Optional;"""
    maker_base.write_text(pattern.sub(replacement, src, count=1))
    print("Patched MakerBase.smali")

# Ensure PreviewAnimationLayerView.onPreviewSnapShotError invokes pending callback (e.g. 64MP resolution switch)
palv = next(cam_dir.glob("smali*/com/sec/android/app/camera/layer/previewanimation/PreviewAnimationLayerView.smali"))
psrc = palv.read_text()
m_runnable = re.search(
    r'const-string v0, "onPreviewSnapShotError : ignored, preview animation was cancelled".*?'
    r'new-instance v0, (L[^;]+;)\s+const/4 v1, 0x1\s+invoke-direct \{v0, p0, v1\}, \1-><init>\(Lcom/sec/android/app/camera/layer/previewanimation/PreviewAnimationLayerView;I\)V.*?'
    r'(:cond_1\s+const/4 v0, 0x1\s+iput-boolean v0, p0, Lcom/sec/android/app/camera/layer/previewanimation/PreviewAnimationLayerView;->e:Z.*?\.end method)',
    psrc,
    re.S,
)
assert m_runnable, "PreviewAnimationLayerView onPreviewSnapShotError block not found"
runnable_desc = m_runnable.group(1)
runnable_path = next(cam_dir.glob(f"smali*/{runnable_desc[1:-1]}.smali"))
m_cb_field = re.search(
    r'iget-object v\d+, v\d+, Lcom/sec/android/app/camera/layer/previewanimation/PreviewAnimationLayerView;->([a-zA-Z0-9_]+:(L[^;]+;))\s+if-eqz v\d+, :cond_\w+\s+invoke-interface \{v\d+\}, \2->c\(\)V',
    psrc,
)
assert m_cb_field, "PreviewAnimationLayerView callback field not found"
cb_field, cb_cls = m_cb_field.group(1), m_cb_field.group(2)

m_pres = re.search(
    r'iget-object p0, p0, Lcom/sec/android/app/camera/layer/previewanimation/PreviewAnimationLayerView;->([a-zA-Z0-9_]+:L[^;]+;)\s+check-cast p0, (L[^;]+;)',
    psrc,
)
assert m_pres, "PreviewAnimationLayerView presenter field not found"
pres_field, pres_cls = m_pres.group(1), m_pres.group(2)
m_handler = re.search(
    rf'check-cast v\d+, {re.escape(pres_cls)}\s+iget-object [^,]+, v\d+, {re.escape(pres_cls)}->([a-zA-Z0-9_]+:Landroid/os/Handler;)',
    psrc,
)
assert m_handler, "PreviewAnimationLayerPresenter Handler field not found"
handler_field = m_handler.group(1)

if handler_field not in m_runnable.group(2):
    old_cond1 = m_runnable.group(2).removesuffix("\n.end method")
    new_cond1 = (
        ":cond_1\n"
        "    const/4 v0, 0x1\n\n"
        "    iput-boolean v0, p0, Lcom/sec/android/app/camera/layer/previewanimation/PreviewAnimationLayerView;->e:Z\n\n"
        f"    new-instance v0, {runnable_desc}\n\n"
        "    const/4 v1, 0x2\n\n"
        f"    invoke-direct {{v0, p0, v1}}, {runnable_desc}-><init>(Lcom/sec/android/app/camera/layer/previewanimation/PreviewAnimationLayerView;I)V\n\n"
        f"    iget-object v1, p0, Lcom/sec/android/app/camera/layer/previewanimation/PreviewAnimationLayerView;->{pres_field}\n\n"
        f"    check-cast v1, {pres_cls}\n\n"
        f"    iget-object v1, v1, {pres_cls}->{handler_field}\n\n"
        "    invoke-virtual {v1, v0}, Landroid/os/Handler;->post(Ljava/lang/Runnable;)Z\n\n"
        "    return-void"
    )
    palv.write_text(psrc.replace(old_cond1, new_cond1, 1))
    print("Patched PreviewAnimationLayerView.smali")

rsrc = runnable_path.read_text()
if ":cond_snap_err_done" not in rsrc:
    r_anchor = f"    iget v0, p0, {runnable_desc}->a:I\n\n    packed-switch v0, :pswitch_data_0"
    assert r_anchor in rsrc, "run() dispatch not found in PreviewAnimationLayerView runnable"
    r_repl = (
        f"    iget v0, p0, {runnable_desc}->a:I\n\n"
        "    const/4 v1, 0x2\n\n"
        "    if-ne v0, v1, :cond_not_snap_err\n\n"
        f"    iget-object p0, p0, {runnable_desc}->b:Lcom/sec/android/app/camera/layer/previewanimation/PreviewAnimationLayerView;\n\n"
        f"    iget-object v0, p0, Lcom/sec/android/app/camera/layer/previewanimation/PreviewAnimationLayerView;->{cb_field}\n\n"
        "    if-eqz v0, :cond_snap_err_done\n\n"
        f"    invoke-interface {{v0}}, {cb_cls}->c()V\n\n"
        "    const/4 v0, 0x0\n\n"
        f"    iput-object v0, p0, Lcom/sec/android/app/camera/layer/previewanimation/PreviewAnimationLayerView;->{cb_field}\n\n"
        "    :cond_snap_err_done\n"
        "    return-void\n\n"
        "    :cond_not_snap_err\n"
        "    packed-switch v0, :pswitch_data_0"
    )
    runnable_path.write_text(rsrc.replace(r_anchor, r_repl, 1))
    print(f"Patched {runnable_path.name}")

# Use Surface instead of SurfaceView for PixelCopy preview snapshots (fixes error 3 on S21 HAL)
for smali in cam_dir.glob("smali*/*/*.smali"):
    usrc = smali.read_text()
    if "Landroid/view/PixelCopy;->request(Landroid/view/SurfaceView;" not in usrc:
        continue
    old_pc = (
        "    invoke-virtual {p1}, Landroid/view/Surface;->isValid()Z\n\n"
        "    move-result p1\n\n"
        "    if-nez p1, :cond_3\n\n"
        "    goto :goto_0\n\n"
        "    :cond_3\n"
        "    if-nez p2, :cond_4\n\n"
        "    invoke-static {p0, p3, p4, p5}, Landroid/view/PixelCopy;->request(Landroid/view/SurfaceView;Landroid/graphics/Bitmap;Landroid/view/PixelCopy$OnPixelCopyFinishedListener;Landroid/os/Handler;)V\n\n"
        "    return-void\n\n"
        "    :cond_4\n"
        "    invoke-static {p0, p2, p3, p4, p5}, Landroid/view/PixelCopy;->request(Landroid/view/SurfaceView;Landroid/graphics/Rect;Landroid/graphics/Bitmap;Landroid/view/PixelCopy$OnPixelCopyFinishedListener;Landroid/os/Handler;)V"
    )
    new_pc = (
        "    invoke-virtual {p1}, Landroid/view/Surface;->isValid()Z\n\n"
        "    move-result v0\n\n"
        "    if-nez v0, :cond_3\n\n"
        "    goto :goto_0\n\n"
        "    :cond_3\n"
        "    if-nez p2, :cond_4\n\n"
        "    invoke-static {p1, p3, p4, p5}, Landroid/view/PixelCopy;->request(Landroid/view/Surface;Landroid/graphics/Bitmap;Landroid/view/PixelCopy$OnPixelCopyFinishedListener;Landroid/os/Handler;)V\n\n"
        "    return-void\n\n"
        "    :cond_4\n"
        "    invoke-static {p1, p2, p3, p4, p5}, Landroid/view/PixelCopy;->request(Landroid/view/Surface;Landroid/graphics/Rect;Landroid/graphics/Bitmap;Landroid/view/PixelCopy$OnPixelCopyFinishedListener;Landroid/os/Handler;)V"
    )
    assert old_pc in usrc, f"PixelCopy SurfaceView block not found in {smali.name}"
    smali.write_text(usrc.replace(old_pc, new_pc, 1))
    print(f"Patched {smali.name} PixelCopy Surface fallback")

# Compute 35mm equivalent focal length fallback when HAL omits originalFocalLengthIn35mmFilm*
scc = next(cam_dir.glob("smali*/com/samsung/android/camera/core2/local/vendorkey/SemCameraCharacteristics.smali"))
ssrc = scc.read_text()
if "fallbackFocal35mm" not in ssrc:
    ssrc = scc.read_text()

    m_k = re.search(
        r'const-string v\d+, "samsung\.android\.lens\.info\.originalFocalLengthIn35mmFilm"\n'
        r'(?:\s*\.line \d+\n|\s*\n)*'
        r'\s*invoke-direct \{[^}]+\}, Landroid/hardware/camera2/CameraCharacteristics\$Key;-><init>\(Ljava/lang/String;Ljava/lang/Class;\)V\n'
        r'(?:\s*\.line \d+\n|\s*\n)*'
        r'\s*sput-object v\d+, Lcom/samsung/android/camera/core2/local/vendorkey/SemCameraCharacteristics;->([A-Za-z0-9_]+):Landroid/hardware/camera2/CameraCharacteristics\$Key;',
        ssrc,
    )
    m_l = re.search(
        r'const-string v\d+, "samsung\.android\.lens\.info\.originalFocalLengthIn35mmFilmFloat"\n'
        r'(?:\s*\.line \d+\n|\s*\n)*'
        r'\s*const-class v\d+, Ljava/lang/Float;\n'
        r'(?:\s*\.line \d+\n|\s*\n)*'
        r'\s*invoke-direct \{[^}]+\}, Landroid/hardware/camera2/CameraCharacteristics\$Key;-><init>\(Ljava/lang/String;Ljava/lang/Class;\)V\n'
        r'(?:\s*\.line \d+\n|\s*\n)*'
        r'\s*sput-object v\d+, Lcom/samsung/android/camera/core2/local/vendorkey/SemCameraCharacteristics;->([A-Za-z0-9_]+):Landroid/hardware/camera2/CameraCharacteristics\$Key;',
        ssrc,
    )
    assert m_k and m_l, 'originalFocalLengthIn35mmFilm keys not found'
    k_field, l_field = m_k.group(1), m_l.group(1)

    pat_try = re.compile(
        r'    :try_start_0\n'
        r'    invoke-virtual \{p0, p1\}, Landroid/hardware/camera2/CameraCharacteristics;->get\(Landroid/hardware/camera2/CameraCharacteristics\$Key;\)Ljava/lang/Object;\n'
        r'(?:\s*\.line \d+\n|\s*\n)*'
        r'    move-result-object p0\n'
        r'    :try_end_0\n'
        r'    \.catch Ljava/lang/Exception; \{:try_start_0 \.\. :try_end_0\} :catch_0\n'
        r'(?:\s*\.line \d+\n|\s*\n)*'
        r'    return-object p0\n'
        r'(?:\s*\.line \d+\n|\s*\n)*'
        r'    :catch_0\n'
        r'    move-exception p0\n'
        r'(?:\s*\.line \d+\n|\s*\n)*'
        r'    new-instance v2, Ljava/lang/StringBuilder;'
    )
    assert pat_try.search(ssrc), 'try/catch block in SemCameraCharacteristics.a not found'
    new_try = (
        '    :try_start_0\n'
        '    invoke-virtual {p0, p1}, Landroid/hardware/camera2/CameraCharacteristics;->get(Landroid/hardware/camera2/CameraCharacteristics$Key;)Ljava/lang/Object;\n\n'
        '    move-result-object v2\n'
        '    :try_end_0\n'
        '    .catch Ljava/lang/Exception; {:try_start_0 .. :try_end_0} :catch_0\n\n'
        '    if-nez v2, :cond_focal_ret\n\n'
        '    invoke-static {p0, p1}, Lcom/samsung/android/camera/core2/local/vendorkey/SemCameraCharacteristics;->fallbackFocal35mm(Landroid/hardware/camera2/CameraCharacteristics;Landroid/hardware/camera2/CameraCharacteristics$Key;)Ljava/lang/Object;\n\n'
        '    move-result-object v2\n\n'
        '    :cond_focal_ret\n'
        '    return-object v2\n\n'
        '    :catch_0\n'
        '    move-exception v3\n\n'
        '    invoke-static {p0, p1}, Lcom/samsung/android/camera/core2/local/vendorkey/SemCameraCharacteristics;->fallbackFocal35mm(Landroid/hardware/camera2/CameraCharacteristics;Landroid/hardware/camera2/CameraCharacteristics$Key;)Ljava/lang/Object;\n\n'
        '    move-result-object v2\n\n'
        '    if-eqz v2, :cond_focal_err\n\n'
        '    return-object v2\n\n'
        '    :cond_focal_err\n'
        '    move-object p0, v3\n\n'
        '    new-instance v2, Ljava/lang/StringBuilder;'
    )
    ssrc = pat_try.sub(new_try, ssrc, count=1)

    helper = f'''
    .method private static fallbackFocal35mm(Landroid/hardware/camera2/CameraCharacteristics;Landroid/hardware/camera2/CameraCharacteristics$Key;)Ljava/lang/Object;
        .locals 8

        const/4 v0, 0x0

        sget-object v1, Lcom/samsung/android/camera/core2/local/vendorkey/SemCameraCharacteristics;->{k_field}:Landroid/hardware/camera2/CameraCharacteristics$Key;

        if-eq p1, v1, :cond_is_focal

        sget-object v2, Lcom/samsung/android/camera/core2/local/vendorkey/SemCameraCharacteristics;->{l_field}:Landroid/hardware/camera2/CameraCharacteristics$Key;

        if-eq p1, v2, :cond_is_focal

        return-object v0

        :cond_is_focal
        sget-object v2, Landroid/hardware/camera2/CameraCharacteristics;->LENS_INFO_AVAILABLE_FOCAL_LENGTHS:Landroid/hardware/camera2/CameraCharacteristics$Key;

        invoke-virtual {{p0, v2}}, Landroid/hardware/camera2/CameraCharacteristics;->get(Landroid/hardware/camera2/CameraCharacteristics$Key;)Ljava/lang/Object;

        move-result-object v2

        check-cast v2, [F

        if-eqz v2, :cond_ret_null

        array-length v3, v2

        if-lez v3, :cond_ret_null

        const/4 v3, 0x0

        aget v2, v2, v3

        sget-object v3, Landroid/hardware/camera2/CameraCharacteristics;->SENSOR_INFO_PHYSICAL_SIZE:Landroid/hardware/camera2/CameraCharacteristics$Key;

        invoke-virtual {{p0, v3}}, Landroid/hardware/camera2/CameraCharacteristics;->get(Landroid/hardware/camera2/CameraCharacteristics$Key;)Ljava/lang/Object;

        move-result-object v3

        check-cast v3, Landroid/util/SizeF;

        if-eqz v3, :cond_ret_null

        invoke-virtual {{v3}}, Landroid/util/SizeF;->getWidth()F

        move-result v4

        invoke-virtual {{v3}}, Landroid/util/SizeF;->getHeight()F

        move-result v3

        float-to-double v4, v4

        float-to-double v6, v3

        invoke-static {{v4, v5, v6, v7}}, Ljava/lang/Math;->hypot(DD)D

        move-result-wide v4

        double-to-float v3, v4

        const/4 v4, 0x0

        cmpl-float v4, v3, v4

        if-lez v4, :cond_ret_null

        const v4, 0x422d1104

        mul-float/2addr v2, v4

        div-float/2addr v2, v3

        if-ne p1, v1, :cond_ret_float

        invoke-static {{v2}}, Ljava/lang/Math;->round(F)I

        move-result v2

        invoke-static {{v2}}, Ljava/lang/Integer;->valueOf(I)Ljava/lang/Integer;

        move-result-object v0

        return-object v0

        :cond_ret_float
        invoke-static {{v2}}, Ljava/lang/Float;->valueOf(F)Ljava/lang/Float;

        move-result-object v0

        :cond_ret_null
        return-object v0
    .end method
    '''
    ssrc = ssrc + helper
    scc.write_text(ssrc)
    print("Patched SemCameraCharacteristics.smali 35mm focal length fallback")
