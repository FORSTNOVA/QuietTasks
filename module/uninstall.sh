#!/system/bin/sh
# Magisk may remove the module before SettingsProvider becomes available.
set -eu
umask 077
rm -f /data/adb/quiet_tasks/wake-on-boot
mode=$(getprop sys.quiettasks.wake)
case "$mode" in on-*|audit-*) setprop sys.quiettasks.wake off ;; esac
D=/data/adb/quiet_tasks/cellular
[ -f "$D/mode" ] || exit 0
case "$(cat "$D/mode")" in on|applying|restoring) ;; *) exit 0;; esac
HERE=$(dirname "$(realpath "$0")")
cp "$HERE/cell.sh" "$D/restore.sh"
chmod 0700 "$D/restore.sh"
if [ "$(getprop sys.boot_completed)" = 1 ]; then
    /system/bin/sh "$D/restore.sh" uninstall >"$D/uninstall.log" 2>&1
else
    nohup setsid /system/bin/sh "$D/restore.sh" uninstall </dev/null >"$D/uninstall.log" 2>&1 &
fi
