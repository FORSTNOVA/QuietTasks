# 静驻 · QuietTasks

针对一加 13T 的后台应用管理模块。保留最近任务时提高进程优先级，划掉微信、QQ 等消息应用时释放保活并保留推送能力。可选的 LSPosed 插件能拦截后台应用之间的跨包冷启动，放行前台跳转和常用推送路径。

[下载 v0.5.2](https://github.com/FORSTNOVA/QuietTasks/releases/tag/v0.5.2) · [真机验证和测试范围](docs/verification.md) · [推送保护名单](shared/PushApps.java)

## 安装

**适用环境为一加 13T PKX110、ColorOS 17、Android 17（API 37）。** 系统框架插件限定固件 `PKX110_17.0.0.104(CN01)`。在其他固件上请勿启用插件。更新系统前请先关闭拦截并在 LSPosed 停用插件。

| 下载 | 用途 |
|---|---|
| [QuietTasks-PKX110.zip](https://github.com/FORSTNOVA/QuietTasks/releases/download/v0.5.2/QuietTasks-PKX110.zip) | Magisk 模块 0.5.2，负责保活、消息保护、任务管理和开机恢复 |
| [QuietTasks-Wake-PKX110.apk](https://github.com/FORSTNOVA/QuietTasks/releases/download/v0.5.2/QuietTasks-Wake-PKX110.apk) | LSPosed 插件 0.5.1，仅在需要后台唤醒控制时安装 |
| [SHA256SUMS.txt](https://github.com/FORSTNOVA/QuietTasks/releases/download/v0.5.2/SHA256SUMS.txt) | 两个安装包的 SHA-256 校验值 |

1. 在 Magisk 中选择「从本地安装」，刷入上表的模块 ZIP。GitHub 自动生成的 Source code 压缩包只包含源码。
2. 如需唤醒控制，安装 APK，在 LSPosed 启用「静驻 · 后台唤醒」，作用域只选「系统框架（android）」。
3. 重启手机。在 Magisk 模块页点「操作」确认静驻运行。首次安装时保活和消息保护自动生效，**后台唤醒拦截默认关闭**。可按下方命令先审计，再开启拦截。

两个文件沿用真机验证的原包，版本名称带 `-local`。0.5.2 更新了 Magisk 端的开机恢复，配套插件仍为 0.5.1。

> [!WARNING]
> 名单外的应用划卡后可能被强停，后台同步、通知或 VPN 连接可能中断。模块还包含小黑盒息屏蜂窝规则，满足条件时会写入持久设置。停用前请查看[状态与停用](#状态与停用)。

## 消息保护

微信、QQ、TIM、企业微信、Telegram、Discord、WhatsApp、Signal、钉钉、飞书、Lark、邮件、Gmail、Outlook 及指定推送服务使用[同一份包名名单](shared/PushApps.java)。划掉最后一张卡片时，静驻撤销保活、静音和相关资源，记录 `PUSH_RELEASE`，不加入强停队列。无卡巡检也排除这些包。名单按包名精确匹配，第三方修改版或其他聊天软件可能未覆盖。

这项保护只约束静驻。系统划卡清理、应用自行退出、通知授权、网络连接和省电策略仍可能影响送达。不会在划卡后强行重启应用或维持永久保活。

## 跨应用冷启动

在 LSPosed 中仅为“静驻 · 后台唤醒”启用**系统框架（android）**作用域。安装两个包并重启后，在 Root shell 中查看状态和最近的日志。

```sh
CTL=/data/adb/modules/quiet_tasks/control.sh
sh "$CTL" wake status
logcat -d -s QuietWake
```

| Root 命令 | 当前会话 | 下次开机 |
|---|---|---|
| `sh "$CTL" wake on` | 命中时拒绝并记录 `BLOCK` | 自动恢复拦截 |
| `sh "$CTL" wake audit` | 只记录 `AUDIT`，保留系统决定 | 取消自动恢复，开机关闭 |
| `sh "$CTL" wake off` | 立即关闭唤醒规则 | 取消自动恢复，开机关闭 |

日志包含调用类型、双方包名和目标组件，不记录链接、Intent 参数或消息内容。系统已拒绝的请求不再计入。可用 `logcat -s QuietWake` 持续读取。

开机恢复只保存 Root 标记 `/data/adb/quiet_tasks/wake-on-boot`。Magisk 启动守护进程后，核对固件、插件版本和当前 `system_server` 的就绪状态，再写入本次会话开关。检查结果在 `/data/adb/quiet_tasks/wake-boot.log`。若仅系统框架重启，旧会话失效，需检查 `wake status`。停用模块期间不执行开机恢复，卸载会清除标记。

唤醒开关独立于保活、消息名单和无卡巡检。停止静驻会关闭当前会话的唤醒规则，保留开机设置。守护进程若意外退出，已开启的插件独立存在，可用 `wake off` 关闭。要彻底移除系统框架回调，在 LSPosed 停用插件并重启。

### 保活与前后台判断

静驻仍通过 `setProcessImportant` 为保留卡片的应用保活。普通后台判断之外，只有当前和已提交的 UID 状态同为 `TRANSIENT_BACKGROUND`（8），且所有处于该状态的进程都能核实为静驻提级，才继续判断。核对项目包括 `force-imp`、实际调节来源与保活令牌的对象身份、`QuietTasks` 原因及进程 PID。其他临时高优先级进程、可见窗口、悬浮窗、前台服务及 30 秒界面缓冲仍受保护。广播按入队时间检查缓冲，入队时处于状态 8 的发送进程须仍在同一 UID 且保有可验证的令牌。

插件使用 [Xposed 方法执行后的回调](https://api.xposed.info/reference/de/robv/android/xposed/XC_MethodHook.html)，在 ColorOS 做完判断、系统实际启动组件之前追加限制。按以下条件判断。

1. 只处理直接启动服务、绑定服务、内容提供者和静态广播接收器的冷启动路径。没有注册 Activity 拦截。ColorOS 原有拒绝和异常保持原样。
2. 限主用户、独立应用 UID、调用包与 UID 匹配、跨包且目标 UID 没有存活进程。缓存或冻结进程也视为已存在。系统应用和更新过的系统应用豁免。唯一的系统调用方特例为手机管家绑定抖音的 `com.oplus.phonemanager.appselfclean.service.AppSelfCleanService`。
3. 调用 UID 必须处于普通后台状态，排除前台服务、临时放行、可见窗口和任一同 UID 进程界面刚消失的 30 秒。一直只在后台运行的任务没有界面切换缓冲。广播还要检查发送时的状态和真实发起 UID。
4. 名单中的消息应用和推送服务、SmartVPN、指定支付和系统服务任一端命中即豁免。另保留带 URI、剪贴数据或授权标志的请求、可授权 Provider、文档访问、常见推送、登录、支付、分享和回调组件。组件和动作名的识别属于启发式判断，未识别的自定义协议仍可能误拦，名称相似也可能放过无关请求。详见[匹配规则](wake/src/WakePolicy.java)。

插件加载时核对固件和接口，三个回调全部安装后才会报告就绪。运行时读取接口出错会记录 `FAILED`、停用本次会话并上抛异常。若 `wake status` 报错，应检查 LSPosed 和 QuietWake 日志，避免把未加载当成没有应用唤醒。

## 日常使用

模块通过 Magisk 的 service.sh 在系统启动完成后运行一个名为 quiet_tasks 的 Root 守护进程。对主用户拥有独立应用 UID 的第三方应用自动生效，包括后续新安装的应用。系统包、更新过的系统包、系统和共享 UID、其他用户不在范围内。

| 操作 | 行为 |
| --- | --- |
| 应用出现在最近任务 | 自动识别任务所有者，对运行中的同 UID 进程提高重要性，微信数字编号的小程序容器除外。旧任务不会被主动拉起 |
| 日常应用退到后台 | 任务留在主显示屏上，按应用和媒体会话决定是否静音，保留进程重要性。不会进入挂机队列或被限制到 5 帧/秒 |
| 游戏退到后台 | 满足单任务、存活、屏幕清醒等条件时申请 APP_KEEP 虚拟屏，目标 5 帧/秒 |
| 3 个全机名额已满 | 其余游戏依次排队，空位确认释放后补入。排队期间仍保活并响应划卡清理，游戏自身可能暂停逻辑 |
| 点任务卡返回 | 解除静驻施加的静音。挂机游戏也释放虚拟屏和帧率限制 |
| 手动划掉最后一张卡片 | 推送保护包只释放托管。其他应用在转入后台、主屏桌面在顶并匹配任务移除事件后，复核包身份及卡片消失，再执行包级强停 |
| 后台应用没有任务卡片 | 推送保护包豁免。其他应用每 30 秒巡检，连续两轮符合清理条件后，逐包复核并强停 |

## 游戏识别和多任务预览

进程保活、媒体管理、无卡巡检和微信小程序内存整理独立于虚拟屏。日常应用继续使用原来的任务和预览方向。Android 仍可暂停其界面，应用自身也可以暂停刷新或断开网络。游戏使用的 APP_KEEP 让界面有机会在后台保持运行，可能增加功耗，也可能影响游戏预览。

静驻按以下顺序自动识别游戏，无需手工维护包名。

1. 核对主用户、第三方包、任务 UID 及独立包身份。系统应用、共享 UID、旧任务残留和未安装的包不会因为在厂商名单中而获得挂机资格。
2. 已声明 Android 应用分类时，只允许游戏分类。未声明分类时，核对应用游戏标志和 ColorOS 的 Oiface 游戏名单，命中其中一项即可。
3. 每 30 秒刷新厂商名单。进入队列、实际迁移前以及手动重挂时都会检查游戏资格。排队或挂机期间失去资格会取消排队或返回主显示屏。厂商名单读取失败时状态与日志会报告原因，暂停虚拟屏处理并继续普通保活。

启动时仍会恢复上次运行遗留的虚拟屏。返回主屏后若虚拟屏仍有活动任务，保留占位与恢复记录，稍后再释放。只有确认属于同一包、主用户和本模块显示屏的任务才可迁回。其他包的任务不会被移动或强停。

## 后台播放

- 状态显示「媒体应用放行」时，静驻不对该应用的任何进程施加静音。范围包括青播、YouTube、Telegram 的 `org.telegram.group`、`org.telegram.messenger` 和 `org.telegram.messenger.web`，以及 Android 分类为音频或视频的应用。暂停、切歌和重新创建播放服务时仍适用。
- 其他非游戏应用在系统存在活跃 MediaSession 时显示「媒体会话放行」。每轮按主用户会话所属 UID 更新。后台新建会话会解除该 UID 已施加的静音，最后一个会话失活后恢复普通规则。会话保持活跃期间即使暂停也放行。模块只查询会话所有者，不读取曲名或播放内容。
- Android 标记为游戏的应用继续后台静音。未被识别且只使用普通音轨、没有活跃媒体会话的应用仍会静音。正在后台、排队、挂机和熄屏时均使用同一判断。放行仅解除静驻自己的静音，不改系统音量或应用内的后台播放限制。
- 无卡巡检在扫描和最终复核时都保护有活跃媒体会话的 UID。仅有播放器分类或包名不豁免无卡巡检。手动划掉不在推送保护名单中的播放器仍可停止播放。

## 微信小程序

微信有最近任务时，主进程、消息推送及原有的其他辅助进程保持保活。只有归属微信且名称完整匹配 `com.tencent.mm:appbrand[0-9]+` 的容器停止额外提权，仍跟随微信的音频规则。容器编号由微信分配，一个编号可被不同小程序复用，预加载也会占用编号。模块不查询聊天记录或小程序浏览历史。

微信自身可能绑定预加载服务。即使取消静驻保活，这些容器仍可能拥有较高优先级。微信留在主屏后台时也可独立整理小程序内存。

- 微信必须在后台，只有一张存活的任务卡且顶层为微信主页。每 30 秒检查服务和 CPU 计数。微信有前台服务、容器带活动标志或焦点、进程状态不符合条件时不整理。连续观察至少 120 秒，每个采样间隔 CPU 增量不能超过 15 个时钟节拍，间隔超过 45 秒重新计时。
- 每次只处理一个进程。独立工具先校验 UID、进程名及启动时间，用 pidfd 绑定进程，仅读取映射统计。选择私有可写匿名区域中脏页至少 512 KiB 的区域，合计不足 32 MiB 时不提交。扫描后由守护进程复核前后台和进程身份，再请求内核通过 MADV_PAGEOUT 换出内存页。每批虚拟地址范围最多 32 MiB，逐批核对返回值。整理不强停微信，不冻结小程序，不解除应用自身的服务绑定。
- 本次跟踪期间每个进程成功评估一次。微信回到前台时取消仍在执行的整理任务，已换出的页由系统按需调回。下次打开小程序可能增加短暂的读取开销。系统接收回收请求后实际释放多少由内核决定，交换区仍有物理开销。
- 状态行中“小程序系统管理”表示未额外保活的容器数。日志 MINI_IDLE 表示进入整理流程，MINI_PAGEOUT 后面的 submitted 表示内核已接收建议，below_threshold 表示未达到阈值，MINI_FAILED 会保留错误信息。划掉微信最后一张任务卡后停止整理并释放托管。

## 后台巡检

启动约 30 秒后开始第一轮扫描，首次清理最早在启动约 60 秒后。手机正常唤醒时，后续自行启动的应用通常在 30～60 秒内被处理。巡检和保活共用一个守护进程，不唤醒休眠中的设备。

- 只检查主用户安装在 `/data/app/` 下的独立第三方应用。只要还有任务卡、被 ColorOS 锁定、有可见窗口或焦点，巡检就保留该应用。锁定名单来自 `/data/oplus/os/battery/recent_lock.xml`，包括默认保护项。
- 同 UID 下全部进程都必须属于普通后台服务或缓存进程，包含冻结缓存。前台服务、当前默认输入法、已配置的无障碍服务、通知监听器和始终开启的 VPN 受保护。排除推送保护名单、SmartVPN、本机厂商组件及 Magisk、KernelSU、Shizuku 和 Scene。Root 守护进程本身不属于应用 UID。
- 连续两轮的包名、UID 和 PID 集合必须相同。期间观察到卡片就取消候选。执行前重新读取锁定名单、关键服务、任务、进程和包身份。保护信息读取错误会在状态和日志中报错，清空待复核名单，下轮成功后重新计数。
- **名单外应用强停后可能中断通知、后台同步和定时任务，直到再次打开应用。** 最近任务锁定保护适用于自动巡检，名单外应用手动划掉最后一张卡片仍遵循原有清理逻辑。

**注意** 划掉 VPN 仍可能中断其服务。静驻不调整整机音量。多任务窗口、应用主动退出、锁屏、内存压力、服务端超时等都可能影响表现。虚拟屏可能增加功耗与流量。

## 状态与停用

Magisk 模块页的「操作」只显示状态。KM 推送保护表示保活和音频管理。KMS 增加手动清理强停，KMSG 另具备游戏挂机资格。具体是否在挂机及是否静音以状态列为准。系统拒绝创建或迁移时会显示「挂机失败」，详细错误见日志。

保留 0.4.3-local 的小黑盒息屏蜂窝规则。仅禁用模块不会撤销已经写入的持久设置。停用前，在手机 Root shell 执行 `sh /data/adb/modules/quiet_tasks/control.sh wake off` 取消开机恢复。如需撤销蜂窝规则，再执行 `sh /data/adb/modules/quiet_tasks/control.sh cell off`。最后在 LSPosed 停用插件，在 Magisk 禁用模块并重启。可用以下命令查看运行状态。

```sh
CTL=/data/adb/modules/quiet_tasks/control.sh
sh "$CTL" status
sh "$CTL" audit
sh "$CTL" cell status
tail -40 /data/adb/quiet_tasks/daemon.log
```

`status` 显示待复核数量及本次运行的巡检强停次数。`audit` 只读预演一次，标出范围内的候选包 CANDIDATE 和保留包 PROTECTED，不触发强停或改变候选计数。可在日志里查找 PATROL_PENDING、PATROL_CANCEL、PATROL_FORCE_STOP、PATROL_FAILED。

执行 `sh "$CTL" restore 包名` 可以恢复指定挂机任务。执行 `sh "$CTL" stop` 释放当前托管资源并停止服务。执行 `sh "$CTL" start` 启动已停止的服务。热更新后可用 `sh "$CTL" repark 包名 任务号` 将同一存活后台游戏任务重新排队，普通应用会被拒绝。模块不读取旧版 rules 名单。

## 构建与测试

构建环境为 Windows、Python 3.10+、Android Studio JBR、SDK Platform 36 和 37.0、Build Tools 36.0.0、NDK 27.2.12479018、Git Bash。默认安装路径见 [build.py](build.py)。插件编译时使用 Xposed API 82，构建脚本核对 SHA-256，不把 API 或系统桩类装入 APK。在仓库根目录打开 PowerShell 执行以下命令。

```powershell
New-Item -ItemType Directory -Force -Path tools | Out-Null
Invoke-WebRequest -Uri 'https://api.xposed.info/de/robv/android/xposed/api/82/api-82.jar' -OutFile tools/xposed-api-82.jar
python tests/run.py
python display-tests/run.py
python wake-tests/run.py
python build.py module wake
python wake-tests/control.py
```

产物为 `out/QuietTasks-PKX110.zip` 和 `out/QuietTasks-Wake-PKX110.apk`。首次构建 APK 时会在本地生成 `local.p12` 和 `local.password`，请自行妥善保存。自签名 APK 无法直接覆盖签名不同的发布版。

诊断时可单独运行 `python build.py probe measurement`。运行 `python build.py wake-device-tests` 可生成[跨应用测试对](wake-device-tests/) `out/target.apk` 和 `out/source.apk`。这些诊断工具均不打入模块。详见[测试记录](docs/verification.md)。
