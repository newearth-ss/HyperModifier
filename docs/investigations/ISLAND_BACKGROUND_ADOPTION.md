# 超级岛媒体卡片：第三方背景模块共存修复

## 现象

红米 K90 Pro Max / HyperOS 3。通知中心媒体卡片选「大封面」、超级岛布局保持「系统默认」，
另一模块（HyperLyric 1.6.0）把超级岛展开态媒体卡片背景设为「线性渐变」后，重启 SystemUI
出现：岛卡片按通知中心大封面的排版显示（封面变方形、尺寸偏大），`action0`/`action4`
被隐藏、按钮链重排，进度条整体偏移。

## 根因

### 1. 岛背景视图被替换，`media_bg_view` 从树里消失

HyperOS 的岛媒体布局只有**一个**满铺背景子视图，id 为 `media_bg_view`
（见 `MediaPresetDefaults`/设置页模板与 `MediaConstraintCustomizer` 的岛分支）；
岛的所有 ConstraintSet——原生与预设——都把封面、标题、进度行、按钮链锚到它上面。

HyperLyric 在背景样式非「默认」时执行
`IslandMediaBackgroundHostAdapter.createBackgroundView()`：新建一个 `ImageView`，
**把 id 设成 `media_bg`**，插到槽位后一位，然后 `parent.removeView(anchor)`
移走原生背景。于是：

- 岛上再没有 `media_bg_view`；
- 多了一个 id 为 `media_bg` 的替身，且不在任何岛 ConstraintSet 里。

### 2. 岛/通知中心的判定依赖该 id 是否存在

`MediaPresetViewProperties.apply()` 与 `MediaLargeCoverStyle.apply()` 都用
`root.findViewById(media_bg_view) != null` 判断「这是超级岛」。背景被替换后判定为 false，
岛被当作通知中心卡片，于是套用 `large_cover` 的通知中心参数：

- 封面 `108dp` 正方形 + `notificationRadius` 圆角（应为岛分支的 `预设高度 - 72dp`）；
- 标题/歌手字号、按钮 `FIT_CENTER`、进度条 46dp 边距与 `uTrackPosition` 中心；
- `hideSuppressedViews` 使用通知中心 XML，把 `action0`/`action4` 设为 GONE
  （岛版 XML 只隐藏 `actions` 容器，这两个按钮必须保留）。

### 3. 共享 ConstraintSet 的写入顺序

两个模块都 hook `ConstraintSet.load(Context,int)`，并在 `proceed()` 之后改同一个实例；
岛布局模块还会在自己的 reinflate/player 构造后调用 `applyTo(player)`。
谁最后写入，玩家就收到谁的值——预设约束可能被后一次改写整段丢掉。

## 修复

| 文件 | 改动 |
| --- | --- |
| `IslandSurfaceAdoption`（新增） | 岛判定改为父链类名前缀（`notification.mediaisland.`、`dynamicisland.`），不再依赖背景 id；替身若满足「满铺约束子视图」特征，把 id 归一化回 `media_bg_view`；归一化后按预设高度同步一次背景高度 |
| `MediaPresetViewProperties` | 任何预设判定之前先 `adopt()`，岛判定 = 类名兜底 ∨ id 存在 |
| `MediaLargeCoverStyle` | 同上；`island` 增加类名兜底，避免 adopt 被拒时再次误判 |
| `MediaConstraintPlan` | 岛的背景目标同时写入 `media_bg_view` 与 `media_bg`（缺失的一方是惰性约束），替身未被归一化时仍能拿到预设几何 |
| `MediaConstraintCustomizer` | 岛预设高度除 `media_bg_view` 外也写 `media_bg` |
| `SystemUiRuntimeHooks` | 岛 ConstraintSet 在 `applyTo` **之前**重申一次预设，写序上保证预设是最后写者 |

三点对应：

- **样式覆盖**：岛判定不再因背景被替换而翻转，通知中心参数不会落到岛上；
  抑制视图改用岛版 XML，`action0`/`action4` 保留。
- **状态同步**：样式切回「默认」时原生视图回归，`adopt()` 自动退化为 no-op；
  再次切到渐变时替身会被重新归一化并补一次高度，不依赖重启。
- **布局优先级**：预设几何在每次 `applyTo` 前重申，后写者无法清掉；
  岛布局为「系统默认」时不写任何约束，第三方模块完全掌控布局。

## 模式矩阵（HyperLyric 背景 = 线性渐变）

| HyperModifier 岛布局 | 写入内容 | 预期渲染 |
| --- | --- | --- |
| 系统默认（168dp） | 无约束、无高度（`requestedMediaIslandHeight()` 返回 0） | 原生岛排版；渐变铺满整块背景 |
| 紧凑 | compact 岛 XML + 紧凑高度 | 背景高度=紧凑值，渐变随背景收缩，内容按紧凑排 |
| 大封面 | large_cover 岛 XML + 岛预设高度；封面走岛分支尺寸 | 方形封面按岛高度计算，圆角不再取通知中心 28dp |
| 标准 | legacy 约束（进度条 46dp、按钮链）+ 岛高度滑块 | 与纯系统环境下的「标准」一致 |
| 自定义 | 自定义 XML；`customMediaIslandHeight()` 优先于滑块 | 背景高度以 XML 为准，纯色/渐变均铺满 |

## 验证清单

1. 只开 HyperModifier（大封面 + 岛默认）：岛应完全原生，通知中心大封面正常。
2. 只开 HyperLyric（岛线性渐变）：岛背景渐变正常，无按钮消失。
3. 两者同开：岛不出现方形封面、`action0`/`action4` 可见、进度条与背景边缘对齐。
4. 逐一切换岛布局 系统→紧凑→大封面→标准→自定义：每次重启 SystemUI 后确认
   背景高度与内容排版同源，无残留上一套约束。
5. HyperLyric 背景 渐变→纯色→默认→渐变：每次切换后下一帧或下一次媒体刷新内归位。
6. 交互：播放/暂停、上一首/下一首、拖动进度、长按、展开/收起、下拉缩放、AOD 进出。
7. `logcat -s MyHyperModifier` 中不应出现 `Could not replace normal media seek bar`
   或 `Media island host height` 的异常跳变。

## 已知边界

- 归一化只在替身符合「满铺约束子视图、无子节点」时执行；不符合时仅退化为
  「判定正确但背景高度不跟随预设」，不会把通知中心参数套到岛上。
- 岛布局选大封面/紧凑/标准时，预设会覆盖第三方模块对同一批 action 的
  顺序/对齐设置——这是有意的优先级：预设定义布局，装饰层不应改写几何。
- 未在真机验证渲染与帧率；本轮只完成源码级修复与语法校验。
