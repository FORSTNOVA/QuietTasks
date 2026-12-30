#!/system/bin/sh
set -eu
umask 077
MOD=$(dirname "$(realpath "$0")")
D=/data/adb/quiet_tasks
die() { echo "$*" >&2; exit 1; }
[ "$(id -u)" = 0 ] || die "需要 Root"
[ "$(getprop ro.product.model)" = PKX110 ] || die "仅支持 PKX110"
[ "$(getprop ro.build.version.sdk)" = 37 ] || die "仅支持 API 37"
if [ "${1:-}" = cell ]; then
    case "${2:-status}" in
        status|on|off) exec /system/bin/sh "$MOD/cell.sh" "${2:-status}" ;;
        *) die "用法 cell status | on | off" ;;
    esac
fi
mkdir -p "$D"
cd "$D"
{
flock -x 9
export CLASSPATH="$MOD/daemon.jar"
running() {
    [ -s pid ] && [ "$(pidof quiet_tasks)" = "$(cat pid)" ]
}
live() {
    if ! running; then
        echo "守护进程未运行，请检查 $D/daemon.log" >&2
        exit 3
    fi
}
wait_for() {
    i=0
    until [ -s "$1" ]; do
        if ! kill -0 "$worker" 2>/dev/null; then
            tail -20 daemon.log >&2
            die "守护进程异常退出，等待 $1 失败"
        fi
        i=$((i+1))
        [ "$i" -lt 150 ] || die "等待 $1 超时，检查 $D/daemon.log"
        sleep 0.1
    done
}
case "${1:-}" in
    wake)
        [ "$#" = 2 ] || die "用法 wake status | audit | on | off"
        case "$2" in
            off)
                setprop sys.quiettasks.wake off
                [ "$(getprop sys.quiettasks.wake)" = off ] || die "唤醒规则关闭失败"
                rm -f wake-on-boot
                echo "后台唤醒拦截已关闭，已取消开机恢复"
                exit 0 ;;
            boot)
                # The marker is opt-in. Never carry a system_server PID across boots.
                if [ ! -e wake-on-boot ]; then
                    echo "未设置开机恢复拦截"
                    exit 0
                fi
                [ -f wake-on-boot ] || die "开机恢复标记无效"
                set -- wake on ;;
            status|audit|on) ;;
            *) die "用法 wake status | audit | on | off" ;;
        esac
        [ "$(getprop ro.build.display.id)" = 'PKX110_17.0.0.104(CN01)' ] || die "唤醒插件固件不匹配"
        server=$(pidof system_server) || die "未找到 system_server"
        session="051-$server"
        ready=$(getprop sys.quiettasks.ready)
        [ "$ready" = "$session" ] || die "唤醒插件未就绪 [$ready]，检查 LSPosed 系统框架作用域和 QuietWake 日志"
        if [ "$2" != status ]; then
            live
            [ ! -e "$MOD/disable" ] && [ ! -e "$MOD/remove" ] || die "模块已停用"
            setprop sys.quiettasks.wake "$2-$session"
        fi
        mode=$(getprop sys.quiettasks.wake)
        [ "$2" = status ] || [ "$mode" = "$2-$session" ] || die "唤醒规则切换失败"
        [ "$(getprop sys.quiettasks.ready)" = "$session" ] || die "唤醒插件状态已改变"
        case "$2" in
            on) : >wake-on-boot ;;
            audit) rm -f wake-on-boot ;;
        esac
        case "$mode" in
            off) echo "后台唤醒拦截已关闭" ;;
            "audit-$session") echo "后台唤醒仅审计，查看 logcat -s QuietWake" ;;
            "on-$session") echo "后台唤醒拦截已开启，查看 logcat -s QuietWake" ;;
            *) die "唤醒插件状态无效 [$mode]" ;;
        esac
        if [ -f wake-on-boot ]; then
            echo "开机自动恢复拦截 · 已开启 · 当前会话 $session"
        else
            echo "开机自动恢复拦截 · 已关闭"
        fi
        ;;
    start)
        [ ! -e "$MOD/disable" ] && [ ! -e "$MOD/remove" ] || die "模块已停用"
        [ -x "$MOD/mini_pageout" ] || die "小程序内存整理工具缺失或不可执行"
        if running; then die "守护进程已在运行"; fi
        rm -f stop pid request reply
        if [ -f daemon.log ]; then mv daemon.log previous.log; fi
        nohup app_process /system/bin --nice-name=quiet_tasks dev.forstnova.quiet.Quiet run "$D" 9>&- </dev/null >daemon.log 2>&1 &
        worker=$!
        wait_for pid
        live
        cat status
        ;;
    stop)
        mode=$(getprop sys.quiettasks.wake)
        case "$mode" in
            on-*|audit-*) setprop sys.quiettasks.wake off ;;
        esac
        live
        worker=$(cat pid)
        : >stop
        i=0
        while kill -0 "$worker" 2>/dev/null; do
            i=$((i+1))
            [ "$i" -lt 200 ] || die "等待资源释放超时"
            sleep 0.1
        done
        [ ! -f pid ] || die "进程退出前未能正常释放资源，请检查 $D/daemon.log"
        ;;
    status) live; cat status ;;
    audit) exec app_process /system/bin dev.forstnova.quiet.Quiet audit ;;
    restore|repark)
        if [ "$1" = restore ]; then
            [ "$#" = 2 ] || die "用法 restore PACKAGE"
        else
            [ "$#" = 3 ] || die "用法 repark PACKAGE TASK_ID"
        fi
        live
        worker=$(cat pid)
        rm -f reply
        echo "$*" >request.tmp
        mv request.tmp request
        wait_for reply
        [ "$(cat reply)" = OK ] || die "$(cat reply)"
        cat status
        ;;
    *) die 'start | stop | status | audit | restore PACKAGE | repark PACKAGE TASK_ID | cell status/on/off | wake status/audit/on/off' ;;
esac
} 9>commands.lock
