DECODE_APK "system" "system/priv-app/SecSetupWizard_Global/SecSetupWizard_Global.apk"

EVAL "mkdir -p \"$APKTOOL_DIR/system/priv-app/SecSetupWizard_Global/SecSetupWizard_Global.apk/res/drawable-xxhdpi\""
EVAL "mkdir -p \"$APKTOOL_DIR/system/priv-app/SecSetupWizard_Global/SecSetupWizard_Global.apk/res/drawable-nodpi\""
EVAL "cp -a \"$MODPATH/SecSetupWizard_Global.apk/res/drawable-xxhdpi/sec_software_update_bg.webp\" \"$APKTOOL_DIR/system/priv-app/SecSetupWizard_Global/SecSetupWizard_Global.apk/res/drawable-xxhdpi/sec_software_update_bg.webp\""
EVAL "cp -a \"$MODPATH/SecSetupWizard_Global.apk/res/drawable-nodpi/monsterrom_logo.webp\" \"$APKTOOL_DIR/system/priv-app/SecSetupWizard_Global/SecSetupWizard_Global.apk/res/drawable-nodpi/monsterrom_logo.webp\""
