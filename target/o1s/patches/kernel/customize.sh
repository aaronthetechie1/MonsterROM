LOG "- Installing the One UI 9.5 kernel"

if [ ! -f "$MODPATH/Image.gz" ]; then
    ABORT "Missing o1s kernel Image.gz. Build it first via target/o1s/patches/kernel/source/rebuild.sh"
fi

mkdir -p "$TMP_DIR"
KERNEL_DIR="$(mktemp -d "$TMP_DIR/floppy.XXXXXXXX")" || ABORT
EVAL "unpack_bootimg --boot_img "$WORK_DIR/kernel/boot.img" --out "$KERNEL_DIR" --format mkbootimg -0 > "$KERNEL_DIR/args"" || ABORT
EVAL "gzip -dc "$MODPATH/Image.gz" > "$KERNEL_DIR/kernel"" || ABORT
EVAL "xargs -0 -a "$KERNEL_DIR/args" mkbootimg --output "$KERNEL_DIR/boot.img"" || ABORT
EVAL "mv "$KERNEL_DIR/boot.img" "$WORK_DIR/kernel/boot.img"" || ABORT
EVAL "rm -rf "$KERNEL_DIR""

unset KERNEL_DIR

if [ -f "$MODPATH/dtbo.img" ]; then
    LOG "- Updating dtbo.img"
    cp -f "$MODPATH/dtbo.img" "$WORK_DIR/kernel/dtbo.img" || ABORT
fi

if [ -f "$WORK_DIR/kernel/vendor_boot.img" ] && [ -d "$MODPATH/vendor/lib/modules" ]; then
    LOG "- Updating vendor_boot.img ramdisk modules and dtb"
    VB_DIR="$(mktemp -d "$TMP_DIR/vboot.XXXXXXXX")" || ABORT
    mkdir -p "$VB_DIR/rd"
    EVAL "unpack_bootimg --boot_img "$WORK_DIR/kernel/vendor_boot.img" --out "$VB_DIR" --format mkbootimg -0 > "$VB_DIR/args"" || ABORT
    (cd "$VB_DIR/rd" && gzip -dc ../vendor_ramdisk | cpio -idmu 2>/dev/null) || ABORT
    if [ -f "$MODPATH/dtb.img" ]; then
        cp -f "$MODPATH/dtb.img" "$VB_DIR/dtb" || ABORT
    fi
    rm -f "$VB_DIR/rd/lib/modules/"*.ko
    cp -a "$MODPATH/vendor/lib/modules/"*.ko "$VB_DIR/rd/lib/modules/" || ABORT
    if [ -f "$MODPATH/modules.load" ]; then
        cp -f "$MODPATH/modules.load" "$VB_DIR/rd/lib/modules/modules.load" || ABORT
    fi
    mkdir -p "$VB_DIR/dep/lib/modules/5.10.275"
    cp -a "$MODPATH/vendor/lib/modules/"*.ko "$VB_DIR/dep/lib/modules/5.10.275/" || ABORT
    /usr/sbin/depmod -b "$VB_DIR/dep" 5.10.275 || ABORT
    sed 's|\([^: ]*\.ko\)|/lib/modules/\1|g' "$VB_DIR/dep/lib/modules/5.10.275/modules.dep" > "$VB_DIR/rd/lib/modules/modules.dep" || ABORT
    cp -f "$VB_DIR/dep/lib/modules/5.10.275/modules.alias" "$VB_DIR/rd/lib/modules/modules.alias" || ABORT
    cp -f "$VB_DIR/dep/lib/modules/5.10.275/modules.softdep" "$VB_DIR/rd/lib/modules/modules.softdep" || ABORT
    if [ -d "$WORK_DIR/vendor/lib/modules" ]; then
        sed 's|\([^: ]*\.ko\)|/vendor/lib/modules/\1|g' "$VB_DIR/dep/lib/modules/5.10.275/modules.dep" > "$WORK_DIR/vendor/lib/modules/modules.dep" || ABORT
        cp -f "$VB_DIR/dep/lib/modules/5.10.275/modules.alias" "$WORK_DIR/vendor/lib/modules/modules.alias" || ABORT
        cp -f "$VB_DIR/dep/lib/modules/5.10.275/modules.softdep" "$WORK_DIR/vendor/lib/modules/modules.softdep" || ABORT
    fi
    (cd "$VB_DIR/rd" && find . | sort | cpio -o -H newc --quiet | gzip -9 > ../vendor_ramdisk) || ABORT
    EVAL "xargs -0 -a "$VB_DIR/args" mkbootimg --vendor_boot "$VB_DIR/vendor_boot.img"" || ABORT
    EVAL "mv "$VB_DIR/vendor_boot.img" "$WORK_DIR/kernel/vendor_boot.img"" || ABORT
    EVAL "rm -rf "$VB_DIR""
    unset VB_DIR
fi

for f in "$MODPATH/vendor/lib/modules"/*; do
    [ -f "$f" ] || continue
    BASE="$(basename "$f")"
    LABEL="u:object_r:vendor_file:s0"
    [[ "$BASE" == "incrementalfs.ko" ]] && LABEL="u:object_r:vendor_incremental_module:s0"
    SET_METADATA "vendor" "lib/modules/$BASE" 0 0 644 "$LABEL"
done
unset f BASE LABEL
