# lujie 风格主题迁移实现计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 把 MarketAI 前端的颜色、字体、圆角、阴影、控件密度和布局壳统一为 lujie 的暖灰 + 藏青 + 衬线标题风格。

**Architecture:** 先替换 Tailwind/CSS 设计 token，再改共用组件与侧栏/登录壳，最后清扫页面里硬编码的旧品牌色和渐变；页面结构和交互不变，报告纸张与打印样式保留。

**Tech Stack:** Vue 3 + TypeScript + Vite 5 + Tailwind 3 + Element Plus；lujie 仅作为设计参考（React/Tailwind 4，不搬代码）。

**Spec:** `docs/superpowers/specs/2026-12-05-lujie-theme-design.md`

## Global Constraints

- 主品牌色 `#315f92`；暖灰底 `#f6f3f2`；卡片白底、1px `#e7e5e4` 边框。
- 中性色使用 stone 暖灰，不再使用 zinc。
- 页面主标题/品牌字/报告标题使用 `"Noto Serif SC", "Songti SC", "STSong", serif`；正文 Inter。
- 根字号 15px；标题字距 `tracking-normal`。
- 圆角：`sm 6 / DEFAULT 8 / md 8 / lg 10 / xl 14 / 2xl 18`。
- 主按钮纯藏青，无紫色渐变、无 glow；按钮高度 28/32/40px。
- 保留语义色：成功绿、警告琥珀、危险红、批注讨论黄/信息蓝/已解决灰。
- 不引入新依赖；不复制 lujie 品牌资产或 React 组件。
- 不改路由、业务逻辑、报告纸张/打印样式。
- 工作区有未提交的 `application.yml` 与 `1.md`，不要提交它们。
- 不 push。

## Review Focus

1. **根字号 15px 引起的布局溢出**：侧栏、顶栏、项目卡片、看板列在 15px 根字号下不得出现横向滚动或按钮文字截断（Task 2/4 截图检查）。
2. **深色模式对比度**：暖黑背景下正文、次要文字、边框仍满足可读性；不要让藏青按钮变黑不可见（Task 1/4 深色截图）。
3. **图表配色**：趋势图、报告图表、评分环、画像覆盖条在暖灰/白底上系列色可区分（Task 3 图表组件检查）。
4. **选中/激活态**：侧栏、导航、选项卡不再依赖紫色底；用白底 + 内描边 + 藏青文字（Task 2）。
5. **报告封面/打印**：默认品牌色改为藏青，但已有报告的 `coverConfig.brandColor` 不被覆盖；打印/PDF 样式不变（Task 3）。

---

## 文件结构

修改：

```
frontend/tailwind.config.js
frontend/src/assets/styles/main.css
frontend/src/components/ui/AppButton.vue
frontend/src/components/ui/AppCard.vue
frontend/src/components/ui/PageHeader.vue
frontend/src/components/ui/SectionHeader.vue
frontend/src/components/common/Breadcrumb.vue
frontend/src/components/common/ThemeToggle.vue
frontend/src/components/team/TeamSwitcher.vue
frontend/src/layouts/MainLayout.vue
frontend/src/layouts/AuthLayout.vue
frontend/src/views/auth/LoginView.vue / RegisterView.vue（仅颜色/标题类）
frontend/src/views/ProjectDetailView.vue
frontend/src/views/projects/ProjectListView.vue
frontend/src/views/reports/ReportListView.vue / ReportEditView.vue
frontend/src/views/board/BoardView.vue
frontend/src/views/team/*.vue
frontend/src/views/datasources/*.vue
frontend/src/components/**/*.vue（硬编码旧品牌色的组件）
frontend/src/utils/datasourceMeta.ts
CLAUDE.md（设计 token 说明）
```

---

### Task 1: 全局设计 Token

**Files:**
- Modify: `frontend/tailwind.config.js`
- Modify: `frontend/src/assets/styles/main.css`

**Interfaces:**
- Produces: Tailwind 调色板 `brand/primary/accent/neutral/surface`、字体 `sans/serif`、圆角、阴影、`brand-gradient/brand-radial/mesh`；CSS 变量 `--color-*`、Element Plus 变量。
- 后续任务只使用这些 token，不再新增旧紫色。

- [ ] **Step 1: 替换 Tailwind 调色板**

按 spec §2.1 写入：

- `brand` / `primary`：50 `#f3f7fb`、100 `#eaf1f8`、200 `#d3e3ff`、300 `#a9c6e2`、400 `#6f96bb`、500 `#315f92`、600 `#294f7a`、700 `#223f61`、800 `#1a304a`、900 `#142538`、950 `#0d1824`。
- `accent`：`#f3f7fb` → `#5f86ad` → `#284d70` 的蓝灰阶。
- `neutral`：stone 暖灰：50 `#faf9f8`、100 `#f4f1ef`、200 `#e7e5e4`、300 `#d6d3d1`、400 `#a8a29e`、500 `#78716c`、600 `#57534e`、700 `#44403c`、800 `#292524`、900 `#1c1917`、950 `#0c0a09`。
- `fontFamily.serif`：`['"Noto Serif SC"', '"Songti SC"', '"STSong"', 'serif']`。
- `borderRadius`：`sm 6px`、`DEFAULT 8px`、`md 8px`、`lg 10px`、`xl 14px`、`2xl 18px`。
- `boxShadow`：`card` 改为 `0 1px 2px rgba(41,37,36,.04)`；`card-hover` 用暖色低透明；`glow` 改为藏青 rgba(49,95,146,.18)。
- `backgroundImage`：`brand-gradient: linear-gradient(135deg,#315f92 0%,#4b7399 100%)`；`brand-radial` 与 `mesh` 的紫色 rgba 改为藏青 rgba(49,95,146,.08)。

- [ ] **Step 2: 替换 CSS 变量与字体**

`frontend/src/assets/styles/main.css`：

- `@import` 增加 `Noto+Serif+SC:wght@600;700`。
- `:root` 表面/文本/边框按 spec §2.1 浅色值；`--color-brand:#315f92`、hover `#294f7a`、soft `#eaf1f8`。
- `.dark` 按 spec §2.1 深色值；`--color-brand:#8fb3d4`。
- Element Plus 主色/light/dark 改为藏青阶；圆角 8/6；字体 Inter。
- `html { font-size: 15px; }`；`::selection` 藏青 25%。
- 滚动条 thumb 使用 `--color-border-strong`，保持细。

- [ ] **Step 3: 构建验证**

Run: `cd frontend && npm run build`
Expected: exit 0。

- [ ] **Step 4: Commit**

```bash
git add frontend/tailwind.config.js frontend/src/assets/styles/main.css
git commit -m "style(theme): 迁移 lujie 暖灰与藏青设计 token"
```

---

### Task 2: 基础组件与布局壳

**Files:**
- Modify: `frontend/src/components/ui/AppButton.vue`
- Modify: `frontend/src/components/ui/AppCard.vue`
- Modify: `frontend/src/components/ui/PageHeader.vue`
- Modify: `frontend/src/components/ui/SectionHeader.vue`
- Modify: `frontend/src/components/common/Breadcrumb.vue`
- Modify: `frontend/src/components/common/ThemeToggle.vue`
- Modify: `frontend/src/components/team/TeamSwitcher.vue`
- Modify: `frontend/src/layouts/MainLayout.vue`
- Modify: `frontend/src/layouts/AuthLayout.vue`

**Interfaces:**
- Consumes: Task 1 的 `brand-*`、`font-serif`、圆角/阴影 token。
- Produces: 所有页面共用的按钮/卡片/页头/侧栏/登录壳外观。

- [ ] **Step 1: 基础组件**

- `AppButton`：`rounded-lg`；高度 `sm h-7 px-2.5 text-xs`、`md h-8 px-3 text-sm`、`lg h-10 px-4 text-sm`。primary `bg-brand-500 hover:bg-brand-600`，无 `shadow-glow`；gradient 使用 `bg-brand-gradient` 但不再紫/青；secondary 白底细边框；danger 用 `bg-red-600`；focus-visible 藏青环。
- `AppCard`：`rounded-xl`、`border-[color:var(--color-border)]`、`shadow-card`；highlight 改为 `h-0.5 bg-brand-500`（非渐变）。
- `PageHeader`：标题 `font-serif text-[24px] font-semibold tracking-normal`；副标题暖灰；返回按钮圆角 lg、藏青 hover。
- `SectionHeader`：`h1/h2` 使用 `font-serif tracking-normal`；`h3` 保持 sans 加粗。
- `Breadcrumb`：文字用 `neutral-500`，当前页 `neutral-800`；hover 藏青。
- `ThemeToggle`/`TeamSwitcher`：按钮 hover 使用 `surface-muted`，边框 `border`；不再使用紫色底。

- [ ] **Step 2: 主布局**

- 侧栏背景 `bg-[color:var(--color-surface-muted)]`；展开宽 `w-[240px]`，折叠 `w-[68px]`；主内容 margin 同步 240。
- Logo 方块 `rounded-lg bg-brand-500`，品牌名 `font-serif text-[17px]`，副标题小号大写字距。
- 导航激活项：`bg-[color:var(--color-surface)] text-brand-700 shadow-[inset_0_0_0_1px_var(--color-border)]`；未激活 `text-neutral-600 hover:bg-[color:var(--color-surface-mid)]`。
- 顶栏高度 `h-14`，背景 `bg-[color:var(--color-canvas)]/85 backdrop-blur`；图标按钮 `rounded-lg`，hover `surface-muted`。
- 用户头像 `bg-brand-500`；菜单圆角 `rounded-xl`，阴影 `shadow-overlay`。
- 内容区 padding 保持 `px-6 py-6 lg:px-8 lg:py-8`。

- [ ] **Step 3: 登录/注册壳**

- `AuthLayout`：去掉紫/青光斑与 `bg-brand-gradient` 品牌区，改为藏青纯色/轻微纵向渐变；标题与品牌名 `font-serif`；特性卡片白底/暖灰、圆角 xl；装饰网格用藏青低透明。
- `LoginView` / `RegisterView`：只改标题字体、按钮/卡片颜色类，不改表单结构。

- [ ] **Step 4: 构建与静态检查**

Run: `cd frontend && npm run build`
Expected: exit 0。

Run:
```bash
grep -rn "bg-brand-gradient\|from-purple\|from-violet\|from-sky\|text-purple\|text-violet" frontend/src/layouts frontend/src/components/ui frontend/src/components/common frontend/src/components/team
```
Expected: 无紫色/青色渐变；`bg-brand-gradient` 仅允许出现在 logo/头像等需要渐变的位置。

- [ ] **Step 5: Commit**

```bash
git add frontend/src/components/ui frontend/src/components/common frontend/src/components/team frontend/src/layouts
git commit -m "style(theme): 统一基础组件与侧栏登录壳"
```

---

### Task 3: 页面与图表颜色清扫

**Files:**
- Modify: `frontend/src/views/ProjectDetailView.vue`
- Modify: `frontend/src/views/projects/ProjectListView.vue`
- Modify: `frontend/src/views/reports/ReportListView.vue`
- Modify: `frontend/src/views/reports/ReportEditView.vue`
- Modify: `frontend/src/views/board/BoardView.vue`
- Modify: `frontend/src/views/team/*.vue`
- Modify: `frontend/src/views/datasources/*.vue`
- Modify: `frontend/src/components/dashboard/*.vue`
- Modify: `frontend/src/components/reports/*.vue` 与 `components/reports/blocks/*.vue`
- Modify: `frontend/src/components/competitors/*.vue`、`components/insights/*.vue`、`components/personas/*.vue`、`components/board/*.vue`
- Modify: `frontend/src/utils/datasourceMeta.ts`

**Interfaces:**
- Consumes: Task 1 token、Task 2 基础组件。
- Produces: 所有页面不再出现旧靛紫/紫青品牌色；图表使用 spec §2.1 图表色板。

- [ ] **Step 1: 清扫硬编码旧色**

以 grep 结果为准，逐文件替换：

```bash
cd frontend/src
grep -rnE "indigo|violet|purple|from-sky|to-sky|#6366F1|#8B5CF6|#06B6D4|#818CF8|#A5B4FC|#EEF0FF|#4F46E5|#4338CA"
```

规则：
- 品牌紫/靛蓝 → `brand-*` 或 `#315f92`。
- 青色/紫色装饰渐变 → 藏青/蓝灰/暖灰；不再出现紫青组合。
- 语义色（`red/amber/emerald/blue` 状态、批注黄/蓝高亮）保留。
- `utils/datasourceMeta.ts` 的数据源颜色改为藏青/蓝/琥珀/翠绿/暖灰。
- `TaskCard` 优先级 `normal` 色条改为 `#315f92`；分类标签用低饱和藏青/暖灰。
- 报告封面 `DEFAULT_BRAND_COLOR` 改为 `#315F92`；`ReportEditView` 如存在默认 `#6366F1` 同步改；已有报告 coverConfig 不覆盖。

- [ ] **Step 2: 图表色板**

- `TrendChart.vue`、`ReportChart.vue`、`MarketFitScoreRing.vue`、`ScoreBlock.vue`、`FeatureMatrix.vue`、`PersonaCoverageBar.vue` 的系列色改为：`#315f92`、`#2563eb`、`#d97706`、`#059669`、`#b91c1c`、`#78716c`。
- 坐标轴/网格线使用 `#e7e5e4`，文字 `#78716c`；暗色用 `#3a3330` / `#a8a19b`。
- 确保颜色不依赖 `brand-gradient`。

- [ ] **Step 3: 页面卡片/标签**

- 项目功能卡、报告模板卡、团队成员卡、看板卡片：`rounded-xl`、白底、`border`、hover 只改边框/底色，不加彩色大渐变。
- 头像/封面等装饰可保留 `bg-brand-gradient`（已改为藏青）。
- 报告编辑器画布周边使用 `--color-canvas`，纸张保持白色。

- [ ] **Step 4: 构建与静态检查**

Run: `cd frontend && npm run build`
Expected: exit 0。

Run:
```bash
grep -rnE "indigo|violet|#6366F1|#8B5CF6|#06B6D4" frontend/src --include=*.vue --include=*.ts
```
Expected: 无品牌色命中（语义色注释/第三方除外）。

- [ ] **Step 5: Commit**

```bash
git add frontend/src/views frontend/src/components frontend/src/utils/datasourceMeta.ts
git commit -m "style(theme): 清扫页面旧品牌色并统一图表色板"
```

---

### Task 4: 视觉验收与文档

**Files:**
- Modify: `CLAUDE.md`（前端设计 token 说明）
- Modify: 视觉验收中发现溢出的页面

- [ ] **Step 1: 浏览器截图验收**

启动前后端（若未运行），用 Playwright 或现有浏览器登录测试账号，分别截取：

- `/login`（未登录）
- `/projects`（项目列表）
- `/projects/:id`（项目详情）
- `/reports`（报告列表）
- `/projects/:id/board`（看板）
- 浅色 + 深色各一组

检查：
- 根字号 15px 下无横向滚动、按钮不截断。
- 侧栏激活项为白底内描边，不是紫色块。
- 卡片/按钮/输入框圆角与边框一致。
- 图表系列色可区分；暗色下文字对比度足够。
- 报告编辑器画布、批注高亮语义色未被误改。

- [ ] **Step 2: 修复验收问题**

只修视觉溢出/对比度/颜色遗漏，不改业务逻辑。

- [ ] **Step 3: 文档**

在 `CLAUDE.md` 的「前端架构」节补充：

- 设计 token 位于 `tailwind.config.js` + `assets/styles/main.css`；
- 品牌色 `#315f92`、暖灰 surface、`font-serif` 标题、15px 根字号；
- 新增页面必须使用 `brand-*`/`surface`/`neutral` token，不再硬编码靛紫/紫色渐变；
- 图表使用固定六色板；语义色不随主题改变。

- [ ] **Step 4: 最终构建**

Run: `cd frontend && npm run build`
Expected: exit 0。

- [ ] **Step 5: Commit**

```bash
git add CLAUDE.md frontend/src
git commit -m "docs(theme): 补充 lujie 风格设计规范并完成视觉验收"
```
