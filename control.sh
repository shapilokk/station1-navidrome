#!/system/bin/sh
set -eu
export ANDROID_DATA=/data ANDROID_ROOT=/system EXTERNAL_STORAGE=/sdcard ANDROID_STORAGE=/storage
export PATH=/opt/bin:/opt/sbin:/system/bin:/sbin:/bin
umask 077
DIR=/data/station1-navidrome
BB=/sbin/busybox
export CLASSPATH=$DIR/navidrome.jar
tool() { app_process /system/bin NavidromeTool "$@"; }
stop_service() {
    pid=$(cat "$DIR/supervisor.pid" 2>/dev/null || true)
    case "$pid" in ''|*[!0-9]*) ;; *)
        if [ -r "/proc/$pid/cmdline" ] && "$BB" tr '\000' ' ' < "/proc/$pid/cmdline" | "$BB" grep -q 'station1-navidrome/boot.sh supervise'; then kill "$pid" 2>/dev/null || true; fi;;
    esac
    rm -f "$DIR/supervisor.pid"
    for cmdline in /proc/[0-9]*/cmdline; do
        if "$BB" tr '\000' ' ' < "$cmdline" 2>/dev/null | "$BB" grep -q 'NavidromeService /data/station1-navidrome'; then
            pid=${cmdline#/proc/}; kill "${pid%/cmdline}" 2>/dev/null || true
        fi
    done
}
command=${1:-status}
[ "$#" = 0 ] || shift
case "$command" in
    status)
        tool status || { echo 'Last log lines:'; "$BB" tail -n 15 "$DIR/service.log" 2>/dev/null || true; exit 1; };;
    configure)
        [ "$#" = 2 ] || { echo 'Usage: control.sh configure URL USER (the password is asked or read from stdin)'; exit 1; }
        if [ -t 0 ]; then
            printf 'Navidrome password for %s: ' "$2"
            stty -echo 2>/dev/null || true; IFS= read -r password || true; stty echo 2>/dev/null || true; echo
        else
            IFS= read -r password || true
        fi
        printf '%s\n' "$password" | tool configure "$1" "$2"
        password=
        chmod 600 "$DIR/navidrome.conf"
        tool reload >/dev/null 2>&1 || true;;
    set)
        [ "$#" -ge 1 ] || { echo 'Usage: control.sh set KEY [VALUE]'; exit 1; }
        tool set "$@"; chmod 600 "$DIR/navidrome.conf"; tool reload >/dev/null 2>&1 || true;;
    debug)
        case "${1:-on}" in on) value=1;; off) value=0;; *) echo 'Usage: control.sh debug on|off'; exit 1;; esac
        tool set DEBUG "$value"; tool reload >/dev/null 2>&1 || true;;
    parse) tool parse "$*";;
    say|play|find|top|resolve) tool "$command" "$*";;
    random) tool play '';;
    pause|resume|next|previous|position|shuffle|star|unstar|stop|reload) tool "$command";;
    seek) tool seek "${1:?seconds}";;
    repeat) case "${1:-on}" in on) tool repeat-on;; off) tool repeat-off;; *) echo 'Usage: control.sh repeat on|off'; exit 1;; esac;;
    start) rm -f "$DIR/disabled"; sh "$DIR/boot.sh"; echo 'Navidrome bridge started';;
    restart) stop_service; rm -f "$DIR/disabled"; sh "$DIR/boot.sh"; echo 'Navidrome bridge restarted';;
    stop-service) stop_service; echo 'Navidrome bridge stopped until the next start or reboot';;
    log) "$BB" tail -n "${1:-40}" "$DIR/service.log";;
    *) echo 'Usage: control.sh status|configure URL USER|set KEY VALUE|debug on|off|parse PHRASE|say PHRASE|play QUERY|find QUERY|top [ARTIST]|resolve QUERY|random'
       echo '                  pause|resume|next|previous|seek SECONDS|position|shuffle|repeat on|off|star|unstar|stop|restart|log'
       exit 1;;
esac
