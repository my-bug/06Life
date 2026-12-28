#!/system/bin/sh
[ "$KSU" = true ] || abort '此安装包仅支持 KernelSU。'
. "$MODPATH/config.sh"
[ "$(/system/bin/getprop ro.build.fingerprint)" = "$SUPPORTED_FINGERPRINT" ] || abort '当前系统不在本版验证范围，已取消安装。'
[ -x /system/bin/bpftool ] || abort '系统缺少局域网规则工具。'
# The module manages rules only; it needs no partition mount or metamodule.
if [ -f /data/adb/modules/sixlife_lan_guard/guard.sh ]; then
    sh /data/adb/modules/sixlife_lan_guard/guard.sh stop || abort '旧版本未停止，已取消更新。'
fi
STATE=/data/adb/06life_lan_guard
. "$MODPATH/core.sh"
BOOT_ID=$(cat /proc/sys/kernel/random/boot_id)
map_ready || abort '系统网络规则格式不兼容，已取消安装。'
set_perm_recursive "$MODPATH" 0 0 0755 0644
for script in service.sh action.sh uninstall.sh guard.sh; do set_perm "$MODPATH/$script" 0 0 0755; done
ui_print '06Life 局域网助手：仅放行 CarLife 与 CarWith。'
ui_print '当前测试内核的 KernelSU 开机加载待修复；模块激活后可点操作启动，停用可撤销。'
