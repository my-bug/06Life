#!/system/bin/sh
# Apache-2.0. Scoped local-network rules; never rewrite the shared UID permission bitmap.
MAP=/sys/fs/bpf/netd_shared/map_netd_local_net_uid_host_allowlist_map
GEN_MAP=/sys/fs/bpf/netd_shared/map_netd_local_net_cache_generation_id_map
BPF=/system/bin/bpftool
CMD=/system/bin/cmd
DIRTY=0

log_message() {
    if [ -f "$STATE/log.txt" ] && [ "$(wc -c < "$STATE/log.txt")" -gt 49152 ]; then
        mv "$STATE/log.txt" "$STATE/log.previous.txt"
    fi
    printf '%s %s\n' "$(date '+%F %T')" "$*" >> "$STATE/log.txt"
}
set_status() {
    if [ "$(cat "$STATE/status" 2>/dev/null)" != "$*" ]; then
        printf '%s\n' "$*" > "$STATE/status"
        log_message "$*"
    fi
}
u32_hex() {
    local n="$1" s
    for s in 0 8 16 24; do printf '%02x ' "$(((n >> s) & 255))"; done
}
u64_hex() {
    local n="$1" s
    for s in 0 8 16 24 32 40 48 56; do printf '%02x ' "$(((n >> s) & 255))"; done
}
uid_key() {
    # LocalNetUidHostAllowlistKey: prefixlen, UID, interface, IPv6 address.
    # Prefix 32 matches only the UID, independently of interface/address.
    printf '20 00 00 00 '
    u32_hex "$1"
    printf '00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00'
}
compact() { tr -d ' \n\r\t'; }
map_ready() {
    local info gen
    info=$("$BPF" -j map show pinned "$MAP" 2>/dev/null | compact)
    case "$info" in *'"type":"lpm_trie"'*) ;; *) return 1;; esac
    [ "$(printf '%s' "$info" | sed -n 's/.*"bytes_key":\([0-9]*\)[,}].*/\1/p')" = 28 ] || return 1
    [ "$(printf '%s' "$info" | sed -n 's/.*"bytes_value":\([0-9]*\)[,}].*/\1/p')" = 1 ] || return 1
    MAP_ID=$(printf '%s' "$info" | sed -n 's/^{"id":\([0-9][0-9]*\),.*/\1/p')
    [ -n "$MAP_ID" ] || return 1
    MAP_TOKEN="${BOOT_ID:?boot identity required}:$MAP_ID"
    gen=$("$BPF" -j map show pinned "$GEN_MAP" 2>/dev/null | compact)
    case "$gen" in *'"type":"array"'*) ;; *) return 1;; esac
    [ "$(printf '%s' "$gen" | sed -n 's/.*"bytes_key":\([0-9]*\)[,}].*/\1/p')" = 4 ] &&
    [ "$(printf '%s' "$gen" | sed -n 's/.*"bytes_value":\([0-9]*\)[,}].*/\1/p')" = 8 ]
}
lookup_rule() { "$BPF" -j map lookup pinned "$MAP" key hex $(uid_key "$1") 2>/dev/null | compact; }
rule_allowed() { case "$1" in *'"value":["0x01"]'*) return 0;; *) return 1;; esac; }
rule_absent() { [ -z "$1" ] || [ "$1" = null ]; }
read_generation() {
    "$BPF" -j map lookup pinned "$GEN_MAP" key hex 00 00 00 00 2>/dev/null |
        compact | sed -n 's/.*"formatted":{[^}]*"value":\([0-9][0-9]*\)}.*/\1/p'
}
invalidate_cache() {
    local a b i=0
    while [ "$i" -lt 3 ]; do
        i=$((i + 1)); a=$(read_generation)
        case "$a" in ''|*[!0-9]*) return 1;; esac
        # Avoid signed arithmetic overflow or changing a writer's odd generation.
        [ "${#a}" -le 18 ] || return 1
        [ "$((a % 2))" -eq 0 ] || { sleep 1; continue; }
        b=$(read_generation)
        [ "$a" = "$b" ] || continue
        "$BPF" map update pinned "$GEN_MAP" key hex 00 00 00 00 value hex $(u64_hex "$((a + 2))") exist >/dev/null 2>&1 || return 1
        DIRTY=0; return 0
    done
    return 1
}
resolve_targets() {
    local listing pkg uid count
    listing=$("$CMD" package list packages -U --user 0 2>/dev/null) || return 1
    # An unavailable package service must not be treated as two uninstalled apps.
    case "$listing" in *'package:android uid:'*) ;; *) return 1;; esac
    TARGETS=''
    for pkg in com.baidu.carlife.xiaomi com.miui.carlink; do
        uid=$(printf '%s\n' "$listing" | awk -v p="package:$pkg" '$1==p && $2~/^uid:[0-9]+$/ {sub(/^uid:/,"",$2); print $2}')
        case "$uid" in ''|*[!0-9]*) continue;; esac
        [ "$uid" -ge 10000 ] && [ "$uid" -le 19999 ] || continue
        count=$(printf '%s\n' "$listing" | awk -v u="uid:$uid" '$2==u {n++} END {print n+0}')
        # Do not extend access to an unrelated package sharing the same UID.
        [ "$count" -eq 1 ] || continue
        TARGETS="$TARGETS $uid"
    done
}
remove_owned() {
    local uid="$1" saved value
    saved=$(cat "$STATE/owned/$uid" 2>/dev/null)
    if [ "$saved" = "$MAP_TOKEN" ]; then
        value=$(lookup_rule "$uid")
        if rule_allowed "$value"; then
            if "$BPF" map delete pinned "$MAP" key hex $(uid_key "$uid") >/dev/null 2>&1; then
                DIRTY=1; log_message "已撤销应用 $uid 的模块规则"
            else
                # A less-specific external rule can match after our key is gone.
                value=$(lookup_rule "$uid")
                case "$value" in *'"key":["0x20","0x00","0x00","0x00"'*) return 1;; esac
            fi
        fi
    fi
    rm -f "$STATE/owned/$uid"
}
ensure_rule() {
    local uid="$1" value
    value=$(lookup_rule "$uid")
    rule_allowed "$value" && return 0
    # Preserve a rule created by another owner, including an explicit deny.
    rule_absent "$value" || return 1
    printf '%s\n' "$MAP_TOKEN" > "$STATE/owned/$uid"
    if ! "$BPF" map update pinned "$MAP" key hex $(uid_key "$uid") value hex 01 noexist >/dev/null 2>&1; then
        rm -f "$STATE/owned/$uid"; return 1
    fi
    DIRTY=1
    value=$(lookup_rule "$uid")
    rule_allowed "$value" || return 1
    log_message "已放行应用 $uid 的局域网通信"
}
reconcile() {
    local file uid failed=0 count=0
    map_ready || { set_status '等待兼容的网络服务'; return 1; }
    resolve_targets || { set_status '等待应用信息'; return 1; }
    for file in "$STATE"/owned/*; do
        [ -f "$file" ] || continue
        uid=${file##*/}
        case " $TARGETS " in *" $uid "*) ;;
            *) remove_owned "$uid" || failed=1;;
        esac
    done
    for uid in $TARGETS; do
        # A recreated map is a new ownership scope.
        if [ -f "$STATE/owned/$uid" ] && [ "$(cat "$STATE/owned/$uid")" != "$MAP_TOKEN" ]; then
            rm -f "$STATE/owned/$uid"
        fi
        ensure_rule "$uid" || failed=1
        count=$((count + 1))
    done
    if [ "$DIRTY" -eq 1 ]; then invalidate_cache || failed=1; fi
    if [ "$failed" -ne 0 ]; then set_status '放行尚未完成，等待重试'; return 1; fi
    set_status "局域网放行已生效：$count 个应用"
}
cleanup_rules() {
    local file uid failed=0
    map_ready || return 1
    for file in "$STATE"/owned/*; do
        [ -f "$file" ] || continue
        uid=${file##*/}
        case "$uid" in ''|*[!0-9]*) continue;; esac
        remove_owned "$uid" || failed=1
    done
    if [ "$DIRTY" -eq 1 ]; then invalidate_cache || failed=1; fi
    [ "$failed" -eq 0 ]
}
