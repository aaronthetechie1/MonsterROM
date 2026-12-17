DECODE_APK "system" "system/priv-app/SecSettings/SecSettings.apk"

LOG_STEP_IN "- Adding MonsterROM Settings"

# Dynamically patch SecSettings
# - Add missing/non-xml files in place
# - Patch existing files
#   - Use the first line of the file to tell sed how to apply the rest of the content
#   - Exception made for files under *res/values* where the "resources" tag gets nuked
while IFS= read -r f; do
    f="${f//$MODPATH\/SecSettings.apk\//}"

    if [ ! -f "$APKTOOL_DIR/system/priv-app/SecSettings/SecSettings.apk/$f" ] || \
            [[ "$f" != *".xml" ]]; then
        LOG "- Adding \"$f\" to /system/system/priv-app/SecSettings.apk"
        EVAL "mkdir -p \"$(dirname "$APKTOOL_DIR/system/priv-app/SecSettings/SecSettings.apk/$f")\""
        EVAL "cp -a \"$MODPATH/SecSettings.apk/${f//\$/\\$}\" \"$APKTOOL_DIR/system/priv-app/SecSettings/SecSettings.apk/${f//\$/\\$}\""
    else
        LOG "- Patching \"$f\" in /system/system/priv-app/SecSettings.apk"
        if [[ "$f" == *"res/values"* ]]; then
            PATCH_INST="/<\/resources>/i"
            CONTENT="$(sed -e "/?xml/d" -e "/resources>/d" "$MODPATH/SecSettings.apk/$f")"
        else
            PATCH_INST="$(head -n 1 "$MODPATH/SecSettings.apk/$f")"
            CONTENT="$(tail -n +2 "$MODPATH/SecSettings.apk/$f")"
        fi
        CONTENT="$(sed -e "s/\"/\\\\\"/g" -e "s/\\$/\\\\$/g" -e "s/ /\\\ /g" -e 's/\\n/\\\\n/g' <<< "$CONTENT")"
        CONTENT="$(sed -E ':a;N;$!ba;s/\r{0,1}\n/\\n/g' <<< "$CONTENT")"
        EVAL "sed -i \"$PATCH_INST $CONTENT\" \"$APKTOOL_DIR/system/priv-app/SecSettings/SecSettings.apk/$f\""
    fi
done < <(find "$MODPATH/SecSettings.apk" -type f)

# Force battery health & cycle count info available in Settings regardless of IC auth / floating feature
python3 - "$APKTOOL_DIR/system/priv-app/SecSettings/SecSettings.apk" << 'BSOH_EOF'
import re, sys
from pathlib import Path

sec_dir = Path(sys.argv[1])
matches = list(sec_dir.glob("smali*/com/samsung/android/settings/deviceinfo/batteryinfo/BatteryInfoUtils.smali"))
assert len(matches) == 1, f"expected one BatteryInfoUtils.smali, found {matches}"
src = matches[0].read_text()
pat = re.compile(
    r'(\.method public static getBatteryRegulatoryStatus\(Landroid/content/Context;\)Lcom/samsung/android/settings/deviceinfo/batteryinfo/BatteryInfoUtils\$RegulatoryStatus;\n)(.*?)(\.end method)',
    re.S,
)
rep = (
    r'\1    .locals 0\n\n'
    r'    sget-object p0, Lcom/samsung/android/settings/deviceinfo/batteryinfo/BatteryInfoUtils$RegulatoryStatus;->AVAILABLE:Lcom/samsung/android/settings/deviceinfo/batteryinfo/BatteryInfoUtils$RegulatoryStatus;\n\n'
    r'    return-object p0\n'
    r'\3'
)
assert pat.search(src), "getBatteryRegulatoryStatus method not found in BatteryInfoUtils.smali"
matches[0].write_text(pat.sub(rep, src, count=1))
print(f"Patched {matches[0].name} getBatteryRegulatoryStatus in settings/customize.sh")
BSOH_EOF

# Expose the renderer toggle on devices that do not default to Vulkan.
if [[ "$(GET_PROP "ro.hwui.use_vulkan")" != "true" ]]; then
    SET_PROP "system" "persist.sys.unica.vulkan" "false"
fi

unset PATCH_INST CONTENT

LOG_STEP_OUT
