#!/system/bin/sh
set -eu
MOD=$(dirname "$(realpath "$0")")
echo "静驻 · QuietTasks 0.5.2"
echo "仅游戏使用 3 个虚拟屏挂机位，日常应用在主屏后台保活。"
echo "KM 推送保护，KMS 普通应用，KMSG 可挂机的游戏。每 30 秒巡检一次。"
echo "消息保护名单免于静驻强停。划掉 SmartVPN 仍可能中断 VPN。"
echo "查看拦截和开机恢复状态可执行 sh $MOD/control.sh wake status"
echo "息屏蜂窝规则仅针对 Wi-Fi 下小黑盒的额外移动数据请求。"
echo "关闭该规则或停用模块前，请用 Root 执行"
echo "sh $MOD/control.sh cell off"
echo
/system/bin/sh "$MOD/control.sh" cell status || :
echo
exec /system/bin/sh "$MOD/control.sh" status
