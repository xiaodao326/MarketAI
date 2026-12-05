# lujie 风格主题迁移设计

日期：2026-12-05
状态：待确认

## 1. 目标

把 MarketAI 前端的视觉语言统一为 `D:\code\github_clone\lujie` 的风格：暖灰底、藏青品牌色、衬线标题、小圆角、细边框、紧凑控件、低对比阴影。只借鉴设计 token 与组件观感，不复制 lujie 的品牌名、Logo、文案或 React 组件实现。

### 成功标准

- 登录页、侧栏/顶栏、项目页、报告页、看板、团队页、批注面板视觉一致，不再出现靛紫/紫色渐变主视觉。
- 主要页面在浅色/深色下都可读，状态色（成功/警告/危险）语义不变。
- `npm run build` 通过；核心页面截图无明显布局回归。

### 非目标

- 不改页面信息架构、路由、交互流程和业务组件结构。
- 不引入 React/shadcn/Base UI；MarketAI 仍是 Vue 3 + Tailwind 3。
- 不复制 lujie 的字体文件、图标库、品牌资产。
- 不重做报告编辑器的纸张排版和打印/PDF 样式（只统一周边 UI 与默认品牌色）。

## 2. 设计 Token

### 2.1 颜色

品牌色（来自 lujie `--brand: #315f92`）：

| Token | 值 |
|---|---|
| brand-50 | #f3f7fb |
| brand-100 | #eaf1f8 |
| brand-200 | #d3e3ff |
| brand-300 | #a9c6e2 |
| brand-400 | #6f96bb |
| brand-500 | #315f92 |
| brand-600 | #294f7a |
| brand-700 | #223f61 |
| brand-800 | #1a304a |
| brand-900 | #142538 |
| brand-950 | #0d1824 |

中性色采用暖灰（lujie surface 系列）：

| Token | 浅色 | 深色 |
|---|---|---|
| canvas | #f6f3f2 | #171412 |
| surface | #ffffff | #201c1a |
| surface-muted | #f0eded | #2a2523 |
| surface-elevated | #ffffff | #26211f |
| border | #e7e5e4 | #3a3330 |
| border-strong | #d6d3d1 | #4a423e |
| text-primary | #292524 | #f5f2f0 |
| text-secondary | #57534e | #d6d0cb |
| text-tertiary | #78716c | #a8a19b |

中性 Tailwind 调色板从 zinc 改为 stone 暖灰，保持 50–950 层级。

强调色：
- `accent` 改为低饱和蓝灰 `#5f86ad`，用于次要图表与装饰。
- 语义色继续使用 red/amber/emerald/blue，但取偏暖、低饱和的 Tailwind 600 档。
- 图表系列色固定为：藏青 `#315f92`、蓝 `#2563eb`、琥珀 `#d97706`、翠绿 `#059669`、砖红 `#b91c1c`、暖灰 `#78716c`。

### 2.2 字体

- 正文：`Inter, "PingFang SC", "Microsoft YaHei", system-ui`，基础字号 15px。
- 标题：`"Noto Serif SC", "Songti SC", "STSong", serif`，只用于页面主标题、品牌字、登录页大标题、报告标题。
- 字距：标题从 `tracking-tight` 改为 `tracking-normal`，贴近 lujie 的编辑部风格。

### 2.3 形状与阴影

- 圆角：`sm 6px / DEFAULT 8px / md 8px / lg 10px / xl 14px / 2xl 18px`。
- 卡片：`rounded-xl`、1px 边框、极轻阴影 `0 1px 2px rgba(41,37,36,.04)`。
- 按钮/输入：`rounded-lg`（10px），高度 `sm 28px / md 32px / lg 40px`，比现状更紧凑。
- 主按钮：纯藏青底，无渐变、无 glow；hover 加深；secondary 白底细边框；danger 低饱和红。
- 焦点环：藏青 2px + 25% 透明光晕。

## 3. 布局与组件

### 3.1 侧栏 / 顶栏

- 侧栏宽度 240px（折叠 68px），背景 `surface-muted`，右侧 1px 边框。
- Logo：藏青圆角方块 + 白色 M，品牌名用衬线；副标题小号大写字距。
- 导航分组标题小号、暖灰；激活项用 `surface` 白底 + 内描边 + 藏青文字，而不是大面积品牌底色。
- 顶栏：`canvas/85` + backdrop-blur，高度 56px；图标按钮 hover 用 `surface-muted`；用户头像藏青。

### 3.2 基础组件

- `AppButton`：重写 variant 映射为藏青/白底/ghost/低饱和红；去掉 gradient 的紫青渐变（保留 variant 名称但使用藏青渐变）。
- `AppCard`：圆角 xl、细边框、轻阴影；highlight 顶部条改为 2px 藏青纯色。
- `PageHeader`：标题使用衬线、22–26px、字距 normal；副标题暖灰。
- `SectionHeader`：h1/h2 使用衬线，h3 正文加粗。
- `ds-card / ds-btn / ds-input / ds-badge` 统一到上述 token。
- Element Plus 主色、圆角、字体同步为藏青/8px/Inter。

### 3.3 页面

- 登录/注册：去掉靛紫/青色光斑与渐变，改为暖灰底 + 藏青品牌区；大标题衬线。
- 项目列表/详情：卡片、标签、按钮、页头继承新 token；功能卡 hover 只改变边框与轻微底色。
- 报告列表/编辑器：画布周边暖灰；顶栏、配置面板、模板/分享弹窗统一；报告封面默认品牌色从 `#6366F1` 改为 `#315f92`（已有报告保存的 coverConfig 不变）。
- 看板：列背景 `surface-muted`，卡片白底细边框；优先级色条继续红/橙/蓝/灰（蓝改为 `#315f92`）。
- 批注：高亮语义色不变（讨论黄、信息蓝、已解决灰）；线程/侧栏卡片继承新 token。
- 团队/数据源/邀请页：继承基础组件，不单独重做布局。

### 3.4 深色模式

- 暖黑表面（见 2.1），品牌色使用 `#8fb3d4` 提亮；
- 卡片边框 `#3a3330`，文字对比度保持 WCAG AA；
- 图表系列色在暗色下提亮 10–15%。

## 4. 实施策略

采用“token 优先 + 定向清扫”：

1. 先改全局 token（Tailwind 调色板、CSS 变量、字体、圆角、阴影、Element Plus 变量）。
2. 改基础组件与布局壳（AppButton/AppCard/PageHeader/SectionHeader/MainLayout/AuthLayout）。
3. 用 grep 清扫硬编码的旧品牌色与渐变：`#6366F1`、`indigo`、`violet`、`from-purple`、`from-sky`、`brand-gradient` 等；保留语义色（成功/警告/危险/批注高亮）。
4. 逐页截图检查登录、项目列表、项目详情、报告列表、看板；修复溢出/对比度/暗色问题。

优点：改动集中在 token 和共用组件，所有页面自动受益；缺点：少量硬编码颜色需要手工清扫，报告/看板需要逐页确认。

不采用的方案：
- 逐页重写样式：工作量大、迁移期间风格不一致。
- 仅覆盖 CSS 变量：无法处理 Tailwind 硬编码类和组件内部渐变。

## 5. 验证

- `npm run build` exit 0。
- 浏览器截图：登录页、项目列表、项目详情、报告列表、看板（浅色/深色各一组）。
- 检查无横向溢出、按钮可读、图表颜色与背景对比度足够。
- 后端无改动。
