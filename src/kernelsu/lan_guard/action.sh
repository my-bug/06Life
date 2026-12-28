#!/system/bin/sh
MODDIR=${0%/*}
if [ -e "$MODDIR/disable" ] || [ -e "$MODDIR/remove" ]; then
    echo '模块已停用。启用后再点操作，或重启手机。'
    exit 0
fi
sh "$MODDIR/service.sh"
sleep 2
sh "$MODDIR/guard.sh" status
