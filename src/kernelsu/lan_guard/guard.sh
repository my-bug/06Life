#!/system/bin/sh
MODDIR=${0%/*}
STATE=/data/adb/06life_lan_guard
. "$MODDIR/config.sh"
. "$MODDIR/core.sh"
BOOT_ID=$(cat /proc/sys/kernel/random/boot_id)
[ -n "$BOOT_ID" ] || exit 1
umask 077
[ "$(id -u)" = 0 ] || exit 1
[ ! -L "$STATE" ] || exit 1
mkdir -p "$STATE/owned" || exit 1
chmod 700 "$STATE" "$STATE/owned"
compatible() {
    [ "$(/system/bin/getprop ro.build.fingerprint)" = "$SUPPORTED_FINGERPRINT" ] &&
    [ -x "$BPF" ]
}
enabled() { [ ! -e "$MODDIR/disable" ] && [ ! -e "$MODDIR/remove" ] && [ ! -e "$STATE/stop" ]; }
case "${1:-status}" in
    watch)
        exec 9> "$STATE/guard.lock"
        flock -n 9 || exit 0
        rm -f "$STATE/stop"
        if ! compatible; then set_status '系统版本不匹配，未执行放行'; exit 1; fi
        printf '%s\n' "$$" > "$STATE/pid"
        finish() {
            cleanup_rules && set_status '模块已停止，所添加的规则已撤销'
            rm -f "$STATE/pid"
        }
        trap finish EXIT
        trap 'exit 0' TERM INT
        while enabled; do
            if [ "$(/system/bin/getprop sys.boot_completed)" = 1 ]; then reconcile; fi
            sleep 5
        done
        ;;
    stop)
        touch "$STATE/stop"
        n=0
        while [ -f "$STATE/pid" ] && [ "$n" -lt 10 ]; do sleep 1; n=$((n+1)); done
        exec 9> "$STATE/guard.lock"
        flock -n 9 || { echo '服务仍在退出，请稍后重试'; exit 1; }
        cleanup_rules || exit 1
        rm -f "$STATE/pid"
        set_status '模块已停止，所添加的规则已撤销'
        ;;
    status)
        cat "$STATE/status" 2>/dev/null || echo '尚未启动'
        ;;
    *) echo '用法：guard.sh watch|stop|status'; exit 2;;
esac
