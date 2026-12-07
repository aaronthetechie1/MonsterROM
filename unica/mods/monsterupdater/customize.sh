# shellcheck disable=SC2034
SKIPUNZIP=1

ADD_TO_WORK_DIR "$MODPATH" "system" "." 0 0 755 "u:object_r:system_file:s0"

LOG_STEP_IN "- Patching SecSettings to use MonsterUpdater"
DECODE_APK "system" "system/priv-app/SecSettings/SecSettings.apk"

FTP="
system/priv-app/SecSettings/SecSettings.apk/res/xml/sec_top_level_settings.xml
system/priv-app/SecSettings/SecSettings.apk/smali/com/android/settings/Settings\$FOTASuggestionActivity.smali
system/priv-app/SecSettings/SecSettings.apk/smali_classes3/com/samsung/android/settings/homepage/TopLevelSoftwareUpdatePreferenceController.smali
system/priv-app/SecSettings/SecSettings.apk/smali_classes4/com/android/settings/Settings\$SoftwareUpdateSettingActivity.smali
system/priv-app/SecSettings/SecSettings.apk/smali_classes4/com/samsung/android/settings/softwareupdate/SoftwareUpdateUtils.smali
system/priv-app/SecSettings/SecSettings.apk/smali_classes4/com/samsung/android/settings/softwareupdate/SoftwareUpdateVariant.smali
"

for f in $FTP; do
    if [ -f "$APKTOOL_DIR/$f" ]; then
        sed -i "s/com\.idm\.fotaagent\.enabler\.ui\.userinit\.UserInitEntryActivity/com.monsterrom.updater.ui.MainActivity/g" "$APKTOOL_DIR/$f"
        sed -i "s/com\.wssyncmldm\.UserInitEntryActivity/com.monsterrom.updater.SOFTWARE_UPDATE_SETTINGS/g" "$APKTOOL_DIR/$f"
        sed -i "s/com\.wssyncmldm\.LastUpdateActivity/com.monsterrom.updater.ui.MainActivity/g" "$APKTOOL_DIR/$f"
        sed -i "s/com\.wssyncmldm\.SOFTWARE_UPDATE_SETTINGS/com.monsterrom.updater.SOFTWARE_UPDATE_SETTINGS/g" "$APKTOOL_DIR/$f"
        sed -i "s/com\.samsung\.settings\.SOFTWARE_UPDATE_SETTINGS/com.monsterrom.updater.SOFTWARE_UPDATE_SETTINGS/g" "$APKTOOL_DIR/$f"
        sed -i "s/com\.wssyncmldm/com.monsterrom.updater/g" "$APKTOOL_DIR/$f"
    fi
done

# Rename Software update -> ROM update in SecSettings
python3 - "$APKTOOL_DIR/system/priv-app/SecSettings/SecSettings.apk/res" <<'PYEOF'
import pathlib, re, sys

res_dir = pathlib.Path(sys.argv[1])
translations = {
    "values": "ROM update",
    "values-de": "ROM-Update",
    "values-fr": "Mise à jour ROM",
    "values-fr-rCA": "Mise à jour ROM",
    "values-es": "Actualización de ROM",
    "values-es-rUS": "Actualización de ROM",
    "values-it": "Aggiornamento ROM",
    "values-pt": "Atualização da ROM",
    "values-pt-rPT": "Atualização da ROM",
    "values-nl": "ROM-update",
    "values-pl": "Aktualizacja ROM",
    "values-ru": "Обновление ROM",
    "values-uk": "Оновлення ROM",
    "values-tr": "ROM güncellemesi",
    "values-cs": "Aktualizace ROM",
    "values-ro": "Actualizare ROM",
    "values-hu": "ROM-frissítés",
    "values-sv": "ROM-uppdatering",
    "values-da": "ROM-opdatering",
    "values-nb": "ROM-oppdatering",
    "values-fi": "ROM-päivitys",
    "values-el": "Ενημέρωση ROM",
    "values-ar": "تحديث ROM",
    "values-ja": "ROMアップデート",
    "values-ko": "ROM 업데이트",
    "values-zh-rCN": "ROM 更新",
    "values-zh-rTW": "ROM 更新",
    "values-zh-rHK": "ROM 更新",
}

for p in res_dir.glob("values*/strings.xml"):
    txt = p.read_text(encoding="utf-8", errors="ignore")
    if 'name="sec_software_update_title"' not in txt:
        continue
    title = translations.get(p.parent.name, "ROM update")
    new_txt = re.sub(
        r'(<string name="sec_software_update_title">)[^<]*(</string>)',
        rf'\g<1>{title}\g<2>',
        txt,
    )
    if new_txt != txt:
        p.write_text(new_txt, encoding="utf-8")
PYEOF

LOG_STEP_OUT
