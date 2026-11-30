#!/system/bin/sh
# Navidrome + local Alice voice bridge for Station 1, Android 6 / SDK 23.
# Run one file in AliceBridge. No APK, VPN, metrics blocking, rootfs or audio settings changed.
# Spotify/SoundCloud bridges are left as they are. Rollback: sh /data/station1-navidrome/install.sh uninstall
set -eu
export ANDROID_DATA=/data ANDROID_ROOT=/system EXTERNAL_STORAGE=/sdcard ANDROID_STORAGE=/storage
export PATH=/opt/bin:/opt/sbin:/system/bin:/sbin:/bin
umask 077
DIR=/data/station1-navidrome
BB=/sbin/busybox
START=/data/dropbear/start.sh
MODE=${1:-install}
[ "$(id -u)" = 0 ] || { echo 'Run in the root AliceBridge terminal'; exit 1; }
[ -x "$BB" ] || { echo "BusyBox not found: $BB"; exit 1; }
case "$MODE" in
    install) ;;
    disable)
        mkdir -p "$DIR"; : > "$DIR/disabled"
        sh "$DIR/control.sh" stop-service >/dev/null 2>&1 || true
        echo 'Navidrome bridge disabled (also after reboot). Enable: sh /data/station1-navidrome/install.sh enable'; exit 0;;
    enable)
        rm -f "$DIR/disabled"; sh "$DIR/boot.sh"; echo 'Navidrome bridge started'; exit 0;;
    uninstall)
        mkdir -p "$DIR"; : > "$DIR/disabled"
        sh "$DIR/control.sh" stop-service >/dev/null 2>&1 || true
        if [ -f "$START" ]; then
            "$BB" grep -v '# station1-navidrome$' "$START" > "$DIR/start.new" || true
            cat "$DIR/start.new" > "$START"; rm -f "$DIR/start.new"
        fi
        echo 'Navidrome bridge stopped and removed from autostart.'
        echo "Settings (with the password) and backups remain in $DIR. Remove them: rm -rf $DIR"
        exit 0;;
    *)
        [ -f "$DIR/control.sh" ] || { echo 'Not installed yet: run this file without arguments'; exit 1; }
        exec sh "$DIR/control.sh" "$@";;
esac
case "$(getprop ro.product.device)" in tulip*) ;; *) echo 'Only Station 1 / tulip is supported'; exit 1;; esac
[ "$(getprop ro.build.version.sdk)" = 23 ] || { echo 'Expected Android SDK 23'; exit 1; }
[ -f "$START" ] || { echo 'AliceBridge startup hook missing: https://hackalice.me/start/root-android/#station-1'; exit 1; }
work=/data/local/tmp/station1-navidrome-install.$$
mkdir -p "$work" "$DIR/backups"
chmod 700 "$work" "$DIR" "$DIR/backups"
trap 'rm -rf "$work"' EXIT HUP INT TERM
"$BB" sed -n '/^begin-base64 644 payload.tar.gz$/,/^====$/p' "$0" | "$BB" uudecode -o "$work/payload.tar.gz"
echo '__PAYLOAD_SHA__  payload.tar.gz' > "$work/payload.sha256"
(cd "$work"; "$BB" sha256sum -c payload.sha256)
"$BB" gzip -dc "$work/payload.tar.gz" | "$BB" tar -xf - -C "$work"
(cd "$work"; "$BB" sha256sum -c files.sha256)
backup=$DIR/backups/$(date +%Y%m%d-%H%M%S)-$$
mkdir -p "$backup"
cp -p "$START" "$backup/start.sh"
for file in navidrome.jar boot.sh control.sh install.sh; do
    [ ! -f "$DIR/$file" ] || cp -p "$DIR/$file" "$backup/$file"
done
[ ! -f "$DIR/control.sh" ] || sh "$DIR/control.sh" stop-service >/dev/null 2>&1 || true
for file in navidrome.jar boot.sh control.sh; do cp "$work/$file" "$DIR/$file.new"; mv "$DIR/$file.new" "$DIR/$file"; done
chmod 600 "$DIR/navidrome.jar"; chmod 700 "$DIR/boot.sh" "$DIR/control.sh"
cp "$0" "$DIR/install.sh.new"; chmod 700 "$DIR/install.sh.new"; mv "$DIR/install.sh.new" "$DIR/install.sh"
"$BB" grep -q '# station1-navidrome$' "$START" || printf '\nsh /data/station1-navidrome/boot.sh >/dev/null 2>&1 & # station1-navidrome\n' >> "$START"
rm -f "$DIR/disabled"
sh "$DIR/boot.sh"
echo "Installed. Backup: $backup"
if ! "$BB" grep -q '^URL=' "$DIR/navidrome.conf" 2>/dev/null; then
    if [ -t 0 ]; then
        printf 'Navidrome address (for example http://192.168.1.10:4533): '; IFS= read -r url
        printf 'Navidrome user: '; IFS= read -r user
        sh "$DIR/control.sh" configure "$url" "$user" || echo "Retry: sh $DIR/control.sh configure URL USER"
    else
        echo "Connect your server: sh $DIR/control.sh configure http://SERVER:4533 USER"
    fi
fi
echo "Status: sh $DIR/control.sh status"
echo 'Voice: «Алиса, включи в Навидроме Кино», then «стоп», «продолжи», «дальше».'
exit 0
begin-base64 644 payload.tar.gz
__PAYLOAD__
====
