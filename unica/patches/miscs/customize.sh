CORE_RUNE_DEX="smali_classes6"
if [[ "$TARGET_CODENAME" == "t2s" || "$TARGET_CODENAME" == "o1s" ]]; then
    CORE_RUNE_DEX="smali_classes5"
else
    SET_PROP_IF_DIFF "vendor" "ro.oem_unlock_supported" "0"
fi

# Better device/model detection in CoreRune
SMALI_PATCH "system" "system/framework/framework.jar" \
    "$CORE_RUNE_DEX/com/samsung/android/rune/CoreRune.smali" "replace" \
    '<clinit>()V' \
    'ro.product.model' \
    'ro.product.vendor.model'
SMALI_PATCH "system" "system/framework/framework.jar" \
    "$CORE_RUNE_DEX/com/samsung/android/rune/CoreRune.smali" "replace" \
    '<clinit>()V' \
    'ro.product.device' \
    'ro.product.vendor.device'

# Better model detection in FreecessController
SMALI_PATCH "system" "system/framework/services.jar" \
    "smali/com/android/server/am/FreecessController.smali" "replace" \
    '<clinit>()V' \
    'ro.product.model' \
    'ro.product.vendor.model'

unset CORE_RUNE_DEX

if [[ "$TARGET_CODENAME" != "t2s" && "$TARGET_CODENAME" != "o1s" ]]; then
    # shellcheck disable=SC2016
    # Disable RescueParty
    SMALI_PATCH "system" "system/framework/services.jar" \
        "smali/com/android/server/RescueParty.smali" "return" \
        '-$$Nest$smisDisabled()Z' \
        'true'
    APPLY_PATCH "system" "system/framework/services.jar" \
        "$MODPATH/vendor_warning/services.jar/0001-Disable-vendor-mismatch-warning.patch"
fi

# Fix Quick Share (ShareLive) crash on boot when GMS Nearby OEM denies unsuspend()
if [ -f "$WORK_DIR/system/system/priv-app/ShareLive/ShareLive.apk" ]; then
    DECODE_APK "system" "system/priv-app/ShareLive/ShareLive.apk"
    ZZKZ_SMALI="$(find "$APKTOOL_DIR/system/priv-app/ShareLive/ShareLive.apk" -path "*/nearby_oem/zzkz.smali" | head -n 1)"
    if [ -n "$ZZKZ_SMALI" ] && ! grep -q "Ljava/lang/SecurityException;" "$ZZKZ_SMALI"; then
        sed -i '/\.catch Landroid\/os\/RemoteException; {:try_start_0 \.\. :try_end_0} :catch_0/a \    .catch Ljava/lang/SecurityException; {:try_start_0 .. :try_end_0} :catch_0' "$ZZKZ_SMALI"
    fi
fi

# Allow MonsterROM platform-signed system apps in AODService_v80 (lockscreen widgets) and HoneyBoard (clipboard)
CERT_PREFIX="aosp"
$ROM_IS_OFFICIAL && CERT_PREFIX="unica"
if [ -f "$SRC_DIR/security/${CERT_PREFIX}_platform.x509.pem" ]; then
    CERT_SIGNATURE="$(sed "/CERTIFICATE/d" "$SRC_DIR/security/${CERT_PREFIX}_platform.x509.pem" | tr -d "\n" | base64 -d | xxd -p -c 0)"

    if [ -f "$WORK_DIR/system/system/priv-app/AODService_v80/AODService_v80.apk" ]; then
        DECODE_APK "system" "system/priv-app/AODService_v80/AODService_v80.apk"
        AOD_YO6="$APKTOOL_DIR/system/priv-app/AODService_v80/AODService_v80.apk/smali_classes3/aod/jr6.smali"
        if [ -f "$AOD_YO6" ] && ! grep -q "$CERT_SIGNATURE" "$AOD_YO6"; then
            python3 - "$AOD_YO6" "$CERT_SIGNATURE" << 'PYEOF'
import pathlib, re, sys
p = pathlib.Path(sys.argv[1])
sig = sys.argv[2]
t = p.read_text()
pat = r'(:cond_5\s+:goto_1\s+add-int/lit8 v2, v2, 0x1)'
repl = f"""    :cond_5
    new-instance v4, Landroid/content/pm/Signature;

    const-string v5, "{sig}"

    invoke-direct {{v4, v5}}, Landroid/content/pm/Signature;-><init>(Ljava/lang/String;)V

    invoke-static {{v4, v3}}, Laod/xp3;->j(Ljava/lang/Object;Ljava/lang/Object;)Z

    move-result v4

    if-eqz v4, :goto_1

    goto :goto_2

    :goto_1
    add-int/lit8 v2, v2, 0x1"""
tn, n = re.subn(pat, repl, t, count=1)
assert n == 1, f'Expected pattern not found in {p}'
p.write_text(tn)
PYEOF
        fi
        unset AOD_YO6
    fi

    if [ -f "$WORK_DIR/system/system/app/HoneyBoard/HoneyBoard.apk" ]; then
        DECODE_APK "system" "system/app/HoneyBoard/HoneyBoard.apk"
        HB_BASE="$APKTOOL_DIR/system/app/HoneyBoard/HoneyBoard.apk"
        if [ -f "$HB_BASE/smali/f7/b.smali" ] && ! grep -q "$CERT_SIGNATURE" "$HB_BASE/smali/f7/b.smali"; then
            python3 - "$HB_BASE/smali/f7/b.smali" "$CERT_SIGNATURE" << 'PYEOF'
import pathlib, re, sys
p = pathlib.Path(sys.argv[1])
sig = sys.argv[2]
t = p.read_text()
pat = r'    if-eqz v3, :cond_1\s+sget-object p0, Lf7/b;->a:Lf11/d;'
repl = f"""    if-nez v3, :cond_valid

    new-instance v4, Landroid/content/pm/Signature;

    const-string v3, "{sig}"

    invoke-direct {{v4, v3}}, Landroid/content/pm/Signature;-><init>(Ljava/lang/String;)V

    aget-object v3, p0, v2

    invoke-virtual {{v4, v3}}, Landroid/content/pm/Signature;->equals(Ljava/lang/Object;)Z

    move-result v3

    if-eqz v3, :cond_1

    :cond_valid
    sget-object p0, Lf7/b;->a:Lf11/d;"""
tn, n = re.subn(pat, repl, t, count=1)
assert n == 1, f'Expected pattern not found in {p}'
p.write_text(tn)
PYEOF
        elif [ -f "$HB_BASE/smali/j/b.smali" ] && ! grep -q "$CERT_SIGNATURE" "$HB_BASE/smali/j/b.smali"; then
            python3 - "$HB_BASE/smali/j/b.smali" "$CERT_SIGNATURE" << 'PYEOF'
import pathlib, re, sys
p = pathlib.Path(sys.argv[1])
sig = sys.argv[2]
t = p.read_text()
pat = r'    if-eqz v3, :cond_1\s+sget-object p0, Lj/b;->a:Ltz0/d;'
repl = f"""    if-nez v3, :cond_valid

    new-instance v4, Landroid/content/pm/Signature;

    const-string v3, "{sig}"

    invoke-direct {{v4, v3}}, Landroid/content/pm/Signature;-><init>(Ljava/lang/String;)V

    aget-object v3, p0, v2

    invoke-virtual {{v4, v3}}, Landroid/content/pm/Signature;->equals(Ljava/lang/Object;)Z

    move-result v3

    if-eqz v3, :cond_1

    :cond_valid
    sget-object p0, Lj/b;->a:Ltz0/d;"""
tn, n = re.subn(pat, repl, t, count=1)
assert n == 1, f'Expected pattern not found in {p}'
p.write_text(tn)
PYEOF
        fi
        if [ -f "$HB_BASE/smali_classes3/o70/b.smali" ] && ! grep -q "$CERT_SIGNATURE" "$HB_BASE/smali_classes3/o70/b.smali"; then
            python3 - "$HB_BASE/smali_classes3/o70/b.smali" "$CERT_SIGNATURE" << 'PYEOF'
import pathlib, re, sys
p = pathlib.Path(sys.argv[1])
sig = sys.argv[2]
t = p.read_text()
pat = r'    if-eqz v2, :cond_1\s+sget-object p1, Lo70/b;->b:Lzm/b;'
repl = f"""    if-nez v2, :cond_valid

    new-instance v3, Landroid/content/pm/Signature;

    const-string v2, "{sig}"

    invoke-direct {{v3, v2}}, Landroid/content/pm/Signature;-><init>(Ljava/lang/String;)V

    aget-object v2, p1, v1

    invoke-virtual {{v3, v2}}, Landroid/content/pm/Signature;->equals(Ljava/lang/Object;)Z

    move-result v2

    if-eqz v2, :cond_1

    :cond_valid
    sget-object p1, Lo70/b;->b:Lzm/b;"""
tn, n = re.subn(pat, repl, t, count=1)
assert n == 1, f'Expected pattern not found in {p}'
p.write_text(tn)
PYEOF
        fi
        unset HB_BASE
    fi

    unset CERT_SIGNATURE
fi
unset CERT_PREFIX
