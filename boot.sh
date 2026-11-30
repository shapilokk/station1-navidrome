#!/system/bin/sh
# Starts the Navidrome bridge under a small supervisor that restarts it after a crash.
export ANDROID_DATA=/data ANDROID_ROOT=/system EXTERNAL_STORAGE=/sdcard ANDROID_STORAGE=/storage
export PATH=/opt/bin:/opt/sbin:/system/bin:/sbin:/bin
umask 077
DIR=/data/station1-navidrome
BB=/sbin/busybox
[ ! -f "$DIR/disabled" ] || exit 0
[ -f "$DIR/navidrome.jar" ] || exit 1
if [ "${1:-}" = supervise ]; then
    count=0
    while [ "$(getprop sys.boot_completed)" != 1 ] && [ "$count" -lt 90 ]; do sleep 2; count=$((count+1)); done
    while [ ! -f "$DIR/disabled" ]; do
        if [ -f "$DIR/service.log" ] && [ "$("$BB" stat -c %s "$DIR/service.log")" -gt 262144 ]; then
            mv "$DIR/service.log" "$DIR/service.log.1"
        fi
        CLASSPATH=$DIR/navidrome.jar app_process /system/bin NavidromeService "$DIR" </dev/null >>"$DIR/service.log" 2>&1
        echo "$(date '+%F %T') service exited with code $?" >>"$DIR/service.log"
        sleep 5
    done
    exit 0
fi
pid=$(cat "$DIR/supervisor.pid" 2>/dev/null)
case "$pid" in ''|*[!0-9]*) ;; *)
    if [ -r "/proc/$pid/cmdline" ] && "$BB" tr '\000' ' ' < "/proc/$pid/cmdline" | "$BB" grep -q 'station1-navidrome/boot.sh supervise'; then exit 0; fi;;
esac
"$BB" setsid sh "$DIR/boot.sh" supervise </dev/null >/dev/null 2>&1 &
echo $! > "$DIR/supervisor.pid"
