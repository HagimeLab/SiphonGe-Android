# SiphonGe-Android UI 手绘贴纸风 v4（应用图标 + 界面重设计）

日期：2026-12-17
基准：`docs/UI_PLAN_v1.md`（纸白 v3 审计）→ 本轮按新应用图标升级为「手绘贴纸风 v4」。

## 1. 风格来源（应用图标）

`docs/app_icon_source.png`：Q 版猫耳灰发少女手绘贴纸。提炼出的视觉语言：

| 要素 | 取值 |
| --- | --- |
| 底色 | 暖奶油 `#FDFAF6` → 淡蓝灰 `#F4F5FD` 渐变 |
| 线条 | 粗墨黑描边 `#1B1A18`，2–3dp |
| 点缀色 | 腮红/嘴粉 `#F3A9AD`、琥珀 `#F2B84B`、淡紫灰爪印 `#B7BFD4` |
| 造型 | 圆角贴纸 + 偏移实心硬阴影（无模糊投影） |
| 情绪 | 猫头 `>_<`、白爪粉肉垫、灰色刘海 |

## 2. 图标资源清单

- `res/mipmap-*/ic_launcher.png / ic_launcher_round.png / ic_launcher_foreground.png`：432px 主图派生，角色宽度约占画布 56%，原图四周 28px 羽化融入渐变背景（脚本 `docs/icon_gen.py`）。
- `res/mipmap-anydpi-v26/ic_launcher.xml`、`ic_launcher_round.xml`（新增）：自适应图标，前景指向 `@mipmap/ic_launcher_foreground`，底色 `@color/ic_launcher_background = #FDFAF6`。
- `res/drawable-nodpi/mascot_cat.png`：吉祥物头像，Compose 内 `MascotAvatar` 复用。
- `res/drawable/ic_stat_siphon.xml`：通知栏小图标改为单色猫耳头 `> <` 线稿。
- `AndroidManifest.xml` 增加 `android:roundIcon`；旧 `res/drawable/ic_launcher_foreground.xml` 已删除。
- `res/values/colors.xml`、`themes.xml`：窗口底色 `#F7F2E8`；`MainActivity` 状态栏/导航栏浅色图标。

## 3. 主题 Token（Theme.kt v4）

- 背景：`Bg #F7F2E8`、`Surface #FFFDF8`、`Surface2 #F6F1E6`、`Surface3 #EFE9DC`、`Surface4 #E7E0D2`
- 墨色：`Ink #1B1A18`、`OnInk #FFFDF8`
- 文本：`TextMain #1B1A18`、`Text2 #57534B`、`Text3 #8B8578`
- 点缀：`Pink #F3A9AD`、`PinkDeep #D9757C`、`PinkSoft #FBE4E4`、`AmberBright #F2B84B`、`GreenSoft`、`AmberSoft`、`RedSoft`
- 语义：`Green #1B7A4A`、`Amber #9A5B00`、`Red #C8372F`（对比度修正）
- 旧常量名保留兼容，避免大范围改动风险。

## 4. 组件重设计（SiphonApp.kt）

- **贴纸卡 `surfaceCard`**：非描边模式裁圆角 + 底色；描边模式 `drawBehind` 偏移 3dp 画 `Ink` 硬阴影 + 2dp 墨描边。卡片圆角统一 22–24dp（HeroCard 24dp + 4dp 硬阴影）。
- **浮层 `stickerPopup(28dp)`**：6dp 墨色硬阴影 + 3dp 描边；居中弹窗（隐私政策 / 订阅 / 确认 / 导入）全部切到 `tween(250, PopIn)` 入场、200ms 退场、遮罩 0.5。
- **底部浮层 `sheetSurface(30dp)` + `sheetDrag`**：节点浮层与断开确认接入下拉关闭，位移 ≥ 20% 高度或速度 ≥ 600px/s 提交，否则弹簧回弹；顶部 42×5dp 墨色拖拽把手。
- **IosSwitch**：58×38 胶囊、2dp 墨描边，开态轨道粉色，28dp 拇指带墨描边，按压放大到 34dp。
- **ModeSegmented**：50dp 高、墨描边 + 硬阴影，指示块弹簧迁移。
- **DockTabBar / ActionPill / FilterChip / SearchField / NodeRow / SubRow / HubChip / TestButton**：统一墨描边 + 硬阴影 + 圆角放大；按压态 `pressScale` 改为挤压式 squash。DockTabBar 采用悬浮胶囊布局：叠在页面内容之上，左右各 26dp 留白、底部 16dp 悬浮间隙，最大宽 340dp，圆角 30dp，5dp 硬阴影；页面列表底部留白 132dp 避免内容被胶囊遮挡。
- **吉祥物**：顶栏 `MascotAvatar(44dp)`、HeroCard 状态头像、空状态 54dp 头像 + 淡紫灰 `PawPrint` 爪印；订阅图标改用 `MascotAvatar`。
- **Toast**：顶部居中滑入，墨色胶囊 + 3dp 粉色硬阴影 + 粉色圆点，停留 2.5s。

## 5. 高级交互

- **Swipe Confirm（断开确认）**：轨道 2dp 墨描边，位移 ≥ 0.85 或速度 ≥ 600px/s 即提交，弹簧 260/18 风格收尾，未达阈值弹回。
- **Done Burst（导入成功）**：`DoneBurstBadge` — 按钮收为墨色圆徽 + 粉色描边，`AnimatedCheck` 描勾后 7 粒粉色粒子径向弹开淡出，约 480ms。
- **DropdownMenu**：透明容器 + 内嵌 `stickerPopup(20dp)` 贴纸卡，修复了墨色 `drawBehind` 覆盖容器导致的深底深字问题。
- **设置行**按压态改为 `PinkSoft`。

## 6. 验证

- 构建：Gradle 8.9 + JDK 17 `assembleDebug` 通过（仅保留既有 2 条弃用警告）。
- 真机（设备 16861882744789）：安装成功；临时关闭 `FLAG_SECURE` 截图后已恢复并重新构建安装。
- 截图见 `test-evidence/2026-12-17_ui_v4/`：概览未连接/已连接、设置、订阅弹窗、节点浮层、下拉关闭回退、加号菜单、导入弹窗。
- 已验证交互：节点浮层下拉关闭、模式切换、订阅弹窗、加号菜单、导入弹窗入场与表单布局。
- 遗留 / 说明：`03_overview_connected` 为真实连接后截图；`DoneBurstBadge` 与 `SwipeConfirm` 速度提交逻辑以真机短暂交互确认，未做慢动作逐帧录制。

## 7. v5 动效重设计 + 开关卡顿治理（2026-12-17 同日续）

### 7.1 动效（参考 `mobile-advanced-interaction`）

- **IosSwitch → Drag Stretch + 手动状态机**：`awaitEachGesture` 自管手势——点按即切换；横向拖动跟手（`dragPos` 直写状态、无过渡），速度驱动拉伸（`|v|×0.00022`，上限 ±0.18，纵向压扁 0.45）；松手按 **行程 ≥45% 或速度 ≥500px/s（OR）** 提交，否则弹簧（0.56 / 340）弹回。`checked` 上升沿在拇指内描勾（`AnimatedCheck`）+ `PinkDeep` 波纹环（`drawBehind`）扩散；`pending` 时琥珀轨道 + 呼吸脉冲。
  - 手势协程用 `rememberUpdatedState(checked/onToggle)` 读最新值，避免 `pointerInput(Unit)` 捕获首次组合的旧状态。
- **HeroCard**：状态文字 `AnimatedContent` 纵向滑入；连接成功吉祥物摇摆（-11°→8°→-4°→0）+ 缩放弹跳，卡片 pop 1→1.016→1（断开 0.986→1）；`connecting` 时卡片内一条琥珀扫光条（`AnimatedVisibility` + 无限平移）。
- **ModeSegmented / DockTabBar**：指示块与底栏胶囊改 `graphicsLayer translationX`，切页时 `stretch` 压扁回弹（0.22 / 0.2）；底栏选中图标 0.9+0.15×lift 过冲。
- **浮层**：`sheetDrag` 拖过 30% 高度进入 0.4 系数橡皮筋；NodePicker / SwipeDisconnect 遮罩随 `dragY/sheetH` 渐隐（`drawBehind`，不再整层闪烁重建）；`SwipeConfirm` 拇指 `graphicsLayer translationX` + 拉伸胶囊，文案阈值与提交阈值对齐 0.85。
- **BreathingDot**：状态变化时呼吸 3 拍（480ms×2×3）后静息——不再用无限动画。

### 7.2 开关卡顿治理（真机 720×1600 / Android 10 / 60Hz）

根因与修复：

| 现象 | 根因 | 修复 |
| --- | --- | --- |
| 整树每秒重组 10 次 | 服务统计线程每 100ms 推主 state | 拆出 `VpnRates` 独立 5Hz 流（`VpnStateHolder.rates`），主 state 只在秒边界更新；`RateRow` 叶子节点单独订阅 |
| 首次点开卡在 UI 线程 | `SiphonVpnService.onCreate` 主线程直调 `Bridge.init`（加载 Go .so） | 排进 worker 线程 |
| 组合期跨 JNI | Overview/Settings `remember{ Bridge.upstreamDNS() }`、`Bridge.version()` | `produceState + withContext(IO)` |
| 开关动画每帧重测布局 | `offset/size` 动画 | 全面改 `graphicsLayer` / `drawBehind`，拖拽期零测量 |
| 静止时也 60fps 重绘 | `IosSwitch` 内 `rememberInfiniteTransition` 常驻组合；`BreathingDot` 无限呼吸 | 条件组合（仅 pending 时挂）+ 呼吸改为有限 3 拍 |
| 速率数字被截断（「↓ 0 .」） | `RollingNumber` 高频下容器宽度补间未跑完 | `fast` 模式不做 `animateContentSize` |

### 7.3 真机复测（gfxinfo，安装后热态）

| 窗口 | 帧数 | p50 | p90 | p99 | Slow UI |
| --- | --- | --- | --- | --- | --- |
| 开启（0–6s，含入场动效） | 203 | 10ms | 36ms | 93ms | 14 |
| 关闭（0–4s） | 114 | 18ms | 25ms | 89ms | 5 |
| 连接稳态（4–8s，无流量） | 0 | — | — | — | 0 |

对照基线：开启 160 帧 / 37.5% janky / p99 400ms / Slow UI 27；断开 68 帧 / p99 150ms。冷启动首次连接仍有一次性加载尖峰（.so 首次加载，p99 ~400ms），后续均为热态。

### 7.4 真机交互验证（设备 16861882744789）

截图见 `test-evidence/2026-12-17_ui_v5_motion/`：

- `11_short_drag_cancel.png`：短滑（<45%）取消，保持未连接。
- `12_drag_right_connected.png`：右拖开启 → 已连接，粉色开关 + 对勾，详情无残留。
- `13_tap_disconnect.png` / `20_tap_off_1_5s.png`：点按断开 → 未连接。
- `21_tap_on_1_5s.png` / `17_tap_on.png`：点按开启 → 1.5s 内已连接，速率数字完整不裁切。
- `23_drag_left_off.png`：连接态左甩断开 → 未连接。
- 收尾已恢复 `MainActivity` 的 `FLAG_SECURE` 并重新构建安装（截屏输出为空，防截屏生效）。
## 8. 流量图表重做 + 日志贴纸卡片（2026-12-19）

### 8.1 流量波状图（`ui/Charts.kt` · `TrafficTrend` / `nicePeak` / `TrafficChart`）

旧图问题：EMA 平滑把小抖动抹平成「大山峰」、纵轴无刻度（3 B/s 也能拉满半屏）、灰虚线网格 + 细线 + 灰圆点与手绘贴纸风脱节、无卡片容器。

- **采样**：`SiphonApp` 改订 `VpnStateHolder.rates`（5Hz 窗均值），每 1 秒累计求真实均值再 `TrafficTrend.push(down, up)`；未运行时清零。`TrafficTrend` 变为 28 点纯滑窗（去掉 EMA / 补帧 / `lastTick`）。
- **量程**：`nicePeak(v)` 从 1024 B/s 起按 ×2 档取 ≥`v×1.10` 的满格值，下行/上行共用同一把尺；量程上升 320ms、下降 1800ms，尖峰滑出窗口时曲线不会跟着缩。
- **视觉**：自包含贴纸面板（16dp 圆角、`Surface2` 底、1.5dp 墨描边、12/9dp 内边距）：顶部图例用线段色块「▬ 下载 ▬ 上传」（墨 3dp 粗线 / 粉 2dp 细线，与画布里的线一一对应）… 右侧「峰值 X/s」（窗口内真实最大值）；绘图区 68dp，顶部留 16dp 标满格量程（直接写在最高那条虚线上方），网格简化为满格线 + 半格线两条墨色低透明虚线 + 一条实基线；下载=墨色 2.6dp 实线 + 线下粉色渐变填充，上传=`PinkDeep` 2dp 实线；末端白底墨圈/粉圈圆点（贴纸式）+ 垂到基线的虚线，两条线贴合时上传点自动上让 9dp 保证两点可辨；底部时间轴「-28 秒 / -14 秒 / 现在」三档；空数据显示居中「等待流量… / 未连接」（垫 `Surface2` 底让开中线虚线），右上角峰值显示「—」。
- **滚动**：保留 1 秒时段平移（`withFrameNanos` + `slideNow`），坐标域改为在画布内缩进 `padX=8dp`（`x = padX + plotW*(i+slideV-1)/(n-1)`）：新样本直接落在右缘，末端圆点始终完整可见，不再被裁成半圆弧。
- 调用点：`HomeScreen.HeroCard` 中直接 `TrafficChart(down, up, active=connected, Modifier.fillMaxWidth())`，去掉旧的 `Box(54dp)+bottomInset`。

### 8.2 日志卡片（`ui/LogsScreen.kt` · `LogRow`）

裸文本行改为贴纸小卡：`Box(padding h20,v5) → surfaceCard(radius=16dp, color=…) .padding(h12,v10)`。

- 头部行：1.5dp 墨圈级别圆点（error=Red / warning=Amber / info=Text3）+ 时间 `dataStyle(11, Text3, Medium)` + `[模块]` 正则拆出的标签胶囊（`Surface2` 底 + 墨描边 7dp 圆角）+ warning/error 级别徽章（`AmberSoft`/`RedSoft` 底 + 描边 11sp Bold）。
- 正文 13sp/19sp 默认无衬线（error Medium）。
- **坑**：`surfaceCard` 的墨色硬阴影 `drawBehind` 与卡片同矩形，卡片底色必须是**不透明**的——error 用 `lerp(Surface, RedSoft, 0.65f)`（曾用 `RedSoft.copy(alpha=0.42f)` 导致整卡透墨发灰）。

### 8.3 真机验证（`test-evidence/2026-12-19_chart_logs/`）

- `03_connected_7s.png` / `14_connected.png` / `15_after_ping.png` / `17_chart_fixed.png`：连接后新图表——图例、满格 8.0/16.0 KB/s、墨线+粉线+粉填充、末端圆点完整。
- `16_logs_fixed.png`：日志贴纸卡片，DNS 错误卡为不透明浅粉底，文字清晰。
- 收尾已恢复 `MainActivity` 的 `FLAG_SECURE` 并重新构建安装（`screencap` 输出 0 字节，防截屏生效）。

## 9. 控制中心快捷磁贴（2026-12-19）

`SiphonTileService`（`android.service.quicksettings.TileService`）把代理启停搬到下拉控制中心，无需展开 App。

- **入口**：控制中心编辑面板「按住并拖动即可添加图块」中新增「SiphonGe 代理」，磁贴标签 `SiphonGe`，图标 `drawable/ic_tile_siphon.xml`（与状态栏同源的猫耳头 `> <` 线稿，单色白）。
- **状态**：收起时 `ACTIVE` 绿色（已连接 / 连接中），`INACTIVE` 灰色（未连接）；API 29+ 带副标题「已连接 / 连接中… / 未连接」。展开面板期间订阅 `VpnStateHolder.state` 实时刷新，与主界面开关同源。
- **点击**：未连接 → 已授权 VPN 时直接 `startForegroundService(ACTION_START)`，不打开 App；未授权 / 首次使用或系统拦截后台 FGS → `startActivityAndCollapse(MainActivity + EXTRA_AUTO_CONNECT)`，由 `MainActivity.handleTileAutoConnect()` 走通知权限 + VPN 授权 + 连接（`onCreate` / `onNewIntent` 都处理，标记消费一次）。已连接 / 连接中再点 → `ACTION_STOP`，与主开关「再点即取消」一致。
- **清单**：`<service android:name=".SiphonTileService" android:permission="android.permission.BIND_QUICK_SETTINGS_TILE" android:exported="true">` + `QS_TILE` intent-filter + `TOGGLEABLE_TILE` meta-data。
- **真机验证**（设备 16861882744789，Android 11，`test-evidence/2026-12-19_tile/`）：`04_qs_retry.png` 未连接灰色磁贴；`06_click_9s.png` 点击后变绿并出现「此设备已连接到 SiphonGe」；`09_qs_off_again.png` 再点变灰、`dumpsys activity services` 中 VPN 服务为 0；`--ez auto_connect true` 冷/热启动均能自动连接（日志 `SiphonTile: AUTO_CONNECT consumed`）。

### 9.1 磁贴 / 通知图标改用吉祥物手绘线稿（2026-12-19 续）

- 旧图标是简化的「猫耳头 + > <」线稿；现改为与启动图标同源的 Q 版「>< 猫耳少女」整幅线稿（用户提供的透明底白色线条 PNG）。
- 生成方式：`docs/icon_trace.py` 自动描摹——alpha 取线条 → 裁包围盒 → 缩到工作分辨率 420px → `MaxFilter(7)` 膨胀加粗（线宽 1.5%→≈3%，24dp 下约 0.65dp 不掉灰）→ 网格边界取闭合轮廓 → RDP 简化 → viewport 48 的 `drawable/ic_mascot_line.xml`。`docs/icon_preview.py` 可渲染 240/120/72/48 多尺寸联系表核对。
- **坑**：所有轮廓必须合并进**同一条 `<path>`** 再 `fillType="evenOdd"`；拆成多条 path 时 Android 逐条 source-over 叠画，孔洞被填实成一坨白块（真机首次安装即翻车，改单 path 后恢复线稿）。
- 引用点：`SiphonVpnService.notification()` 的 `setSmallIcon`（通知小图标 / 状态栏）、`SiphonTileService` 的 `tile.icon` 与 Manifest 磁贴 `android:icon`；旧 `ic_stat_siphon.xml`、`ic_tile_siphon.xml` 已删除。App 内头像仍用彩色 `mascot_cat.png`。
- 真机截图：`test-evidence/2026-12-19_tile/14_qs_connected_newicon.png`（绿色磁贴内的线稿）、`15_notif_newicon.png`（通知卡片 + 状态栏小图标）、`zoom_icons.png`（放大对照）。
