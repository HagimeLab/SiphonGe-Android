# SiphonGe-Android 前端 UI · 图标 · 显示界面 分析与规划

> 版本：v1（2026-12-17）
> 范围：`app/src/main/java/com/hagimelab/siphon/`（Compose UI）、`res/`（图标 / 主题资源）、
> `test-evidence/2026-12-17_v0.5.0` 真机截图与测试报告。
> 基线版本：v0.5.1（versionCode 7），Theme.kt「纸白仪表盘 · v3」。

---

## 0. 结论速览

- **方向不用推翻。** 单色「纸白 / 墨块」体系 + 手绘线性图标 + 克制的动效已经在真机上形成稳定气质，问题不在审美，而在**没有沉淀成可复用的规则**。
- 主要问题集中在五处：
  1. **Token 失守**：15 种字号、17 种圆角、无统一 Icon 尺寸/描边规则，设计稿只存在于代码里。
  2. **概览层级过载**：一张 HeroCard 同时承担状态、出口节点、IP 画像、实时速率、曲线、累计指标，其中「IP 画像」用红 / 琥珀 / 绿三色与延迟色抢语义。
  3. **图标不成体系**：仅 16 个 Canvas 图标、无 `contentDescription`、描边不随尺寸缩放；启动图标仍是蓝盾闪电，与 UI 断代。
  4. **大屏 / 横屏无适配**：1600×720 横屏下卡片和底部 dock 全部拉满整宽，信息密度崩塌。
  5. **可访问性空白**：全应用 0 个语义描述，48 处 `clickable(indication = null)` 无热区兜底，部分 meta 文本对比度仅 2.4:1。
- 建议策略：**先收 token、再重排概览、再补图标与品牌、最后做自适应与双主题**；不要回退到深色 / 青柠（README 仍停在该版描述），不要引入渐变 / 玻璃拟态 / 第四个 Tab。

---

## 1. 现状盘点

### 1.1 信息架构

| 层级 | 当前实现 | 代码位置 |
| --- | --- | --- |
| 底部导航 | 3 Tab 悬浮胶囊 Dock：概览 / 日志 / 设置（选中态为墨色填充块 + 弹簧位移） | `SiphonApp.kt` L3050–3136 `DockTabBar` |
| 概览页 | TopBar（标题 + 「N 节点 · 规则模式」 + 圆形 `+` 菜单）→ HeroCard → 模式三段 → 当前订阅卡 → 运行配置卡 | `OverviewScreen` L1252–1345 |
| 节点选择 | 占屏 92% 的底部浮层，内含搜索、分组 chips、节点列表 | `NodePickerSheet` L3458 |
| 订阅管理 | 底部浮层，卡片列表 + 「当前」墨块 + 刷新 / 删除 | `SubscriptionSheet` L3319 |
| 导入订阅 | 居中弹窗（max 440dp，圆角 26dp） | `ImportSheet` L3791 |
| 断开确认 | 底部浮层 + `SwipeConfirm` 滑动轨道（阈值 85%） | `SwipeDisconnectSheet` L4778 |
| 隐私政策 | 居中弹窗（max 440dp） | `PrivacyOverlay` L2873 |
| 扫码导入 | 全屏 CameraX 预览 + 扫描框 | `QrScanSheet` L4442 |

**文档漂移**：`README.md`「界面」章节仍写深色 `#0B0D0F` / 青柠 `#C2F05B` 与「四页控制台（概览 / 节点 / 日志 / 设置 + 浮动 TabBar）」；实际是纸白浅色、3 Tab、节点为底部浮层（`Theme.kt` L15–28）。

### 1.2 设计 Token 审计（源码实测）

| 维度 | 规范声明 | 实际使用 | 判定 |
| --- | --- | --- | --- |
| 字号 | 六档 30 / 25 / 20 / 16 / 14 / 12 + 数据 19 / 13 / 12 | SiphonApp.kt 出现 **15 种** `fontSize`：10.5 / 11 / 11.5 / 12 / 12.5 / 13 / 13.5 / 14 / 14.5 / 15 / 16 / 17 / 26 sp，另有多套 `dataStyle(size)` 散值 | 失守 |
| 圆角 | `Theme.kt` Shapes：8 / 10 / 16 / 20 / 28 | 裸 `RoundedCornerShape` **17 种**：14dp×16、16dp×11、26dp×6、20dp×6、18dp×6、9 / 11 / 12 / 15 / 17 / 19 / 21 / 24 / 7 / 2 dp | 失守，14dp 成了事实默认值 |
| 颜色 | `Theme.kt` 集中定义常量（Bg #F3F4F6、Surface #FFF、Ink #101316、Text1-3、Green #1B8A4B、Amber #B8760A、Red #C93B27 等） | SiphonApp.kt 无硬编码十六进制（好）；`Color.White / Black / Transparent` 直接使用 25 处（遮罩、阴影、曲线端点） | 基本达标 |
| 动效 | `EaseOut = CubicBezierEasing(0.22, 1, 0.36, 1)` | 弹簧参数散落 `dampingRatio 0.66–0.9 / stiffness 320–520`，无档位常量 | 需收口 |
| 图标 | 注释称「24 网格、1.8 描边、圆端帽」 | `AppIcon` 16 种；**`strokeWidth.toPx()` 不随图标尺寸缩放**——14dp 图标笔画占比比 20dp 重 43%，小图标显重 / 发糊 | 需修正 |
| 主题 | 仅浅色一套 | `Theme.kt.dark.bak` 为历史深色版，无暗色主题开关 | 缺失 |
| 代码组织 | — | `SiphonApp.kt` 单文件 **5089 行 / 214 KB**，约 70 个 Composable；源码目录残留 4 个备份：`SiphonApp.kt.bak_chart`、`.bak_nav`、`.bak_task3`、`Theme.kt.dark.bak`；L3697 有 `}@Composable` 粘连 | 需拆分 |

**对比度核算（WCAG 2.1，基于 Theme.kt 现值）**：

| Token | 色值 | 对 #F3F4F6 背景 | 对 #FFF 卡片 | 结论 |
| --- | --- | --- | --- | --- |
| Text1 #101316 | 墨黑 | ≈ 17:1 | ≈ 19:1 | 通过 |
| Text2 #5C6771 | 中灰 | ≈ 5.3:1 | ≈ 5.8:1 | 通过 |
| Text3 #97A1AA | 浅灰 | **≈ 2.4:1** | **≈ 2.6:1** | 不通过（被 12sp meta 大量使用） |
| Green #1B8A4B | 状态绿 | **≈ 4.0:1** | **≈ 4.4:1** | 小字不通过 |
| Amber #B8760A | 状态琥珀 | **≈ 3.4:1** | **≈ 3.7:1** | 小字不通过 |
| Red #C93B27 | 错误红 | ≈ 4.6:1 | ≈ 5.1:1 | 刚过线 |

> 修正建议：Text3 → `#5F6975`（≈ 5.1:1）；Green → `#157A3F`（≈ 4.9:1 / 白底 5.4:1）；
> Amber → `#955700`（≈ 5.3:1 / 白底 5.8:1）；Red 保持。另留一个非文本装饰灰 `#8A939C` 专供分隔 / 图标。

### 1.3 截图与真机问题清单

来源：`test-evidence/2026-12-17_v0.5.0/`（SMK 冒烟、FUN 功能、CPT 兼容性用例截图）。

**P0 — 阻断体验**

1. **横屏无约束**（`CPT/TC-CPT-05_landscape.png`）：1600×720 下 HeroCard 横跨整屏，底部 dock 拉成约 1400dp 的长条，概览「当前订阅」以下全部沉底；`MainActivity` 用 `configChanges="orientation|screenSize"` 锁单栏，无 `WindowSizeClass` / `maxWidth`。
2. **出口 IP 画像语义打架**（`SMK/TC-SMK-01_connected.png`）：同一块内「机房 IP」琥珀标签 +「纯净度 55%」红字 + 红色进度条同时出现，与延迟 >500ms 的红色、错误红完全同色；用户第一眼会把正常机房节点误读为「告警」。且 `EgressBlock` 的 `kindColor`（proxy→Red / hosting→Amber / 住宅→Green）把**属性**当**状态**着色。
3. **节点列表辨识度低**（`TC-FUN-14_auto_group.png`、`TC-FUN-13_speedtest_running.png`）：63 项单行标题截断为「新加坡01-0.1倍 | 电信联通…」，尾部差异化信息被砍；副行「VLESS」全大写占一整行信息量低；无排序、无地区徽标（`stripEmoji` 把国旗全部剥掉）；「超时」与未测「--」同为灰点灰字；打开时不定位到当前项。
4. **可访问性几乎为零**：全工程 `contentDescription / semantics / Role.` 命中 1 处；48 个 `clickable` 全部 `indication = null`（靠 `pressScale` 提供视觉反馈，但 TalkBack 读不出 Canvas 图标、开关、分段）；多个触控目标 < 48dp（关闭 34–36dp、删除 34dp、`TestButton` 40dp、`FilterChip` 34dp、`ActionPill` 40dp）。
5. **启停状态在两态间跳变**：未连接时 HeroCard 主标题是「当前流量走向 / 直接连接」，已连接后同一位置变为「出口节点 · 节点选择 / 节点名」；连接中 / 断开中只有 12sp 文案 + 呼吸点，没有页面级反馈；错误 Toast 2.2s 消失且不可回看（`LaunchedEffect(toast) { delay(2200) }`）。

**P1 — 一致性与信息架构**

6. **浮层容器不统一**：节点 / 订阅 / 断开 = 底部 sheet（圆角 28 顶部 / 26 断开）；导入 / 隐私 = 居中弹窗（26 圆角）；扫码 = 全屏。同属「选择 / 确认」却三种形态，入场动画参数也各不相同（`spring(0.82, 420)` / `spring(0.9, 340/360)`）。
7. **设置页过薄**：共 3 组 6 行（配置 / 连接 / 关于），缺「外观（主题 / 字号）」「通知」「订阅管理入口」「日志导出」「未实现能力（断线保护 / 分应用代理）的置灰说明」；「上游 DNS」一行实际可点=复制，却与不可点行混排；危险操作「断开连接」和普通行只靠红字区分。
8. **日志页密度低**：13sp 等宽 + 62dp 时间列，360dp 宽每行约 20 字，一条「健康检查」折 3 行，首屏仅见 5 条；1.5s 轮询刷新无「暂停」；内核日志里的 emoji（如 ♻️）被直接渲染成彩色图形，破坏单色；无关键字搜索；时间列 11sp 已低于 12sp 下限。
9. **打开浮层时底层露出过多**：`recede` 只缩 3.5% / 降透明度 26%，遮罩 0.34 黑下仍能看清曲线与节点名（`TC-FUN-13_after_switch_back.png`）；FLAG_SECURE 只防截屏不防旁人视线。
10. **空态 / 异常态不完整**（`SMK/TC-SMK-01_after_install.png`）：未导入订阅时顶部仍显示「0 节点 · 规则模式」，运行配置是「0 / 0 / 0 + 1.1.1.1」的无效数据，没有「导入订阅」主 CTA；连接异常（节点不可用）只落在 HeroCard 一行小字。

**P2 — 细节**

11. 数字排版不统一：`HeroMetric` 为防挤压把 `117.1KB` 去掉空格，其它位置仍 `265 ms`、`64 节点` 混排；`InlineTag` 10.5sp 低于 12sp 下限；`SpeedReportCard` 的 26sp 大数字绕开 `titleStyle()`。
12. 文案：「64 节点 · 规则模式」与模式三段里的「规则」重名，且 `modeLabels` 的「规则模式」是拼接出来的；未连接时的「直接连接」容易与模式「直连」混。
13. 测速汇总卡 `SpeedReportCard` 6.5s 自动消失，无历史入口（`LaunchedEffect(speedReport) { delay(6500) }`）。
14. 顶栏 `+` 菜单三项（订阅链接 / .yaml 文件 / 扫码导入）设计 OK；但「节点」入口隐在「运行配置」卡右上角，HeroCard 节点名本身不可点。

---

## 2. 目标与设计原则

**产品定位**：单用户、工具型、单手操作、状态一眼可读——「一块安静精准的仪表」，而不是社交 / 内容型 App。

1. **状态优先**：一屏只有一个主状态（已连接 / 未连接 / 连接异常）；语义色只服务于主状态与延迟，其余一律中性。
2. **一屏一焦点**：概览 3 秒内回答四个问题——通了吗？走哪？多快？用了多少？其余信息下沉或折叠。
3. **体系先于组件**：先落 token（色 / 字 / 圆角 / 间距 / 动效 / 图标），组件只消费 token，不再出现裸数值。
4. **浅色默认，暗色一等公民**：双主题共用同一套语义 token，不各写一套色值。
5. **自适应与可访问性是验收项**：不是「以后再说」，每个 PR 都要过 360dp / 横屏 / 1.3x 字体 / TalkBack 四项。

---

## 3. 规划

### 3.1 Design Token 2.0（`ui/theme/`）

**颜色**：在 `Theme.kt` 常量基础上抽成语义命名并挂到 `CompositionLocal`（`SiphonColors`），浅 / 暗两套只换值：

| 语义 | Light（纸白） | Dark（石墨，取自 `Theme.kt.dark.bak`） |
| --- | --- | --- |
| bg / surface / surfaceRaised / surfaceSunken | #F3F4F6 / #FFFFFF / #FAFBFC / #EDEFF2 | #0B0D0F / #14171A / #1C2024 / #101316 |
| ink / onInk / onInkMuted | #101316 / #FFFFFF / #9AA4AE | #ECF0F1 / #0B0D0F / #8A939C |
| text1 / text2 / text3 | #101316 / #5C6771 / **#5F6975** | #ECF0F1 / #AAB3BC / #8A939C |
| hairline / hairlineStrong | 0x14000000 / 0x26000000 | 0x14FFFFFF / 0x26FFFFFF |
| status ok / warn / err | **#157A3F / #955700 / #C93B27** | #7FD3A6 / #EFC06B / #F2A08F |
| tag 中性（新增） | 底 #EDEFF2 / 字 #5C6771 | 底 #1C2024 / 字 #AAB3BC |

- 新增 `tag` 中性色，专供「机房 IP / 住宅 IP / 远端 / 本地 / 协议名」等**属性标签**，把属性从语义色中彻底拿出来。
- 延迟三档保持 `<200 ok / <500 warn / ≥500 err / 未知 中性`，仅用于延迟数字与圆点，不再复用给其他元素。

**字号**（Type.kt，7 档 + 等宽 4 档，禁止在业务代码写裸 `fontSize`）：

| 档位 | 字号 / 行高 | 用途 |
| --- | --- | --- |
| Display | 30 / 36 SemiBold | 页面主标题 |
| Title | 24 / 30 SemiBold | 测速汇总大数字、弹层主标题（替代 26 / 20） |
| Headline | 20 / 26 SemiBold | Hero 节点名 |
| Section | 16 / 22 SemiBold | 卡片标题 |
| Body | 14 / 20 | 正文、行标题 |
| Meta | 12 / 16 | 副标题、说明、徽标 |
| Micro | 11 / 14 | 仅限分组标题竖排 / 极小徽标（"当前"角标） |
| Mono | 19 / 15 / 13 / 11 | 仅数字、地址、日志、时间戳 |

**圆角**（Shape.kt，6 档）：`2`（发丝条）/ `8`（Tag）/ `12`（字段、内嵌块）/ `16`（按钮、行）/ `20`（卡片）/ `28`（浮层、弹窗），胶囊 = 高度一半。删除 7 / 9 / 11 / 14 / 15 / 17 / 18 / 19 / 21 / 24 / 26 等散值。

**间距**：4pt 栅格常量 `Spacing = 4 / 8 / 12 / 16 / 20 / 24 / 32`，页面水平边距统一 20dp。

**动效**（Motion.kt，3 档 + 降级）：
- `Micro`：120–180ms，按压缩放 / 颜色切换；
- `Standard`：220–280ms `EaseOut`，出现 / 展开 / 页面转场；
- `Spring`：统一 `dampingRatio 0.8 / stiffness 380`，浮层入场、滑块、胶囊位移；
- 读取系统 `Settings.Global.ANIMATOR_DURATION_SCALE == 0` 或无障碍减弱动效时：停掉循环脉冲（呼吸点 / pending / 测速脉冲），转场降为淡入。

### 3.2 信息架构与导航

- **保留 3 Tab**（概览 / 日志 / 设置）。理由：节点选择是高频动作但不是目的地，底部浮层更符合单手操作；第 4 个 Tab 会稀释 dock 单格宽度（当前 54dp 墨块胶囊）。
- **节点入口显性化**：HeroCard 的节点行右侧加 chevron，整行可点直接打开 `NodePickerSheet`；「运行配置 → 节点 >」保留作次级入口。
- **浮层容器统一为底部 sheet**：节点、订阅、导入、断开确认、隐私、测速报告统一 `SiphonSheet`（顶部 28 圆角、6dp 拖柄、`spring(0.8, 380)` 入场）；宽屏（≥600dp）自动收敛为 max 560dp 居中。扫码保留全屏（相机预览不适合 sheet）。
- **全局状态反馈**：
  - 连接中 / 正在断开：HeroCard 边框改为 1dp 进度描边（沿圆角走），开关拇指保持「意图态」；
  - 错误类提示：从 Toast 升级为可停留的 Inline Banner（标题 + 可复制详情 + 关闭），Toast 只用于成功 / 信息类。

### 3.3 屏幕级重排

#### 概览（核心）

HeroCard 从 5 层信息压回 3 层：

1. **状态行**：呼吸点 + 状态字 + 计时 + 青柠……不，墨色开关（保留现有动效）。
2. **出口行**（可点）：组名小字 + 节点名（20sp Headline，2 行内）+ 延迟徽标 + 右侧 chevron。未连接时显示「未接管 · 流量直连」+「去连接」轻提示，不再复用「出口节点」标题。
3. **速率区**：下行大数字 + 上行小数字 + 20s 平滑曲线（保持墨实线 + 灰虚线；补峰值刻度与「20s」时间标注；空数据时显示基线而不是一片空白）。

下沉与合并：

- **出口 IP 画像**：从 HeroCard 中拆出为独立的紧凑一行（「出口 IP 176.34.39.96 · JP Tokyo · Amazon」，第二行中性 Tag「机房 IP」+ 文案「纯净度 55」；**去掉红 / 琥珀 / 绿三色进度条**，纯度只用单色细条或文本，并标注「第三方估算，仅供参考」）。失败态显示「重试」按钮而不是整块变灰。
- **累计三指标**：降为一行 meta「累计 ↓117.1KB ↑9.8KB · 连接 17」，与卡片底部发丝线合并。
- **卡片合并**：把「当前订阅卡」与「运行配置卡」合并为一张「运行配置」卡：
  - 上半：当前订阅名 + 来源 Tag（远端 / 本地）+ 切换 chevron + 节点数 / 更新时间；
  - 下半：节点 / 分组 / 规则三列小统计 + 上游 DNS / FakeIP 两列；
  - 整卡点击进入订阅浮层，右上一个「节点 >」直达节点浮层。
- 首屏模块数：5 → **4**（HeroCard、模式三段、运行配置合并卡）+ 底部 dock；首屏留白不超过 1 屏。
- **首次启动空态**：HeroCard 内出现主 CTA「导入订阅」大按钮 + 次按钮「扫码导入」，去掉 0 / 0 / 0 与默认 1.1.1.1 的无效数据。

#### 节点选择浮层

- **行结构**（两行）：
  - 主行：节点名（保留完整，允许 2 行或中间省略，优先保尾部倍率 / 地区词）+ 右侧延迟（等宽 13sp + 圆点）或「测速中」脉冲；
  - 副行：地区码徽标（`SG` / `JP` / `US`，从节点名中的国旗 emoji 或常见城市词映射，取代 `stripEmoji` 一剥了之）+ 协议名（11sp 灰）+ 倍率（可解析时显示 `0.1×`）。
- **顶部工具条**：分组 chips → 排序切换（默认 / 延迟升序）→「只看可用」开关；测速完成后出现一次性「按延迟排序」提示条。
- **状态规范**：超时 = 红点 + 红字「超时」；未测 = 中性灰「--」；测试中 = 琥珀脉冲点；当前选中行 = Ink 填充 + 对勾 + 右侧「当前」；
- **首项「自动选择」吸顶**；打开浮层自动滚动到当前选中项；搜索框保持（>6 项出现），占位文案「搜索节点 / 地区 / 协议」。

#### 日志

- 顶部：标题 + 条数 + `复制` 药丸；新增**搜索**（可折叠，匹配正文）与**暂停 / 继续**按钮（暂停后冻结刷新与滚动位置）。
- 行：时间戳 11sp 等宽、`color = Text3→新灰`，固定 56dp；级别竖条 2×20dp（保持）；正文 12.5sp 等宽、行高 18sp；单行最多 2 行，点开展开全文（行内手风琴）。
- **emoji 清理**：渲染层把内核日志中的表情符号（`0x1F000–0x1FAFF` 等）替换为 ASCII 标签，例如 `♻️` → `[auto]`，保持单色。
- 过滤 chips 保留（全部 / 信息 / 警告 / 错误 + 计数）；空态卡保留。
- 实时刷新 1.5s 改为「仅允许新日志插入顶部且不顶动当前滚动」，用户上滑后自动暂停。

#### 设置

- 重排为四组（每组一张卡）：
  1. **通用**：外观（主题：跟随系统 / 浅色 / 深色）、字号（标准 / 大）；
  2. **连接**：路由模式默认值、上游 DNS（副标题写明「点击复制」）、重置连接、断开连接（红字 + 独立行，与重置连接隔 24dp）；
  3. **配置**：订阅管理（进入订阅浮层）、重载配置、导入订阅；
  4. **关于**：客户端版本、内核版本、隐私政策、开源许可、日志导出。
- 行规范：最小高 56dp；标题 15sp Medium（Body+1 或 Section 15）、副标题 12sp Meta、右侧值 13sp 等宽、chevron 16dp。
- 未实现能力（断线保护 / 分应用代理）在有产品结论前以置灰行 + 「即将支持」Tag 呈现，不占主流程。

#### 订阅 / 导入

- 订阅行：左绿点 + 名称（14.5→15sp）+ 元信息（节点数 · 分组数 · 更新时间）→ 远端有「刷新」小按钮 → 当前为墨块「当前」→ 非当前为 `⋯` 菜单（删除 / 详情），删除仍走二次确认；**删除不再直接裸露 `×`**（降低误触）。
- 导入弹窗：字段内联校验（错误时边框变 Red + 下方 Meta 红字，不顶动布局）；错误汇总用卡片底部 Inline Banner；更新间隔用 chips（60 / 360 / 720 / 1440 分钟 + 自定义）；底部主按钮保持通栏墨块；导入成功的对勾 + 粒子保留。

### 3.4 图标系统规划

**现状**（`SiphonApp.kt` L884–1057）：

- 16 种 `IconKind`：Route / Server / Logs / Sliders / Plus / ChevronRight / Close / Copy / Check / Search / ArrowRight / ChevronDoubleRight / Pulse / QrCode / FileDoc / Link。
- 统一 24 网格、圆端帽，但 **`strokeWidth` 固定 dp 不随尺寸缩放**，不同尺寸光学重量不一致；调用处出现 12 / 13 / 14 / 16 / 17 / 18 / 19 / 20 dp 多档；无 `contentDescription`。
- 文字符号混用：速率用 `↑ / ↓` 文本箭头、删除用 `Close` 复用、断开/重试/刷新/暂停/主题等无图标。

**目标：Siphon Icons（`ui/icons/SiphonIcons.kt`）**

- 单一入口 `SiphonIcon(kind, size, tint, contentDescription)`：
  - 规格：24×24 网格，描边 **1.75**（按 `size / 24` 等比缩放，不再用绝对 dp），圆端帽、圆角连接、2px 光学留白；
  - 尺寸仅 4 档：`12`（内联 / 徽标，描边 1.5）/ `16`（行内）/ `20`（按钮）/ `24`（导航）。
- 补齐到 **24 枚**：保留现有 16 枚（`Pulse` → 改名 `SpeedTest`，`Server` 复用为空态图标），新增：
  `Download` `Upload` `Refresh` `Power`（断开）`Trash` `Eye` `Shield` `Bell` `Palette`（主题）`Info` `Alert` `Clock` `Globe` `Filter` `Sort` `Pause` `Play` `ChevronDown` `ChevronUp` `More`（⋯）`ExternalLink` `Funnel`。
- 业务替换：速率行 `↓ / ↑` 文本 → `Download / Upload` 图标（16dp）；订阅行删除 `Close` → `More` 菜单内 `Trash`；`TestButton` 的 `Pulse` → `SpeedTest`。
- 无障碍：`SiphonIcon` 强制接收 `contentDescription: String?`，纯装饰传 `null`；图标按钮统一 `Modifier.semantics { role = Role.Button }`。
- 日志 emoji：不做图标化，按 3.3 日志节在文本层替换。

**品牌与系统图标**（`res/`）：

| 资源 | 现状 | 问题 | 规划 |
| --- | --- | --- | --- |
| `drawable/ic_launcher_foreground.xml` | 蓝色盾牌 #38BDF8 + 内衬 #0B0F16 + 青色闪电 #22D3EE，底色 #1A1A18（`colors.xml`） | 与纸白墨色 UI 断代；通用「VPN 盾牌 + 闪电」无辨识度；底部尖角 y=88 距中心 34k，略超 33k 的安全圆（圆形遮罩会切角）；未声明 `roundIcon`；无 Android 13 `monochrome` 层 | 重绘 |
| `drawable/ic_stat_siphon.xml` | 白色盾牌 + 闪电，24dp | 可用，但与新主图标不同源 | 随新主图标同源重绘 |
| 启动闪屏 | 未配置 | Android 12+ 自动用 launcher 图标 + `windowBackground #F3F4F6` | 显式 `windowSplashScreenBackground` + `windowSplashScreenAnimatedIcon` |

重绘方向（推荐 **A**）：

- **A.「S 形虹吸管」**：一条圆端描边的 S 曲线穿过一枚节奏点（或漏斗口），单色墨块 / 纸白反白，远看是一个「S」记号和「流体被抽走」的隐喻；辨识度高于盾牌。
- **B.「墨色方 + 白色 S 管道」**：保留圆角方块的稳重轮廓，内部负形出 S 管，适合小尺寸。
- 配色：跟随 UI 体系 `#101316` + `#F3F4F6`，**不再使用蓝色 / 青色渐变**；如确需品牌点缀，最多保留一种信号色用于前景小点。
- 交付清单：adaptive foreground（108×108，内容收进 66dp 安全圆内，实际建议 58–60dp 视觉安全框）、background 纯色、`monochrome` 单色路径（Android 13 主题图标）、`roundIcon` 同源、通知小图标 24dp 单色、商店图标 512 PNG（可选）。
- Manifest：`android:roundIcon="@mipmap/ic_launcher_round"`。

### 3.5 自适应与显示适配

- **窗口尺寸类**：引入 `calculateWindowSizeClass()`：
  - Compact（<600dp）：单栏，现状布局；
  - Medium / Expanded（≥600dp，含横屏、平板、折叠屏展开）：双栏——左栏 HeroCard + 模式三段（宽 360dp 固定），右栏运行配置 / 日志 / 设置卡片（自适应）；页面内容 `maxWidth = 720dp` 居中；底部 dock 居中并最大宽度 480dp。
- **竖屏宽屏（平板竖持）**：内容 `maxWidth = 560dp` 居中，避免卡片拉满。
- **横屏**：`configChanges` 保留（避免重建丢状态），但所有布局响应 `WindowSizeClass`；`LazyColumn` 的 `contentPadding bottom` 由 96dp 改为 `dock 高度 + navigationBars` 动态值。
- **字体缩放**：所有 `heightIn` 行高可折行；Hero 指标 `autoSize` 或最小 1 行；1.3x 已通过（`CPT-06_font130.png`），补测 1.5x / 2.0x；`InlineTag` 10.5sp 提到 11sp。
- **Edge-to-edge**：targetSdk 35 已强制 edge-to-edge，验证 statusBars / navigationBars / IME 三处 inset；`imePadding` 的导入弹窗在 1.3x 字体下需复查（`heightIn(max = 660.dp)` 是否够）。
- **深色主题**：按 3.1 表映射，`BaseVariant` 落 `SharedPreferences`（`theme_mode`: system / light / dark），系统 `uiMode` 变化由 `isSystemInDarkTheme()` 驱动。

### 3.6 可访问性与交互细节

- **语义**：每个可点元素补 `contentDescription` / `role`；`IosSwitch` 加 `semantics { stateDescription = if (checked) "已开启" else "已关闭" }` 与 `onClick(label = "切换连接")`；模式三段每项 `role = Role.Tab` + `selected`。
- **热区**：视觉尺寸不变，点击热区统一 `minimumInteractiveComponentSize()` 或 `sizeIn(minWidth = 48.dp, minHeight = 48.dp)`；关闭 / 删除 / 刷新 / chips 优先达标。
- **触觉**：开关与选中行当前用 `HapticFeedbackType.LongPress`（偏重），改为 `ContextClick` / `TextHandleMove` 轻触觉。
- **对比度**：按 1.2 表修正 Text3 / Green / Amber；图形元素（3:1）同样达标。
- **文案**：模式三段保留「规则 / 全局 / 直连」；TopBar 副标题改为「64 节点 · 分组 2 · 规则模式」→ 或简短「64 节点 · 规则」；未连接主标题「未接管 · 流量直连」。
- **回归手段**：FLAG_SECURE 开启后 `screencap` 全黑（回归报告已注明）；建议 debug 构建保留一个 `SiphonDebug.allowScreenshot`（默认 false，通过 `adb shell am broadcast` 或 settings 开关），release 恒定开启 FLAG_SECURE，便于 UI 截图回归。

### 3.7 代码组织与文档

```
app/src/main/java/com/hagimelab/siphon/
├── ui/
│   ├── theme/      Color.kt  Type.kt  Shape.kt  Motion.kt  Theme.kt
│   ├── icons/      SiphonIcons.kt（24 枚 + SiphonIcon 包装）
│   ├── components/ SiphonCard  SiphonChip  SiphonSheet  SiphonSwitch  SiphonButton  SiphonBanner  ...
│   ├── screens/    OverviewScreen.kt  LogsScreen.kt  SettingsScreen.kt
│   └── sheets/     NodePickerSheet.kt  SubscriptionSheet.kt  ImportSheet.kt  SwipeDisconnectSheet.kt  PrivacyOverlay.kt  QrScanSheet.kt
├── SiphonApp.kt    （只保留状态编排与路由）
└── MainActivity.kt / SiphonVpnService.kt / ...
```

- 删除 4 个 `.bak` 文件；`.gitignore` 增加 `*.bak*` 并禁止进 `app/src`。
- 新增 `docs/DESIGN.md`（token 表、图标库清单、组件状态矩阵、动效曲线），`README.md`「界面」章节重写为浅色纸白 + 3 Tab 的现状。
- 对外可见的组件状态矩阵（每组件至少：default / pressed / selected / disabled / loading / error）。

### 3.8 优先级路线图

| 阶段 | 版本 | 内容 | 预估 |
| --- | --- | --- | --- |
| **A. 止血 + 收 token** | v0.6.0 | 拆 `ui/theme` 常量并替换散值；对比度修正（Text3 / Green / Amber）；EgressBlock 去语义色、改中性 Tag；横屏 / 宽屏 `maxWidth` + 双栏雏形；无障碍 `contentDescription` + 48dp 热区；删 `.bak`、修 `}@Composable` | 2–3 天 |
| **B. 屏幕重排 + 图标库** | v0.7.0 | HeroCard 三层重构 + 订阅 / 配置合并卡 + 首次空态 CTA；节点浮层排序 / 地区徽标 / 当前定位；日志搜索 + 暂停 + emoji 清理；`SiphonIcons` 24 枚 + 文字箭头替换；设置页四组重排 + 主题切换 | 3–5 天 |
| **C. 品牌图标 + 动效统一 + 暗色** | v0.8.0 | 新 Launcher（adaptive + monochrome + round + splash）、通知小图标同源、通知栏加「断开 / 重连」动作；动效三档常量 + 减弱动效降级；暗色主题全量走查 | 2–4 天 |

每阶段验收项：360dp 竖屏、411dp 竖屏、720×1600 横屏、800dp 平板、字体 1.3x / 2.0x、TalkBack 走查、对比度脚本、截图回归（沿用 `test-evidence` 用例编号）。

### 3.9 验收指标（可量化）

| 指标 | 现状 | 目标 |
| --- | --- | --- |
| 字号散值 | 15 种 | ≤ 8 档（Type.kt 外 0 处裸 `fontSize`） |
| 圆角种类 | 17 种 | ≤ 6 档 |
| 硬编码 `RoundedCornerShape(14.dp)` 等散值 | 16 处 14dp + 十余种 | 0 |
| 可读交互节点语义覆盖 | ≈ 0 | 100% |
| < 48dp 触控目标 | 约 10 处 | 0 |
| 关键 meta 文本对比度 | 2.4:1（Text3）/ 3.4:1（Amber） | ≥ 4.5:1 |
| 横屏内容宽度 | 拉满 1600dp | ≤ 720dp 居中 / 双栏 |
| 概览首屏信息模块 | 5 | ≤ 4 |
| 首屏空态主 CTA | 无 | 1 个（导入订阅） |

---

## 4. 不做的事（边界）

- 不推翻纸白 / 墨块体系，不回退深色 + 青柠方案（只把暗色作为可选主题恢复）。
- 不新增第 4 个 Tab，不把节点列表改成独立页面。
- 不引入 Material3 默认 `NavigationBar` / `OutlinedTextField` 视觉，避免与现有手绘图标 / 墨块语言产生「AI 味」的割裂；组件继续自绘，只是统一到 token。
- 不在本期做：分应用代理、断线保护、规则编辑 UI（属功能范围，非 UI 规划）。
- 不动 Go 内核与桥接层接口；`SiphonVpnService` 仅加通知动作时改。

---

## 5. 风险与依赖

1. **单文件改动风险**：`SiphonApp.kt` 5089 行，先做机械拆分（纯移动 + 可见性调整）再改样式，避免一次性「拆 + 改」导致回归定位困难；每步编译 + 冒烟。
2. **横屏 / 平板无真机**：现有设备仅 1 台 Android 11（720×1600）；横屏与 800dp 需模拟器（或调整 `wm size` + `wm density`）验证。
3. **FLAG_SECURE 与截图回归冲突**：需按 3.6 的 debug 开关方案解决。
4. **字号改动会牵动截图基线**：`test-evidence` 历史截图不可作为后续自动比对基线，需重新留档。
5. **图标重绘涉及品牌**：若已有对外渠道（Gitee 仓库图标、安装包封面）需同步更换，避免新旧并存。