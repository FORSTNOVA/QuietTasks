#!/system/bin/sh
set -eu
umask 077
MOD=$(dirname "$(realpath "$0")")
until [ "$(getprop sys.boot_completed)" = 1 ]; do sleep 3; done
[ ! -f "$MOD/disable" ] && [ ! -f "$MOD/remove" ] || exit 0
/system/bin/sh "$MOD/control.sh" start
D=/data/adb/quiet_tasks
# The two boot policies are independent. A failed restore is recorded and reported.
/system/bin/sh "$MOD/control.sh" wake boot >"$D/wake-boot.log" 2>&1 &
wake_pid=$!
mkdir -p "$D/cellular"
/system/bin/sh "$MOD/cell.sh" sync >"$D/cellular/last-boot.log" 2>&1
wait "$wake_pid"
