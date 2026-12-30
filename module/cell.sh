#!/system/bin/sh
# QuietTasks 0.4.3. A single optional action, never a polling service.
set -eu
umask 077
D=/data/adb/quiet_tasks/cellular
MOD=/data/adb/modules/quiet_tasks
K=wdc_ctrl_screen_off_black_App_List
V=WifiDataControlVersion
JAR=/system_ext/framework/oplus-telephony-common.jar
FIRMWARE=1448c4b6cc34ea57375f0c27049b7540ffdb9a4dfeaeee0318e332fbe53950ff
BASE=1de57438398c04ddf12c15d63e73fa6e0c568cf320a888140f901e797f2bbb26,81055fce979b1ad504ea2c274cbb85411d33fff2d3071ee4d364a23a26f3073c,587ded2a8c9d881ead69416b371b745ec6666cf76254a9e8dc67a7de151f4df3,e544960bd3f1c1b6a2a4f408c0f72072624f66ec0088c177e93cb2f03d79d8ef,baec66acac1a9d56927d00801cd827df17bcfb646b400a856fce0e26bd5d0772,00746707c47b81eadb6f096102c22b34c271b0b68f2e45dd5c0ae88622afccfc,cb7dca0626265e7328e0663675e3ad47fe5292005aeead321c6c0a790922bb23,566e46ed535e2e16f2b3f207c8b94f365224bd0115afbc40320de2906918e0e5,121f3e43489b40c4bb0365f89d4606d1844db9ac64ce49717a5b901ef160b15e,ad654754119e26ed128c57844680ddaf5c7225abe9caf00acd769916f291f33a,cb79411dbe23423b7570a18df912aa3a1c10fdf7905baf7cdc9cb202fcfcd551,121f3e43489b40c4bb0365f89d4606d1844db9ac64ce49717a5b901ef160b15e,4a011002418c6be5a53e5200d45d50835fe1ae58eb87f066901a4207acc29fe3,7f215c9e2f3785c15d2435ee79047dc34d5200a509fc30961b3748a4325f9078,46f42e4d57e2e558621ce31984a8bde73de1fb2bc90033e4f787aca480d0b507,2331dcf59bd30b1b7b417f2939374a06d765d6dd554a6222c2cedd80c991904d,9693181454175146b035e94f8eb009120808339563f2b22913daa3722d8b546e,1077062393e18bcf6e584a4f4afad2b5bf7d80e5969dddaf41611d9a48d4e375,a1ac28b0d37ee9cc51aa0ec71d9eea4dfac6650cb60a27dd463177cb02967d79,a2ba412d226c690156e3d3eedbf4f4c21f686673dca26fccd9cc3eb92ee49596,cdc4eb6f574f2b2b9f009969c8b9fdd320803facc24e3d0de1e2e0bc48e1516b,84d53e64b7a3ca4df543b0d057913057d3891ac3ea58a4bd4d428126254e356b,d3ef286a5c3cc30d311e26ef0922c642eecda0202aaa3cf931757ef46f1b1b0e,6a86543db2419039cb438ee06d056acebfb5effd818197c73b34520673049d29,7ca1479b8e91654401fc6a126bd21a4183c30110961f74bff66d277597502e27,304e4d5714045acd28b10345e52621f2acc20c82351e72afdd4d3023d8ca1429,a1f2141cb2bfaa11e7bdd9d3a9b9f80605d323aa20b082021b9951ad7e56c658,149cbe679558112a159096be982c9eee51999e08378dc4f7c5b999b7c0f752d9,a734bc9079b726242f0a097673ded8719d6a523d6704abe81cf5b2b7e9fbf213,72ed2223bd0a41e2de73b4af28095007c11a0a483f44755d2f11ff452a0fa979,ad359542aa9371dcc21a5a1f5bc3c6394dbfddcd7b86c8a22df38058e8d6bc14,ad654754119e26ed128c57844680ddaf5c7225abe9caf00acd769916f291f33a,f736d64fa8a2f50ec4befaf32154cb491d1bd0942f08d81947b03e340e7c3cb6
XHH=e32abeb6551a9b7b79bcff1334f92c016727a5f43738cb140fc59630444635f2
RULE="$BASE,$XHH"
note(){ echo "息屏蜂窝 · $*"; }
fail(){ note "$*" >&2; exit 1; }
digest(){ sha256sum "$1" | cut -d' ' -f1; }
readkey(){
    val=$(settings get "$1" "$2" </dev/null 2>/dev/null) || return 1
    case "$val" in ""|cmd:*|Error:*|Exception*) return 1;; esac
    printf '%s' "$val"
}
ready(){
    [ "$(getprop ro.product.model)" = PKX110 ] &&
    [ "$(getprop ro.build.version.sdk)" = 37 ] &&
    [ "$(getprop ro.oplus.image.system_ext.area)" = domestic ] &&
    [ "$(digest "$JAR")" = "$FIRMWARE" ]
}
clean(){
    [ "$(readkey global "$V")" = null ] &&
    [ "$(readkey system WifiDataControl)" = null ]
}
# Trigger the ColorOS observer only when its version slot was unused.
notify(){
    clean || return 1
    settings put global "$V" 20240601 </dev/null >/dev/null 2>&1 || return 1
    sleep 1
    [ "$(readkey global "$V")" = 20240601 ] || return 1
    settings delete global "$V" </dev/null >/dev/null 2>&1 || return 1
    clean
}
save(){
    printf '%s\n' "$1" > "$D/mode.tmp"
    mv -f "$D/mode.tmp" "$D/mode"
}
status(){
    case "$live" in
        "$RULE") note "已写入 33 + 1 项，仅新增小黑盒。管理状态 $mode" ;;
        null) note "沿用系统默认。管理状态 $mode" ;;
        *) note "已存在其他配置，保持原样。管理状态 $mode" ;;
    esac
    if ! clean; then note "检测到厂商配置变化，已暂停写入"; fi
}
setkey(){
    clean && [ "$(readkey global "$K")" = "$1" ] || return 1
    settings put global "$K" "$2" </dev/null >/dev/null 2>&1 || return 1
    [ "$(readkey global "$K")" = "$2" ]
}
unsetkey(){
    clean && [ "$(readkey global "$K")" = "$1" ] || return 1
    settings delete global "$K" </dev/null >/dev/null 2>&1 || return 1
    [ "$(readkey global "$K")" = null ]
}
turn_on(){
    [ ! -e "$MOD/disable" ] && [ ! -e "$MOD/remove" ] || fail "模块已停用或待移除"
    clean || fail "厂商配置变化，未覆盖"
    case "$live" in
        "$RULE")
            # Adoption of the exact pre-module trial is deliberate, never rewrite it.
            [ "$mode" = on ] || save on
            note "名单已匹配，沿用原设置，无需重写"
            return ;;
        null) ;;
        *) fail "名单与备份不一致，未覆盖" ;;
    esac
    pm path --user 0 com.max.xiaoheihe </dev/null 2>/dev/null | grep -q '^package:' || fail "主用户未安装小黑盒，跳过"
    save applying
    if setkey null "$RULE" && notify && [ "$(readkey global "$K")" = "$RULE" ]; then
        save on
        note "已加入小黑盒，读回 34 项"
        return
    fi
    # Roll back only values that we can still identify as ours.
    if [ "$(readkey global "$K")" = "$RULE" ] && clean; then
        if setkey "$RULE" "$BASE" && notify && unsetkey "$BASE"; then save off; fi
    elif [ "$(readkey global "$K")" = null ]; then save off; fi
    fail "未完成启用，请检查 cell status"
}
turn_off(){
    if [ "$live" = null ]; then save off; note "已关闭，当前使用系统默认"; return; fi
    case "$mode" in on|applying|restoring) ;; *) fail "未接管该设置，保持原样";; esac
    clean || fail "厂商配置变化，未覆盖"
    if [ "$live" = "$RULE" ]; then
        save restoring
        setkey "$RULE" "$BASE" || fail "恢复前校验失败，停止"
    elif [ "$live" != "$BASE" ] || [ "$mode" != restoring ]; then
        fail "当前名单已变化，未覆盖"
    fi
    # A null key alone does not reset the vendor service's cached list.
    notify && unsetkey "$BASE" || fail "未能确认恢复，请检查状态并重试 cell off"
    save off
    note "已恢复系统默认名单，静驻仍可独立运行"
}
cmd=${1:-status}
[ "$(id -u)" = 0 ] || fail "需要 Root"
mkdir -p "$D"
if [ "$cmd" = uninstall ]; then
    for attempt in $(seq 1 120); do
        [ "$(getprop sys.boot_completed)" = 1 ] && break
        sleep 3
    done
    [ "$(getprop sys.boot_completed)" = 1 ] || fail "系统服务未就绪"
    [ ! -e "$MOD/module.prop" ] || [ -f "$MOD/remove" ] || fail "检测到模块仍在，跳过卸载"
fi
{
flock -x 8
mode=auto
if [ -f "$D/mode" ]; then mode=$(cat "$D/mode"); fi
case "$mode" in auto|on|off|applying|restoring) ;; *) fail "管理状态不明，未写入";; esac
ready || fail "固件不匹配，不写入设置。若此前启用，请核对系统名单"
live=$(readkey global "$K") || fail "无法读取系统名单"
case "$cmd" in
    status) status ;;
    on) turn_on ;;
    off) turn_off ;;
    sync)
        case "$mode" in
            off) note "已手动关闭" ;;
            restoring|applying) turn_off ;;
            auto|on) turn_on ;;
        esac ;;
    uninstall)
        case "$mode" in
            on|applying|restoring) turn_off ;;
            *) note "没有需要恢复的设置" ;;
        esac ;;
    *) fail "用法 cell status | on | off" ;;
esac
} 8>"$D/lock"
