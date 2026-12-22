import re, sys
from pathlib import Path

cam_dir = Path(sys.argv[1])

task_anchor = """    invoke-virtual {p0, v1}, Ljava/util/ArrayList;->forEach(Ljava/util/function/Consumer;)V

    new-instance p0, Ljava/lang/StringBuilder;

    const-string v1, "getSolutionIndexList : taskList = "
"""
drop_loops = "".join(
    f"""    const/16 v1, {hex(idx)}

    invoke-static {{v1}}, Ljava/lang/Integer;->valueOf(I)Ljava/lang/Integer;

    move-result-object v1

    :goto_monsterrom_drop_{idx}
    invoke-virtual {{v0, v1}}, Ljava/util/ArrayList;->remove(Ljava/lang/Object;)Z

    move-result v2

    if-nez v2, :goto_monsterrom_drop_{idx}

"""
    for idx in (1, 2, 20, 30, 32, 34, 35, 36, 37)
)
task_insert = f"""    invoke-virtual {{p0, v1}}, Ljava/util/ArrayList;->forEach(Ljava/util/function/Consumer;)V

{drop_loops}    const/4 v1, 0x0

    invoke-static {{v1}}, Ljava/lang/Integer;->valueOf(I)Ljava/lang/Integer;

    move-result-object v2

    invoke-virtual {{v0, v2}}, Ljava/util/ArrayList;->indexOf(Ljava/lang/Object;)I

    move-result v3

    if-ltz v3, :cond_monsterrom_dewarp

    const/16 v1, 0x10

    invoke-static {{v1}}, Ljava/lang/Integer;->valueOf(I)Ljava/lang/Integer;

    move-result-object v1

    invoke-virtual {{v0, v3, v1}}, Ljava/util/ArrayList;->set(ILjava/lang/Object;)Ljava/lang/Object;

    :cond_monsterrom_dewarp
    new-instance p0, Ljava/lang/StringBuilder;

    const-string v1, "getSolutionIndexList : taskList = "
"""
task_files = [p for p in cam_dir.glob("smali*/*/d.smali") if "getSolutionIndexList : taskList = " in p.read_text()]
assert len(task_files) == 1, f"expected one document-scan task list, found {task_files}"
task_src = task_files[0].read_text()
if ":goto_monsterrom_drop_35" not in task_src:
    assert task_src.count(task_anchor) == 1, "document-scan task-list anchor not unique"
    task_files[0].write_text(task_src.replace(task_anchor, task_insert, 1))
    print(f"Patched {task_files[0].name} document-scan task list")

rectify_enum_file = cam_dir / "smali/com/sec/android/app/camera/scanner/multi/interfaces/f.smali"
assert rectify_enum_file.exists(), f"missing {rectify_enum_file}"
rectify_enum_src = rectify_enum_file.read_text()
rectify_enum_anchor = """    const/4 v8, 0x0

    filled-new-array {v9}, [I

    move-result-object v9

    const-string v4, "RECTIFY"
"""
rectify_enum_insert = """    const/4 v8, 0x0

    const/16 v9, 0x10

    filled-new-array {v9}, [I

    move-result-object v9

    const-string v4, "RECTIFY"
"""
if rectify_enum_insert not in rectify_enum_src:
    assert rectify_enum_src.count(rectify_enum_anchor) == 1, "RECTIFY enum anchor not unique"
    rectify_enum_file.write_text(rectify_enum_src.replace(rectify_enum_anchor, rectify_enum_insert, 1))
    print(f"Patched {rectify_enum_file.name} RECTIFY task index (0 -> 0x10)")

filter_none_anchor = """    iget-object v7, v1, Lmg/h;->e:Landroid/graphics/Bitmap;

    iget-object v8, v1, Lmg/h;->d:Ljava/lang/String;

    invoke-static {v3, v7, v2, v8}, Log/c;->k(Landroid/content/Context;Landroid/graphics/Bitmap;Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;
"""
filter_none_insert = """    iget-object v7, v1, Lmg/h;->e:Landroid/graphics/Bitmap;

    iget-object v8, v1, Lmg/h;->d:Ljava/lang/String;

    if-eqz v7, :cond_monsterrom_fallback_filter_none

    if-nez v8, :cond_monsterrom_save_filter_none

    :cond_monsterrom_fallback_filter_none
    iget-object v9, v1, Lmg/h;->g:Lcom/sec/android/app/camera/scanner/multi/interfaces/a;

    invoke-virtual {v4, v9}, Lgg/c;->g(Lcom/sec/android/app/camera/scanner/multi/interfaces/a;)Lfg/k;

    move-result-object v9

    if-eqz v9, :cond_monsterrom_try_cropped

    iget-object v10, v9, Lfg/k;->b:Ljava/lang/String;

    if-nez v10, :cond_monsterrom_load_fallback

    :cond_monsterrom_try_cropped
    sget-object v9, Lcom/sec/android/app/camera/scanner/multi/interfaces/a;->ORIGINAL_CROPPED:Lcom/sec/android/app/camera/scanner/multi/interfaces/a;

    iget-object v10, v1, Lmg/h;->g:Lcom/sec/android/app/camera/scanner/multi/interfaces/a;

    invoke-virtual {v10}, Lcom/sec/android/app/camera/scanner/multi/interfaces/a;->b()Z

    move-result v10

    if-eqz v10, :cond_monsterrom_get_cropped

    sget-object v9, Lcom/sec/android/app/camera/scanner/multi/interfaces/a;->DRAFT_VIEW_ORIGINAL:Lcom/sec/android/app/camera/scanner/multi/interfaces/a;

    :cond_monsterrom_get_cropped
    invoke-virtual {v4, v9}, Lgg/c;->g(Lcom/sec/android/app/camera/scanner/multi/interfaces/a;)Lfg/k;

    move-result-object v9

    if-eqz v9, :cond_monsterrom_skip_filter_none

    iget-object v10, v9, Lfg/k;->b:Ljava/lang/String;

    if-eqz v10, :cond_monsterrom_skip_filter_none

    :cond_monsterrom_load_fallback
    move-object v8, v10

    if-nez v7, :cond_monsterrom_save_filter_none

    const/4 v9, 0x0

    const/high16 v10, 0x3f800000    # 1.0f

    invoke-static {v9, v8, v10}, Log/a;->c(ILjava/lang/String;F)Landroid/graphics/Bitmap;

    move-result-object v7

    if-nez v7, :cond_monsterrom_save_filter_none

    :cond_monsterrom_skip_filter_none
    goto :goto_b

    :cond_monsterrom_save_filter_none
    invoke-static {v3, v7, v2, v8}, Log/c;->k(Landroid/content/Context;Landroid/graphics/Bitmap;Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;
"""
filter_none_files = [p for p in cam_dir.glob("smali*/*/h.smali") if "handleScanResultWithoutFilter check size: " in p.read_text()]
assert len(filter_none_files) == 1, f"expected one scan-result handler, found {filter_none_files}"
filter_none_src = filter_none_files[0].read_text()
if ":cond_monsterrom_fallback_filter_none" not in filter_none_src:
    assert filter_none_src.count(filter_none_anchor) == 1, "filter-none fallback anchor not unique"
    filter_none_files[0].write_text(filter_none_src.replace(filter_none_anchor, filter_none_insert, 1))
    print(f"Patched {filter_none_files[0].name} filter-none fallback")

scan_task_anchor = """    invoke-virtual {v3, v1}, Lgg/c;->g(Lcom/sec/android/app/camera/scanner/multi/interfaces/a;)Lfg/k;

    move-result-object v1

    invoke-static {v1}, Ljava/util/Objects;->requireNonNull(Ljava/lang/Object;)Ljava/lang/Object;

    iget-object v1, v1, Lfg/k;->b:Ljava/lang/String;

    goto :goto_0
"""
scan_task_insert = """    invoke-virtual {v3, v1}, Lgg/c;->g(Lcom/sec/android/app/camera/scanner/multi/interfaces/a;)Lfg/k;

    move-result-object v1

    if-eqz v1, :cond_monsterrom_fallback_src

    iget-object v1, v1, Lfg/k;->b:Ljava/lang/String;

    if-nez v1, :cond_monsterrom_have_src

    :cond_monsterrom_fallback_src
    iget-object v1, v0, Lmg/i;->d:Ljava/lang/String;

    :cond_monsterrom_have_src
    goto :goto_0
"""
scan_task_files = [p for p in cam_dir.glob("smali*/*/i.smali") if "processScanImage : originalBitmap is null, return." in p.read_text()]
assert len(scan_task_files) == 1, f"expected one ScanTask, found {scan_task_files}"
scan_task_src = scan_task_files[0].read_text()
if ":cond_monsterrom_fallback_src" not in scan_task_src:
    assert scan_task_src.count(scan_task_anchor) == 1, "ScanTask filter-none anchor not unique"
    scan_task_src = scan_task_src.replace(scan_task_anchor, scan_task_insert, 1)
    scan_task_files[0].write_text(scan_task_src)
    print(f"Patched {scan_task_files[0].name} ScanTask filter-none fallback")

filter_null_anchor = """    if-nez v9, :cond_1a

    const-string v0, "processScanImage : modifiedBitmap is null, return."
"""
filter_null_insert = """    if-nez v9, :cond_1a

    iget-object v0, v2, Lmg/i;->f:Lcom/sec/android/app/camera/scanner/multi/interfaces/e;

    invoke-interface {v0}, Lcom/sec/android/app/camera/scanner/multi/interfaces/e;->a()Lcom/sec/android/app/camera/scanner/multi/interfaces/f;

    move-result-object v0

    invoke-virtual {v0}, Lcom/sec/android/app/camera/scanner/multi/interfaces/f;->e()Z

    move-result v0

    if-eqz v0, :cond_monsterrom_null_bitmap

    goto :cond_monsterrom_reload_bitmap

    :cond_monsterrom_reload_bitmap
    sget-object v0, Lcom/sec/android/app/camera/scanner/multi/interfaces/a;->ORIGINAL_FILTER_NONE:Lcom/sec/android/app/camera/scanner/multi/interfaces/a;

    iget-object v3, v2, Lmg/i;->g:Lcom/sec/android/app/camera/scanner/multi/interfaces/a;

    invoke-virtual {v3}, Lcom/sec/android/app/camera/scanner/multi/interfaces/a;->b()Z

    move-result v3

    if-eqz v3, :cond_monsterrom_get_filter_none

    sget-object v0, Lcom/sec/android/app/camera/scanner/multi/interfaces/a;->DRAFT_FILTER_NONE:Lcom/sec/android/app/camera/scanner/multi/interfaces/a;

    :cond_monsterrom_get_filter_none
    iget-object v3, v2, Lmg/i;->m:Lgg/c;

    invoke-virtual {v3, v0}, Lgg/c;->g(Lcom/sec/android/app/camera/scanner/multi/interfaces/a;)Lfg/k;

    move-result-object v0

    if-eqz v0, :cond_monsterrom_use_d

    iget-object v0, v0, Lfg/k;->b:Ljava/lang/String;

    if-nez v0, :cond_monsterrom_decode_bitmap

    :cond_monsterrom_use_d
    iget-object v0, v2, Lmg/i;->d:Ljava/lang/String;

    :cond_monsterrom_decode_bitmap
    if-eqz v0, :cond_monsterrom_null_bitmap

    iget v3, v2, Lmg/i;->e:I

    const/high16 v4, 0x3f800000    # 1.0f

    invoke-static {v3, v0, v4}, Log/a;->c(ILjava/lang/String;F)Landroid/graphics/Bitmap;

    move-result-object v9

    if-eqz v9, :cond_monsterrom_null_bitmap

    goto :cond_1a

    :cond_monsterrom_null_bitmap
    const-string v0, "processScanImage : modifiedBitmap is null, return."
"""
if ":cond_monsterrom_null_bitmap" not in scan_task_src:
    assert scan_task_src.count(filter_null_anchor) == 1, "ScanTask filter-null anchor not unique"
    scan_task_files[0].write_text(scan_task_src.replace(filter_null_anchor, filter_null_insert, 1))
    print(f"Patched {scan_task_files[0].name} filter-null fallback")

copy_files = [p for p in cam_dir.rglob("*.smali") if "requestSingleScan SingleRectifyProcessor is null" in p.read_text()]
assert len(copy_files) == 1, f"expected one requestSingleScan runnable, found {copy_files}"
copy_src = copy_files[0].read_text()
if "requestSingleScan result bitmap is null" not in copy_src:
    copy_pat = re.compile(
        r'    monitor-exit p0\n'
        r'    :try_end_2\n'
        r'    \.catchall \{:try_start_2 \.\. :try_end_2\} :catchall_1\n\n'
        r'    invoke-virtual \{v1\}, Landroid/graphics/Bitmap;->isRecycled\(\)Z\n\n'
        r'    move-result p0\n\n'
        r'    if-nez p0, :(cond_\w+)\n\n'
        r'    invoke-virtual \{v1\}, Landroid/graphics/Bitmap;->recycle\(\)V\n\n'
        r'    :\1\n'
        r'    iget-object p0, v0, L[^;]+;->a:Landroid/graphics/Bitmap;\n\n'
        r'    sget-object v1, Landroid/graphics/Bitmap\$Config;->ARGB_8888:Landroid/graphics/Bitmap\$Config;\n\n'
        r'    invoke-virtual \{p0, v1, v6\}, Landroid/graphics/Bitmap;->copy\(Landroid/graphics/Bitmap\$Config;Z\)Landroid/graphics/Bitmap;\n\n'
        r'    move-result-object p0'
    )
    m_copy = copy_pat.search(copy_src)
    assert m_copy, "requestSingleScan Bitmap.copy anchor not found"
    cond_lbl = m_copy.group(1)
    copy_insert = (
        '    monitor-exit p0\n'
        '    :try_end_2\n'
        '    .catchall {:try_start_2 .. :try_end_2} :catchall_1\n\n'
        '    if-nez v2, :cond_monsterrom_scan\n\n'
        '    const-string p0, "ScanManager"\n\n'
        '    const-string v2, "requestSingleScan result bitmap is null"\n\n'
        '    invoke-static {p0, v2}, Landroid/util/Log;->e(Ljava/lang/String;Ljava/lang/String;)I\n\n'
        '    move-object v2, v1\n\n'
        '    :cond_monsterrom_scan\n'
        f'    if-eq v2, v1, :{cond_lbl}\n\n'
        '    invoke-virtual {v1}, Landroid/graphics/Bitmap;->isRecycled()Z\n\n'
        '    move-result p0\n\n'
        f'    if-nez p0, :{cond_lbl}\n\n'
        '    invoke-virtual {v1}, Landroid/graphics/Bitmap;->recycle()V\n\n'
        f'    :{cond_lbl}\n'
        '    sget-object v1, Landroid/graphics/Bitmap$Config;->ARGB_8888:Landroid/graphics/Bitmap$Config;\n\n'
        '    invoke-virtual {v2, v1, v6}, Landroid/graphics/Bitmap;->copy(Landroid/graphics/Bitmap$Config;Z)Landroid/graphics/Bitmap;\n\n'
        '    move-result-object p0'
    )
    copy_files[0].write_text(copy_src[:m_copy.start()] + copy_insert + copy_src[m_copy.end():])
    print(f"Patched {copy_files[0].name} requestSingleScan null bitmap")

g_files = [p for p in cam_dir.glob("smali*/gg/g.smali") if "Lcom/sec/android/app/camera/scanner/multi/interfaces/f;" in p.read_text()]
assert len(g_files) == 1, f"expected one gg/g.smali, found {g_files}"
g_src = g_files[0].read_text()
g_anchor = (
    "    invoke-virtual {p0, v0}, Lgg/g;->k(Ljava/lang/String;)Lgg/c;\n\n"
    "    move-result-object v4\n\n"
    "    if-eqz v4, :cond_3\n\n"
    "    iget-object v4, v4, Lgg/c;->m:Ljava/util/EnumMap;"
)
g_insert = (
    "    invoke-virtual {p0, v0}, Lgg/g;->k(Ljava/lang/String;)Lgg/c;\n\n"
    "    move-result-object v4\n\n"
    "    if-eqz v4, :cond_3\n\n"
    "    if-eqz v3, :cond_3\n\n"
    "    iget-object v4, v4, Lgg/c;->m:Ljava/util/EnumMap;"
)
if "    if-eqz v3, :cond_3" not in g_src:
    assert g_src.count(g_anchor) == 1, "gg/g.smali null-guard anchor not unique"
    g_files[0].write_text(g_src.replace(g_anchor, g_insert, 1))
    print("Patched gg/g.smali null-guard")

r_files = [p for p in cam_dir.glob("smali*/com/samsung/vcore/sum/core/channel/r.smali") if "updateSingleScanResult E : " in p.read_text()]
assert len(r_files) == 1, f"expected one channel/r.smali, found {r_files}"
r_src = r_files[0].read_text()
r_anchor = (
    "    if-nez v12, :cond_0\n\n"
    "    goto :goto_1\n\n"
    "    :cond_0\n"
    "    invoke-virtual {v10}, Lcom/sec/android/app/camera/scanner/multi/interfaces/f;->g()Z"
)
r_insert = (
    "    if-nez v12, :cond_0\n\n"
    "    goto :goto_1\n\n"
    "    :cond_0\n"
    "    if-eqz v10, :cond_3\n\n"
    "    invoke-virtual {v10}, Lcom/sec/android/app/camera/scanner/multi/interfaces/f;->g()Z"
)
if "    if-eqz v10, :cond_3" not in r_src:
    assert r_src.count(r_anchor) == 1, "channel/r.smali null-guard anchor not unique"
    r_files[0].write_text(r_src.replace(r_anchor, r_insert, 1))
    print("Patched channel/r.smali null-guard")
