#!/system/bin/sh
MODDIR=${0%/*}
[ ! -e "$MODDIR/disable" ] && [ ! -e "$MODDIR/remove" ] || exit 0
export ASH_STANDALONE=1
/data/adb/ksu/bin/busybox nohup /data/adb/ksu/bin/busybox sh "$MODDIR/guard.sh" watch </dev/null >/dev/null 2>&1 &
