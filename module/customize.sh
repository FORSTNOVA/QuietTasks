#!/system/bin/sh
[ "$(getprop ro.product.model)" = PKX110 ] || abort "仅支持 PKX110"
[ "$(getprop ro.build.version.sdk)" = 37 ] || abort "仅支持 Android 17"
set_perm_recursive "$MODPATH" 0 0 0755 0644
set_perm "$MODPATH/daemon.jar" 0 0 0444
set_perm "$MODPATH/mini_pageout" 0 0 0700
set_perm "$MODPATH/control.sh" 0 0 0755
set_perm "$MODPATH/service.sh" 0 0 0755
set_perm "$MODPATH/action.sh" 0 0 0755
set_perm "$MODPATH/cell.sh" 0 0 0700
set_perm "$MODPATH/uninstall.sh" 0 0 0700
ui_print "消息应用划卡后免于静驻强停，SmartVPN 保留原策略"
ui_print "搭配静驻 LSPosed 0.5.1。首次默认关闭，开启后随系统启动恢复，审计或关闭会取消恢复"
ui_print "固件不匹配时仅跳过蜂窝功能。点操作可查看状态。"
ui_print "仅停用模块不会撤销持久设置，停用前可执行 control.sh cell off"
