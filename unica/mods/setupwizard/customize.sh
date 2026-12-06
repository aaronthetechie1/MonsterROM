SKIPUNZIP=1

SETUP_PATCH_DIR="$MODPATH/patches/system/priv-app/SecSetupWizard_Global/SecSetupWizard_Global.apk"
SETUP_APK_DIR="$APKTOOL_DIR/system/priv-app/SecSetupWizard_Global/SecSetupWizard_Global.apk"

APPLY_PATCH "system" "system/priv-app/SecSetupWizard_Global/SecSetupWizard_Global.apk" \
    "$SETUP_PATCH_DIR/0001-Identify-MonsterROM_NEXT-in-the-beta-setup-wizard.patch"
APPLY_PATCH "system" "system/priv-app/SecSetupWizard_Global/SecSetupWizard_Global.apk" \
    "$SETUP_PATCH_DIR/0002-Show-the-MonsterROM-notice-in-the-beta-setup-flow.patch"

SETUP_DEVICE_NAME="${TARGET_NAME%% (*}"
SETUP_ROM_VERSION="${VERSION_MAJOR}.${VERSION_MINOR}.${VERSION_PATCH}"

for f in "$SETUP_APK_DIR"/res/values*/strings.xml; do
    [ -f "$f" ] || continue
    sed -i \
        -e "s|@TARGET_NAME@|$SETUP_DEVICE_NAME|g" \
        -e "s|@ROM_VERSION@|$SETUP_ROM_VERSION|g" \
        "$f"
done
unset f SETUP_DEVICE_NAME SETUP_ROM_VERSION SETUP_PATCH_DIR SETUP_APK_DIR
