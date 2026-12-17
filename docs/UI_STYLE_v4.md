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
- **DockTabBar / ActionPill / FilterChip / SearchField / NodeRow / SubRow / HubChip / TestButton**：统一墨描边 + 硬阴影 + 圆角放大；按压态 `pressScale` 改为挤压式 squash。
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