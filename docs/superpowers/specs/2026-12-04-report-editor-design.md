# 拖拽式报告编辑器设计

> 状态：待确认 | 日期：2026-12-04 | 范围：前端（Vue 3）

## 1. 意图与目标

为 MarketAI 增加类似 Notion 的报告编辑体验：左侧组件面板、中间 A4 画布、右侧导出设置；用户拖拽 13 种内容块、编辑配置、调整顺序、自动保存，并可从报告列表创建/进入编辑器。

**本阶段目标**

- 新增 `/reports` 最小报告列表 + 创建弹窗，作为编辑器入口。
- 新增 `/reports/:id/edit` 三栏编辑器，支持 13 种 block 的渲染、拖拽添加/排序、删除、配置。
- 2 秒防抖自动保存到现有 `PUT /api/v1/reports/{id}`；保存失败显示重试入口。
- 撤销/重做（上限 50 步）、`Cmd/Ctrl+S` 立即保存、`Cmd/Ctrl+Z` 撤销。
- 移动端只读：隐藏编辑面板，画布 `editable=false`，显示提示。
- 导出、版本、AI 优化、定时生成、分享链接只做可见的 UI 占位，不伪造后端能力。

**非目标**

- 真实 PDF/PPT/Excel 导出、分享链接生成/访问、版本历史读写、AI 优化请求、定时任务保存。
- 报告渲染器与真实业务数据拉取（预览使用 block.data，为空时用本地示例数据）。
- 协作编辑、评论、实时同步、乐观锁。
- 后端接口改动；本次完全消费已实现的 `/api/v1/reports` 与 `/api/v1/report-templates`。

**反面目标**

- 所有配置改动都直接打后端（没有防抖/批量）。
- 保存失败却把 `isDirty` 清掉，或静默丢失编辑。
- 用 `v-html` 直接渲染用户富文本。
- 移动端仍允许拖拽/编辑。

## 2. 现状与约束

- 后端报告接口已就绪：`GET/POST /api/v1/reports`、`GET/PUT/DELETE /api/v1/reports/{id}`、`GET /api/v1/report-templates`。
- 报告详情返回 `ReportVO`：`title`、`templateCode`、`description`、`coverConfig`、`blocks`、`settings`、`status`、`shareToken`、`sharePermission`、`hasSharePassword`、`version`、时间戳。`blocks[].config/data` 是任意 JSON 对象。
- 后端更新是部分更新：未传/null 不修改；`blocks` 传数组整体替换；每次成功 PUT `version + 1`。
- 前端已有 `api/request.ts` 的 `get/post/put/del`、`@vueuse/core`、ECharts、Tailwind、Headless UI、Heroicons；没有 `vue-draggable-plus`、TipTap。
- 前端没有测试框架；验证以 `npm run build`（vue-tsc）和浏览器手工 smoke 为主。
- 现有设计系统：`brand` 靛紫、`neutral` zinc、CSS 变量 surface、暗色 `class`；通用组件在 `components/ui`。
- 移动端断点沿用 Tailwind `lg`（1024px）。

## 3. 实现方式

考虑过三种：

1. **Composable 管编辑与历史 + Pinia 管元信息（已选）**：`useReportEditor` 持有 blocks、标题/封面/设置、撤销栈、防抖保存；`stores/report.ts` 只放 `currentReport`、`isDirty`、`isSaving`、`lastSavedAt`、`saveError`。职责清晰，历史快照不与全局状态耦合。
2. **Pinia 单一状态源**：blocks/历史/保存都进 store，composable 只做薄封装。单一数据源更强，但 store 膨胀，撤销快照和定时器不适合放全局。
3. **每个 block 本地状态**：组件内部改完直接上报。实现分散，拖拽排序、撤销、批量保存难以一致。

选择方案 1。撤销/重做自己实现快照栈，不引入 `vue-history-state`。

## 4. 依赖

新增：

```bash
cd frontend
npm install vue-draggable-plus @tiptap/vue-3 @tiptap/starter-kit
```

- 使用 npm 解析与 Node 20 兼容的最新稳定版；若 TipTap 提示缺少 peer `@tiptap/pm`，一并安装。
- 不引入 `vue-history-state`。
- 不新增其他依赖；图标用现有 `@heroicons/vue`，拖拽排序底层由 `vue-draggable-plus` 自带。

## 5. 文件结构

```
frontend/src/
  api/report.ts                          # 报告/模板接口封装
  types/report.ts                        # Report/Block/Template 类型
  utils/reportBlocks.ts                  # 13 种 block 元数据、默认 config、示例 data、ID/order 工具
  stores/report.ts                       # currentReport/isDirty/isSaving/lastSavedAt/saveError
  composables/useReportEditor.ts         # 编辑状态、历史、防抖保存、快捷键
  views/reports/ReportListView.vue       # 最小列表 + 创建弹窗
  views/reports/ReportEditView.vue       # 三栏编辑器
  components/reports/
    BlockPalette.vue
    ReportCanvas.vue
    BlockRenderer.vue
    BlockConfigPanel.vue
    ExportPanel.vue
    TemplateSelector.vue
    ReportChart.vue                      # 图表共用 ECharts 渲染器
    blocks/
      CoverBlock.vue
      ScoreBlock.vue
      TrendChartBlock.vue
      BarChartBlock.vue
      PieChartBlock.vue
      RadarChartBlock.vue
      TableBlock.vue
      PersonaBlock.vue
      PainPointsBlock.vue
      OpportunityGridBlock.vue
      AIInsightBlock.vue
      RichTextBlock.vue
      PageBreakBlock.vue
```

路由：

- `/reports` — 列表，`requiresAuth`，breadcrumb `['报告']`。
- `/reports/:id/edit` — 编辑器，`requiresAuth`，breadcrumb `['报告', '编辑']`。
- `MainLayout` 主导航增加“报告”入口（所有登录用户可见），放在“项目”之后、管理员“数据源”之前。

## 6. 数据类型与接口

### 6.1 类型（`types/report.ts`）

```ts
export type ReportBlockType =
  | 'cover' | 'score' | 'trend_chart' | 'bar_chart' | 'pie_chart' | 'radar'
  | 'table' | 'persona' | 'pain_points' | 'opportunity_grid'
  | 'ai_insight' | 'rich_text' | 'page_break'

export interface ReportBlock {
  id: string
  type: ReportBlockType
  order: number
  config: Record<string, unknown>
  data: Record<string, unknown>
}

export interface CoverConfig { subtitle?: string; brandLogo?: string; brandColor?: string }
export interface ReportSettings { showDataSources?: boolean; showCharts?: boolean; showLogo?: boolean }

export interface Report { /* 与后端 ReportVO 对齐 */ }
export interface ReportSummary { /* id,userId,projectId,title,description,templateCode,status,version,createdAt,updatedAt */ }
export interface ReportTemplate { /* 与后端 ReportTemplateVO 对齐，defaultBlocks 是 ReportBlock[] */ }
export interface UpdateReportPayload { title?, templateCode?, description?, coverConfig?, blocks?, settings? }
```

### 6.2 API（`api/report.ts`）

```ts
const BASE = '/reports'
reportApi.list(params)                 // GET /reports -> PageResult<ReportSummary>
reportApi.create(payload)              // POST /reports -> Report
reportApi.detail(id)                   // GET /reports/{id} -> Report
reportApi.update(id, payload)          // PUT /reports/{id} -> Report
templateApi.list()                     // GET /report-templates -> ReportTemplate[]
```

- 创建报告只传 `{ projectId, title, templateCode }`；blocks 由后端按模板复制。
- 保存只传 `{ title, templateCode, description, coverConfig, blocks, settings }`，不传 `status`，保持 `draft`。
- 列表默认 `page=1&size=12`，支持 `status/keyword/projectId`。
- 错误由 `request.ts` 统一 reject；页面负责 toast 和错误态。

## 7. Block 注册表与默认值（`utils/reportBlocks.ts`）

`BLOCK_DEFINITIONS` 覆盖 13 种 type，每项：`type、label、description、icon、defaultConfig`；`BLOCK_LIST` 供面板遍历。

默认 config：

| type | defaultConfig |
|---|---|
| cover | `{ subtitle: '' }` |
| score | `{}` |
| trend_chart | `{ metrics: ['search','social'], timeRange: '30d', chartType: 'line' }` |
| bar_chart | `{ metrics: ['search'], timeRange: '30d' }` |
| pie_chart | `{ metric: 'social', timeRange: '30d' }` |
| radar | `{ metrics: ['search','social','sentiment'] }` |
| table | `{ columns: ['指标','数值','变化'] }` |
| persona | `{}` |
| pain_points | `{}` |
| opportunity_grid | `{}` |
| ai_insight | `{ content: '', autoRefresh: false }` |
| rich_text | `{ html: '<p></p>' }` |
| page_break | `{}` |

工具函数：

- `createBlock(type, order)`：`id = 'block_' + crypto.randomUUID()`，缺失时用时间戳随机串；复制默认 config；`data` 留空。
- `normalizeBlockOrders(blocks)`：按当前数组重写 `order = index`，返回新数组。
- `cloneTemplateBlocks(blocks)`：深拷贝并重新生成 id，避免模板块 id 在多次套用后重复。
- `getPreviewData(block)`：优先返回 `block.data`；为空时按 type + block.id 生成稳定示例数据（用 id 哈希，保证每次渲染一致）。
- `estimateBlocksBytes(blocks)`：`new Blob([JSON.stringify(blocks)]).size`，用于前端 1 MiB 预检。

示例数据形态：

- 图表：`{ categories: string[], series: [{ name, data: number[] }] }`；饼图 `{ series: [{ name, value }] }`；雷达 `{ indicators: [{ name, max }], series: [{ name, values: number[] }] }`。
- 表格：`{ rows: Array<Record<string, string|number>> }`。
- 画像：`{ personas: Array<{ name, role, age, tags, quote }> }`。
- 痛点：`{ items: Array<{ title, severity, description }> }`。
- 机会：`{ items: Array<{ title, impact, effort, description }> }`。

## 8. 编辑器状态、历史与保存

### 8.1 Pinia store（`stores/report.ts`）

```ts
currentReport: Report | null
isDirty: boolean
isSaving: boolean
lastSavedAt: number | null
saveError: string | null
```

动作：`setReport`、`applySaved`、`markDirty`、`setSaving`、`setSaveError`、`reset`。

### 8.2 Composable（`composables/useReportEditor.ts`）

入参：`reportId: MaybeRef<number>`。返回：`blocks`、`title`、`coverConfig`、`settings`、`templateCode`、`loading`、`error`、`canUndo`、`canRedo`、`lastSavedLabel`、`addBlock`、`removeBlock`、`moveBlock`、`updateBlock`、`updateBlockConfig`、`updateTitle`、`updateCover`、`updateSettings`、`applyTemplate`、`beginHistory`、`commitBlocks`、`undo`、`redo`、`saveNow`、`retrySave`、`load`。

- `load()`：拉详情 → 按 `order` 排序 → `normalizeBlockOrders` → 写入本地 refs 与 store → 清空历史。
- 每次结构性修改前 `pushHistory()`（深拷贝 `{ title, blocks, coverConfig, settings, templateCode }`），清空 redo，上限 50。
- 拖拽：`beginHistory()` 在 drag start 调用；`commitBlocks()` 在 drop/add 后统一归一化 order、`markDirty`、`scheduleSave`。
- `updateBlockConfig(id, patch)` 合并 config；富文本每次输入也会入历史，步数上限保证内存可控。
- 删除 block 不弹确认，依赖撤销恢复。
- `saveReport()`：`PUT` 全量可编辑字段；成功 `applySaved(response)`、`lastSavedAt=Date.now()`、`isDirty=false`；失败 `saveError=message` 且保持 dirty。
- 防抖：`useDebounceFn(saveReport, 2000)`；`saveNow()` 先 cancel 再保存；`retrySave()` 同 `saveNow()`。
- 卸载时 cancel 防抖；`beforeunload` 在 dirty 时提示。
- 路由离开：`onBeforeRouteLeave` 中若 dirty，先 `await saveNow()`；保存成功直接离开；保存失败弹确认框，用户可选择“继续离开”或“留在页面”。返回按钮走同一逻辑。
- `lastSavedLabel`：`已保存 · 刚刚 / N 分钟前 / N 小时前`，用 30 秒定时刷新。
- 前端预检：blocks >200 或序列化 >1 MiB 时 toast 并拒绝改写（避免把后端必然拒绝的状态发出去）。

### 8.3 撤销/重做

- 快照栈 `undoStack`/`redoStack`，深拷贝（`structuredClone` 或 JSON），全局唯一；TipTap 内置 history 关闭，富文本输入也走同一个栈。
- 连续文本编辑合并：同一 block + 同一字段 500ms 内的修改替换栈顶快照，避免每个字符都占一步；结构性操作（添加/删除/排序/套模板）始终新入栈。
- `undo()`：当前状态入 redo，弹出 undo 恢复；恢复后不 pushHistory，但 `markDirty` + `scheduleSave`。
- `redo()` 对称。
- 快捷键统一拦截 `Cmd/Ctrl+Z`、`Cmd/Ctrl+Shift+Z`（包括 contenteditable 内），`Cmd/Ctrl+S` 始终 `saveNow()`；输入框内也走全局撤销，保证只有一套历史。

## 9. 页面与组件契约

### 9.1 `ReportEditView.vue`

- 加载/错误：`reportId` 非法或详情失败 → toast + `router.replace('/reports')`。
- 布局：外层抵消 MainLayout 内边距，`h-[calc(100vh-4rem)] flex flex-col`。
- 顶栏：返回、可编辑标题输入（≤200）、保存状态/失败图标、预览、版本、AI 优化、模板。
  - 保存失败：标题右侧红色 `ExclamationCircleIcon`，`title="保存失败，点击重试"`，点击 `retrySave`。
- AI 指令栏：输入框 + 提交；提交后 toast “AI 优化将在后续版本接入”，不伪造结果。
- 主体：`BlockPalette`（140px）| `ReportCanvas`（自适应滚动）| `ExportPanel`（170px）。
- `BlockConfigPanel` 从右侧滑入 320px，覆盖导出面板；点击 block 配置按钮打开。
- `TemplateSelector` 弹窗；选择后若 dirty 先 confirm，再 `applyTemplate`。套模板会替换 blocks 并把 `templateCode` 更新为新模板编码；`title`、`description`、`coverConfig`、`settings` 保持原值。
- 预览：`previewing=true` 时隐藏左右面板、动作按钮与 AI 栏，画布 `editable=false`，顶栏显示“退出预览”。
- 版本：占位弹窗，展示当前 `version` 与“版本历史将在后续版本接入”。
- 移动端：`useMediaQuery('(max-width: 1023px)')`；只读画布、隐藏左右面板/配置/AI 栏/标题编辑，顶部提示“移动端仅支持查看，请在桌面端编辑”。

### 9.2 `BlockPalette.vue`

- 140px 竖向滚动列表，13 项（图标 + 名称 + 简短说明）。
- `VueDraggable`：`group={ name:'report-blocks', pull:'clone', put:false }`、`sort=false`、`clone` 返回 `createBlock(type, 0)`。
- 点击项 → 追加到末尾（`addBlock(type)`）。
- `@start` 向上 emit `drag-start`，页面调用 `beginHistory()`。
- 移动端/预览模式不渲染。

### 9.3 `ReportCanvas.vue`

- props：`blocks`、`editable`、`preview`、`reportTitle`、`coverConfig`；`defineModel<ReportBlock[]>`。
- `VueDraggable`：`group="report-blocks"`、`handle=".block-drag-handle"`、`animation=180`、`ghost-class="block-ghost"`、`chosen-class`、`drag-class`。
- `@start` → `beginHistory`；`@end`/`@add` → `commitBlocks`。
- A4 纸：`w-[794px] max-w-full min-h-[1123px] mx-auto bg-white text-neutral-900 shadow-xl p-12`；外层 `overflow-y-auto bg-neutral-100 dark:bg-neutral-950 p-6 lg:p-10`。
- 空状态与底部“拖拽组件到此处”虚线占位；画布本身是 drop target。
- 每个 block 外包 `group` 容器；hover 边框变 `brand-400`；拖拽 ghost 蓝色虚线/浅蓝底。

### 9.4 `BlockRenderer.vue`

- props：`block`、`editable`、`reportTitle?`、`coverConfig?`；emits：`configure`、`remove`、`update`。
- `componentMap` 把 13 种 type 映射到子组件；未知 type 渲染“不支持的组件”占位，不崩溃。
- 子组件统一接收 `{ config, data, editable }`；CoverBlock 额外接收 `reportTitle`、`coverConfig`。
- 右上操作区：拖动（`.block-drag-handle`）、配置、删除；`opacity-0 group-hover:opacity-100 focus-within:opacity-100`。
- `page_break` 渲染为虚线分页标记；不可配置但仍可拖动/删除。
- 子组件更新 config 时 emit `update`，由页面/组合式函数合并并触发保存。

### 9.5 blocks/ 子组件

- 所有组件 `defineProps<{ config: Record<string, unknown>; data: Record<string, unknown>; editable: boolean }>()`，只读展示时不渲染输入控件。
- `CoverBlock`：报告标题、副标题、Logo、主色；无 Logo 时显示品牌渐变占位。副标题以报告级 `coverConfig.subtitle` 为权威来源，`block.config.subtitle` 仅作为旧模板/种子的回退；配置面板编辑封面时写入 `coverConfig`，不写块级 config。
- `ScoreBlock`：SVG/环形分数 + 分项；数据来自 `data` 或示例。
- `TrendChartBlock` / `BarChartBlock` / `PieChartBlock` / `RadarChartBlock`：薄封装 `ReportChart`，传 `type`；`ReportChart` 负责 ECharts option、resize、暗色监听、空数据示例。
- `TableBlock`：表格，首行表头；列来自 `config.columns` 或 `data.columns`。
- `PersonaBlock`：画像卡片（姓名/角色/标签/引用）。
- `PainPointsBlock`：痛点列表 + 严重度条。
- `OpportunityGridBlock`：影响/成本二维网格。
- `AIInsightBlock`：AI 文本内容 + “AI 洞察”徽标；`autoRefresh` 只作为配置项展示。
- `RichTextBlock`：TipTap 编辑器，`editable` 决定只读/可编辑；顶部迷你工具栏（粗体/斜体/标题/列表）；`onUpdate` emit `{ html }`；外部 config.html 变化（撤销/套模板）时 `setContent`，用内容比对避免循环。**不使用 `v-html`。**
- `PageBreakBlock`：分页虚线 + “分页”标签。

### 9.6 `BlockConfigPanel.vue`

- props：`open`、`block`、`coverConfig`；emits：`close`、`update`（合并后的 block config）、`update-cover`（封面面板写入报告级 coverConfig）。
- 320px 右侧滑入，`Teleport` 到 body，Esc 关闭；移动端不渲染。
- 按 type 渲染表单：

| type | 字段 |
|---|---|
| cover | 副标题文本（写入报告级 `coverConfig.subtitle`） |
| score | 项目 ID（只读展示当前报告项目）、数据源 ID（可选文本） |
| trend_chart | 指标多选（search/social/sentiment）、时间范围（7d/30d/90d）、图表类型（line/area） |
| bar_chart | 指标多选、时间范围 |
| pie_chart | 指标单选、时间范围 |
| radar | 指标多选 |
| table | 列名（逗号分隔） |
| persona | 标题（可选） |
| pain_points | 标题（可选）、最大条数 |
| opportunity_grid | 标题（可选） |
| ai_insight | 内容 textarea、autoRefresh 开关 |
| rich_text | 提示“直接在画布中编辑”，无表单 |
| page_break | 提示“分页标记无配置” |

- 所有输入即时 emit，画布立即更新；文本输入也直接更新（数据量小），保存仍由 2 秒防抖统一处理。封面副标题通过 `update-cover` 更新 `coverConfig.subtitle`，不再写 block config。
- 底部“完成”按钮关闭面板。

### 9.7 `ExportPanel.vue`

- props：`coverConfig`、`settings`；emits：`update:coverConfig`、`update:settings`、`export`、`share`。
- 170px 紧凑布局，分区：
  - 导出格式复选框：PDF（默认选中）、PPT、Excel、在线链接（本地状态）。
  - 内容选项：数据来源注释、图表交互、品牌（映射 `showDataSources/showCharts/showLogo`）；“原始数据附录”仅本地导出占位。
  - 这三个开关作用于**预览模式**：`showCharts=false` 时预览隐藏图表 block，`showLogo=false` 时封面不显示 Logo，`showDataSources=false` 时隐藏数据来源注释；编辑模式始终显示全部内容，避免“block 突然消失”。
  - 品牌定制：`<input type="color">` 更新 `brandColor`；Logo 提供图片 URL 输入（持久化到 `brandLogo`，≤500 字符）+ 本地上传预览（不上传、不持久化，提示“上传图片仅预览，持久化请填写 URL”）。
  - 定时生成：开关 + Cron 输入；**仅 UI 占位**，切换时 toast “定时生成将在后续版本接入”，不写后端。
  - 底部：“导出 PDF”主按钮、“分享链接”次按钮；点击 emit，页面 toast “导出/分享能力将在后续版本接入”。
- `settings` 缺省展示三个 true。

### 9.8 `TemplateSelector.vue`

- props：`open`；emits：`close`、`select(template)`。
- 打开时 `GET /report-templates`；网格展示名称、描述、页数、付费徽标、缩略图占位。
- 选择时只 emit；由页面决定 confirm 与套用，避免组件直接改状态。
- 加载失败显示错误 + 重试。

### 9.9 `ReportListView.vue`

- `PageHeader` 标题“报告”，操作“新建报告”。
- 列表：标题、模板名、状态、版本、更新时间；点击进入 `/reports/:id/edit`。
- 筛选：关键词、状态；分页 12 条。
- 空状态：引导创建。
- 创建弹窗：标题（必填）、项目（当前用户非归档项目，`page=1&size=100` 过滤 `status !== 2`）、模板（默认 `full_analysis`）。提交 `POST /reports` 后跳转编辑器。
- 不实现归档/重命名/批量操作（后续任务）。

## 10. 移动端

- `useMediaQuery('(max-width: 1023px)')` 判断。
- 移动端：隐藏 `BlockPalette`、`ExportPanel`、`BlockConfigPanel`、AI 指令栏；标题输入只读；画布 `editable=false`；顶部黄色提示条。
- 画布宽度 `max-w-full`，A4 纸张等比缩窄；允许纵向滚动，不横向溢出。
- 不加载拖拽组件的交互（仍渲染，但 `disabled`）。

## 11. 错误与边界

- 报告不存在/无权限：toast + 返回 `/reports`。
- 保存失败：`saveError` 显示在标题旁，点击重试；dirty 保持；下一次修改继续尝试。
- 模板切换、撤销/重做后触发自动保存；模板切换前若 dirty 需 confirm。
- blocks 超过 200 或序列化超过 1 MiB：toast 并阻止添加/保存。
- 未知 block type：渲染占位，不抛错；仍可删除。
- 富文本：TipTap 解析，不使用 `v-html`；空内容归一化为 `<p></p>`。
- Logo：URL 输入必须 ≤500 字符；上传只生成本地预览，不写入 `brandLogo`，并明确提示持久化需填写 URL。
- 刷新/关闭页面：dirty 时 `beforeunload` 提示。
- 移动端所有编辑操作不可达。

## 12. 验证

- `cd frontend && npm run build` 必须通过（vue-tsc + vite build）。
- 手工 smoke（桌面）：
  1. `/reports` 创建报告 → 进入编辑器；
  2. 从左侧拖入趋势图/富文本/分页 → 画布出现、顺序正确；
  3. 拖动排序、删除、撤销/重做；
  4. 打开配置面板改指标/时间范围 → 预览立即变化；
  5. 等待 2 秒自动保存 → “已保存”；刷新后内容仍在；
  6. 断网/模拟保存失败 → 标题旁红感叹号，点击重试；
  7. 切换模板 → blocks 替换，撤销可恢复；
  8. 预览模式隐藏编辑 UI；移动端窗口宽度显示只读提示。
- 后端不变，`mvn test` 不需要因本次改动重跑；若顺手可跑一次确认无影响。

## 13. 留给后续阶段

- 真实导出（PDF/PPT/Excel）、分享链接、版本历史/恢复、AI 优化与指令执行、定时生成保存。
- block 级真实数据拉取、AI 自动填充、协作编辑、评论。
- 报告列表的归档/重命名/批量操作。
