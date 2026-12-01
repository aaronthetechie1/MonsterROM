DECODE_APK "system" "system/priv-app/SecSetupWizard_Global/SecSetupWizard_Global.apk"

EVAL "mkdir -p \"$APKTOOL_DIR/system/priv-app/SecSetupWizard_Global/SecSetupWizard_Global.apk/res/drawable-xxhdpi\""
EVAL "cp -a \"$MODPATH/SecSetupWizard_Global.apk/res/drawable-xxhdpi/suw_img_tips.webp\" \"$APKTOOL_DIR/system/priv-app/SecSetupWizard_Global/SecSetupWizard_Global.apk/res/drawable-xxhdpi/suw_img_tips.webp\""
