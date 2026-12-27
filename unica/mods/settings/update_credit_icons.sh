#!/usr/bin/env bash
# Refresh contributor GitHub avatars for "About MonsterROM" in SecSettings.apk
# Uses HTTP ETag caching so unchanged icons are not re-downloaded or re-encoded.
set -euo pipefail

if [[ "${SKIP_CREDIT_ICON_UPDATE:-0}" == "1" ]]; then
    exit 0
fi

CACHE_DIR="${1:?Usage: $0 <cache_dir> <dest_drawable_nodpi_dir>}"
DEST_DIR="${2:?Usage: $0 <cache_dir> <dest_drawable_nodpi_dir>}"

mkdir -p "$CACHE_DIR" "$DEST_DIR"

if ! command -v curl >/dev/null 2>&1 || ! command -v ffmpeg >/dev/null 2>&1; then
    echo "update_credit_icons: curl or ffmpeg missing, keeping bundled icons" >&2
    exit 0
fi

ICONS=(
    "ic_credit_dev.png:aaronthetechie1"
    "ic_credit_oneui.png:devcore94"
    "ic_credit_unica.png:salvogiangri"
    "ic_credit_knoxpatch.png:nv2500"
    "ic_credit_onerom.png:DaDevMikey"
    "ic_credit_twidget.png:thatjoshguy67"
)

for entry in "${ICONS[@]}"; do
    FILENAME="${entry%%:*}"
    USER="${entry##*:}"
    URL="https://github.com/${USER}.png?size=256"
    CACHED_PNG="$CACHE_DIR/$FILENAME"
    ETAG_FILE="$CACHE_DIR/${USER}.etag"
    HDR_TMP="$CACHE_DIR/${USER}.hdr"
    RAW_TMP="$CACHE_DIR/${USER}.raw"

    CURL_ARGS=(
        -fsSL
        --connect-timeout 5
        --max-time 15
        -D "$HDR_TMP"
        -o "$RAW_TMP"
        -w "%{http_code}"
    )
    if [[ -f "$CACHED_PNG" && -f "$ETAG_FILE" && -s "$ETAG_FILE" ]]; then
        CURL_ARGS+=(-H "If-None-Match: $(cat "$ETAG_FILE")")
    fi

    HTTP_CODE="$(curl "${CURL_ARGS[@]}" "$URL" 2>/dev/null || echo "000")"
    # Strip any trailing/previous redirect codes; curl -w returns the final status
    if [[ "$HTTP_CODE" == "304" && -f "$CACHED_PNG" ]]; then
        echo "- Credit icon up to date (cached): $USER"
        cp -f "$CACHED_PNG" "$DEST_DIR/$FILENAME"
    elif [[ "$HTTP_CODE" == "200" && -s "$RAW_TMP" ]]; then
        # Extract ETag from the final HTTP response block
        NEW_ETAG="$(awk 'BEGIN{etag=""} tolower($1)=="etag:"{sub(/^[^:]*:[ \t]*/,""); sub(/\r$/,""); etag=$0} END{print etag}' "$HDR_TMP")"
        # Scale to 128x128 RGBA and apply smooth anti-aliased circular mask
        TMP_PNG="${CACHED_PNG%.png}.tmp.png"
        if ffmpeg -y -loglevel error -i "$RAW_TMP" \
            -vf "scale=128:128:force_original_aspect_ratio=increase,crop=128:128,format=rgba,geq=r='r(X,Y)':g='g(X,Y)':b='b(X,Y)':a='if(lte(hypot(X-63.5,Y-63.5),62.5),alpha(X,Y),if(lte(hypot(X-63.5,Y-63.5),64.0),alpha(X,Y)*(64.0-hypot(X-63.5,Y-63.5))/1.5,0))'" \
            -frames:v 1 "$TMP_PNG" 2>/dev/null; then
            mv -f "$TMP_PNG" "$CACHED_PNG"
            [[ -n "$NEW_ETAG" ]] && printf '%s\n' "$NEW_ETAG" > "$ETAG_FILE"
            cp -f "$CACHED_PNG" "$DEST_DIR/$FILENAME"
            echo "- Credit icon updated: $USER"
        else
            rm -f "$TMP_PNG"
            echo "- Credit icon conversion failed for $USER, keeping existing icon" >&2
            [[ -f "$CACHED_PNG" ]] && cp -f "$CACHED_PNG" "$DEST_DIR/$FILENAME"
        fi
    else
        echo "- Credit icon download skipped/failed for $USER (HTTP $HTTP_CODE), keeping existing icon" >&2
        [[ -f "$CACHED_PNG" ]] && cp -f "$CACHED_PNG" "$DEST_DIR/$FILENAME"
    fi

    rm -f "$HDR_TMP" "$RAW_TMP"
done
