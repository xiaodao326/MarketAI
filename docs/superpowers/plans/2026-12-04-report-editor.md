# 拖拽式报告编辑器 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 为 MarketAI 前端新增 `/reports` 报告列表/创建入口和 `/reports/:id/edit` 三栏拖拽式报告编辑器，支持 13 种 block、排序、配置、2 秒自动保存、撤销/重做和移动端只读。

**Architecture:** 编辑状态放在 `useReportEditor`（blocks、历史栈、防抖保存），Pinia 只存报告元信息与保存状态；13 种 block 由 `BlockRenderer` 动态映射到 `blocks/` 子组件；图表共用 `ReportChart`；拖拽用 `vue-draggable-plus`，富文本用 TipTap 并关闭其内置 history，保证全局撤销栈唯一。

**Tech Stack:** Vue 3.4 + TypeScript + Vite 5 + Tailwind 3 + Pinia + @vueuse/core + ECharts + vue-draggable-plus + @tiptap/vue-3 + @tiptap/starter-kit + Headless UI + Heroicons。不引入测试框架。

**Spec:** `docs/superpowers/specs/2026-12-04-report-editor-design.md`

## Global Constraints

- 新增依赖只有 `vue-draggable-plus`、`@tiptap/vue-3`、`@tiptap/starter-kit`（必要时加 peer `@tiptap/pm`）；不引入 `vue-history-state` 或其他 UI 库。
- 所有字段与后端 `ReportVO` / `ReportBlock` / `ReportTemplateVO` 对齐；blocks 的 `config`/`data` 是 `Record<string, unknown>`。
- 保存 `PUT /api/v1/reports/{id}` 只传 `title`、`templateCode`、`description`、`coverConfig`、`blocks`、`settings`；不传 `status`，保持 draft。
- 自动保存防抖 2 秒；保存失败保持 dirty，标题旁红色感叹号，点击重试。
- block id 用 `block_` + UUID，报告内唯一；每次变更后 `order = index`。
- 前端预检：blocks 最多 200 个、JSON ≤ 1 MiB；超限 toast 并阻止保存。
- 不使用 `v-html` 渲染用户富文本；TipTap 关闭内置 history，全局撤销栈唯一。
- 移动端断点 `< 1024px`：只读画布、隐藏左右面板/配置/AI 栏/标题编辑。
- 导出/版本/AI 优化/定时生成/分享链接只做占位 toast，不伪造结果。
- 所有 UI 文案、注释用中文；图标用 `@heroicons/vue`。
- 不 stage `backend/src/main/resources/application.yml`、`1.md`、`.superpowers/`、`frontend/src/types/auto-imports.d.ts`、`frontend/src/types/components.d.ts`；不 push。
- 每个任务结束运行 `cd frontend && npx vue-tsc --noEmit`，必须 exit 0（项目 `noUnusedLocals`/`noUnusedParameters` 严格）。
- 提交信息结尾加 `Co-Authored-By: Claude Code <noreply@anthropic.com>`。

## Review Focus

1. **离开编辑器不丢改动**：dirty 时路由离开先保存，失败弹确认；保存失败不能清 dirty。覆盖在 Task 7。
2. **拖拽新增/排序的 id 与 order**：从面板拖入、画布内排序后 id 唯一、order 连续；撤销能恢复。覆盖在 Task 5 + Task 7。
3. **富文本安全与单一历史**：不用 `v-html`；TipTap 内置 history 关闭；Cmd+Z 只走全局撤销。覆盖在 Task 4 + Task 2。
4. **模板切换与封面副标题**：切换更新 `templateCode`、重生成 block id、保留封面/设置；封面副标题写 `coverConfig.subtitle`。覆盖在 Task 7。
5. **移动端与预览开关**：移动端不可编辑；`showCharts/showLogo/showDataSources` 只影响预览，编辑模式不隐藏 block。覆盖在 Task 7 + Task 6。

---

### Task 1: 依赖、类型、API 与 block 注册表

**Files:**
- Modify: `frontend/package.json`（由 npm 写入依赖）
- Create: `frontend/src/types/report.ts`
- Create: `frontend/src/api/report.ts`
- Create: `frontend/src/utils/reportBlocks.ts`

**Interfaces:**
- Produces: `ReportBlockType`、`ReportBlock`、`CoverConfig`、`ReportSettings`、`Report`、`ReportSummary`、`ReportTemplate`、`UpdateReportPayload`。
- Produces: `reportApi.list/create/detail/update`、`templateApi.list`。
- Produces: `BLOCK_DEFINITIONS`、`BLOCK_LIST`、`createBlock`、`normalizeBlockOrders`、`cloneTemplateBlocks`、`getPreviewData`、`estimateBlocksBytes`、`REPORT_TEMPLATE_NAMES`。

- [ ] **Step 1: 安装依赖**

```bash
cd frontend
npm install vue-draggable-plus @tiptap/vue-3 @tiptap/starter-kit
```

若 npm 提示 TipTap 缺少 peer `@tiptap/pm`，执行 `npm install @tiptap/pm`。若 registry 不可达，停止并报告，不要手写 node_modules 或伪造安装成功。

- [ ] **Step 2: 创建 `types/report.ts`**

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

export interface CoverConfig {
  subtitle?: string
  brandLogo?: string
  brandColor?: string
}

export interface ReportSettings {
  showDataSources?: boolean
  showCharts?: boolean
  showLogo?: boolean
}

export interface Report {
  id: number
  userId: number
  projectId: number
  title: string
  templateCode: string | null
  description: string | null
  coverConfig: CoverConfig
  blocks: ReportBlock[]
  settings: ReportSettings
  status: 'draft' | 'published' | 'archived'
  shareToken: string | null
  sharePermission: string
  hasSharePassword: boolean
  version: number
  createdAt: string
  updatedAt: string
}

export interface ReportSummary {
  id: number
  userId: number
  projectId: number
  title: string
  description: string | null
  templateCode: string | null
  status: 'draft' | 'published' | 'archived'
  version: number
  createdAt: string
  updatedAt: string
}

export interface ReportTemplate {
  id: number
  code: string
  name: string
  description: string | null
  pageCount: number
  defaultBlocks: ReportBlock[]
  thumbnailUrl: string | null
  isPremium: boolean
  createdAt: string
  updatedAt: string
}

export interface UpdateReportPayload {
  title?: string
  templateCode?: string | null
  description?: string | null
  coverConfig?: CoverConfig
  blocks?: ReportBlock[]
  settings?: ReportSettings
}
```

- [ ] **Step 3: 创建 `api/report.ts`**

```ts
import { get, post, put } from './request'
import type { PageResult } from '@/types'
import type {
  Report, ReportSummary, ReportTemplate, UpdateReportPayload,
} from '@/types/report'

const BASE = '/reports'

export const reportApi = {
  list(params: {
    page?: number
    size?: number
    projectId?: number
    status?: string
    keyword?: string
    templateCode?: string
  }) {
    return get<PageResult<ReportSummary>>(BASE, params as Record<string, unknown>)
  },
  create(data: { projectId: number; title: string; templateCode?: string | null }) {
    return post<Report>(BASE, data)
  },
  detail(id: number) {
    return get<Report>(`${BASE}/${id}`)
  },
  update(id: number, data: UpdateReportPayload) {
    return put<Report>(`${BASE}/${id}`, data)
  },
}

export const templateApi = {
  list() {
    return get<ReportTemplate[]>('/report-templates')
  },
}
```

- [ ] **Step 4: 创建 `utils/reportBlocks.ts`**

定义 `BlockDefinition`：`type`、`label`、`description`、`icon`（`Component`）、`defaultConfig`。`BLOCK_DEFINITIONS` 覆盖 13 种 type；`BLOCK_LIST` 按用户给出的顺序输出数组。默认 config 严格用 spec 第 7 节的表格。

工具函数签名：

```ts
export function createBlock(type: ReportBlockType, order: number): ReportBlock
export function normalizeBlockOrders(blocks: ReportBlock[]): ReportBlock[]
export function cloneTemplateBlocks(blocks: ReportBlock[]): ReportBlock[]
export function getPreviewData(block: ReportBlock): Record<string, unknown>
export function estimateBlocksBytes(blocks: ReportBlock[]): number
export const REPORT_TEMPLATE_NAMES: Record<string, string>  // full_analysis→完整市场分析 等
```

- `createBlock`：`id = 'block_' + (crypto.randomUUID?.() ?? fallback)`；深拷贝 defaultConfig；`data={}`。
- `normalizeBlockOrders`：返回新数组，`order = index`。
- `cloneTemplateBlocks`：深拷贝并重新生成 id，order 重新归一化。
- `getPreviewData`：`Object.keys(block.data).length > 0` 时返回 `block.data`；否则按 type 返回稳定示例数据（用 block.id 的字符哈希决定数值，保证同 id 每次一致）。
- 图表示例数据：`categories` 7 项、`series` 1-3 项；饼图 `series:[{name,value}]`；雷达 `indicators/series`。
- 表格/画像/痛点/机会的示例数据形状见 spec 第 7 节。
- `estimateBlocksBytes`：`new Blob([JSON.stringify(blocks)]).size`。
- `REPORT_TEMPLATE_NAMES` 映射三个内置 code 到中文名；未知 code 回退 code 本身。

- [ ] **Step 5: 类型检查**

Run: `cd frontend && npx vue-tsc --noEmit`
Expected: exit 0，无 unused 报错。

- [ ] **Step 6: 提交**

```bash
git add frontend/package.json frontend/package-lock.json \
        frontend/src/types/report.ts frontend/src/api/report.ts \
        frontend/src/utils/reportBlocks.ts
git commit -m "feat(report-editor): 增加报告类型、接口与组件注册表" \
           -m "Co-Authored-By: Claude Code <noreply@anthropic.com>"
```

---

### Task 2: Pinia store 与编辑 composable

**Files:**
- Create: `frontend/src/stores/report.ts`
- Create: `frontend/src/composables/useReportEditor.ts`

**Interfaces:**
- Consumes: Task 1 的 `reportApi`、`Report`、`ReportBlock`、`ReportTemplate`、`createBlock`、`normalizeBlockOrders`、`cloneTemplateBlocks`、`estimateBlocksBytes`。
- Produces: `useReportStore`（`currentReport`、`isDirty`、`isSaving`、`lastSavedAt`、`saveError`、`setReport`、`applySaved`、`markDirty`、`setSaving`、`setSaveError`、`reset`）。
- Produces: `useReportEditor(reportId: Ref<number>)` 返回 spec 第 8.2 节列出的全部字段，`saveNow/retrySave` 返回 `Promise<boolean>`。

- [ ] **Step 1: 创建 store**

```ts
export const useReportStore = defineStore('report', () => {
  const currentReport = ref<Report | null>(null)
  const isDirty = ref(false)
  const isSaving = ref(false)
  const lastSavedAt = ref<number | null>(null)
  const saveError = ref<string | null>(null)

  function setReport(report: Report): void
  function applySaved(report: Report): void
  function markDirty(): void
  function setSaving(value: boolean): void
  function setSaveError(message: string | null): void
  function reset(): void
  return { currentReport, isDirty, isSaving, lastSavedAt, saveError,
           setReport, applySaved, markDirty, setSaving, setSaveError, reset }
})
```

`setReport` 清 dirty/saveError；`applySaved` 写 currentReport、`lastSavedAt=Date.now()`、清 dirty/saveError。

- [ ] **Step 2: 创建 composable**

导出接口：

```ts
export interface UseReportEditorReturn {
  blocks: Ref<ReportBlock[]>
  title: Ref<string>
  coverConfig: Ref<CoverConfig>
  settings: Ref<ReportSettings>
  templateCode: Ref<string | null>
  loading: Ref<boolean>
  error: Ref<string>
  canUndo: ComputedRef<boolean>
  canRedo: ComputedRef<boolean>
  lastSavedLabel: ComputedRef<string>
  load: () => Promise<void>
  addBlock: (type: ReportBlockType, index?: number) => void
  removeBlock: (id: string) => void
  moveBlock: (from: number, to: number) => void
  updateBlock: (id: string, patch: Partial<Pick<ReportBlock, 'config' | 'data'>>) => void
  updateBlockConfig: (id: string, patch: Record<string, unknown>) => void
  updateTitle: (value: string) => void
  updateCover: (patch: Partial<CoverConfig>) => void
  updateSettings: (patch: Partial<ReportSettings>) => void
  applyTemplate: (template: ReportTemplate) => void
  beginHistory: () => void
  commitBlocks: () => void
  undo: () => void
  redo: () => void
  saveNow: () => Promise<boolean>
  retrySave: () => Promise<boolean>
}
```

实现要点：

- `load()`：`reportApi.detail(reportId.value)`；blocks 按 order 排序并 `normalizeBlockOrders`；写入 refs 和 store；清空历史；catch 设置 `error` 并保持 `loading=false`。
- 历史快照 `{ title, blocks, coverConfig, settings, templateCode }`，JSON 深拷贝；`HISTORY_LIMIT = 50`。
- `pushHistory(key?)`：若提供 key 且距上次 push <500ms 且 key 相同，替换栈顶；否则 push 并清空 redo。
- `addBlock(type, index?)`：先 pushHistory；`createBlock(type, order)` 插入；`commitBlocks()`。
- `removeBlock`：pushHistory；过滤；`commitBlocks()`。
- `moveBlock`：pushHistory；splice 移动；`commitBlocks()`。
- `updateBlock`：pushHistory(`block:${id}`)；合并 config/data；`commitBlocks()`。
- `updateBlockConfig`：pushHistory(`config:${id}`)；`config = {...config, ...patch}`；`commitBlocks()`。
- `updateTitle/updateCover/updateSettings`：pushHistory 带对应 key；更新；`markDirty` + `scheduleSave`。
- `applyTemplate`：pushHistory；`blocks = cloneTemplateBlocks(template.defaultBlocks)`；`templateCode = template.code`；`markDirty` + `scheduleSave`。
- `commitBlocks`：`blocks = normalizeBlockOrders(blocks.value)`；`markDirty`；`scheduleSave`。
- `beginHistory()`：`pushHistory('drag')`，供拖拽 start 调用；同一 key 500ms 内重复调用只替换栈顶，避免一次拖拽产生两条相同快照。若上一个 key 不是 `drag`，仍正常新入栈。
- `saveReport()`：若 `!store.isDirty` 直接返回 true；若 `store.isSaving` 返回当前 `savePromise`（没有则返回 true），不能在上一次保存未完成时放行路由离开；前端预检 200 块/1 MiB；`PUT` 传 `{title, templateCode, description: currentReport?.description ?? null, coverConfig, blocks, settings}`；成功 `store.applySaved`；失败 `store.setSaveError`；返回 boolean；finally 清 isSaving 与 savePromise。
- `scheduleSave = useDebounceFn(saveReport, 2000)`；`saveNow` 先 `scheduleSave.cancel()` 再 `saveReport()`；若已有 `savePromise` 则 await 它。
- `lastSavedLabel` 用 `useNow({ interval: 30_000 })` 与 `store.lastSavedAt` 计算“已保存 · 刚刚/N 分钟前/N 小时前”；无保存时返回“未保存”。
- `onMounted` 注册 `beforeunload`（dirty 时 preventDefault）；`onBeforeUnmount` 移除并 cancel。
- `canUndo/canRedo` 为栈长度 computed。

- [ ] **Step 3: 类型检查**

Run: `cd frontend && npx vue-tsc --noEmit`
Expected: exit 0。

- [ ] **Step 4: 提交**

```bash
git add frontend/src/stores/report.ts frontend/src/composables/useReportEditor.ts
git commit -m "feat(report-editor): 增加报告编辑状态与自动保存" \
           -m "Co-Authored-By: Claude Code <noreply@anthropic.com>"
```

---

### Task 3: 图表渲染器与四类图表 block

**Files:**
- Create: `frontend/src/components/reports/ReportChart.vue`
- Create: `frontend/src/components/reports/blocks/TrendChartBlock.vue`
- Create: `frontend/src/components/reports/blocks/BarChartBlock.vue`
- Create: `frontend/src/components/reports/blocks/PieChartBlock.vue`
- Create: `frontend/src/components/reports/blocks/RadarChartBlock.vue`

**Interfaces:**
- Consumes: `ReportBlock` 的 `config/data` 类型。
- Produces: 四个 block 组件，props 均为 `{ config: Record<string, unknown>; data: Record<string, unknown>; editable: boolean }`。
- Produces: `ReportChart` props `{ type: 'line' | 'bar' | 'pie' | 'radar'; config: Record<string, unknown>; data: Record<string, unknown> }`。

- [ ] **Step 1: 实现 `ReportChart.vue`**

- `echarts.init` + `setOption` + `resize` + `dispose`；暗色用 `MutationObserver` 监听 `documentElement.class`，与 `TrendChart.vue` 一致。
- data 解析：
  - line/bar：`data.categories: string[]`、`data.series: Array<{name:string; data:number[]}>`。
  - pie：`data.series: Array<{name:string; value:number}>`。
  - radar：`data.indicators: Array<{name:string; max:number}>`、`data.series: Array<{name:string; values:number[]}>`。
- 缺失/类型不符时渲染空图（不抛错）。
- `config.timeRange` 只作为副标题/轴提示，不改变数据。
- 高度 280px；容器 `w-full`。

- [ ] **Step 2: 四个薄封装**

每个文件：

```vue
<script setup lang="ts">
import ReportChart from '../ReportChart.vue'

defineProps<{
  config: Record<string, unknown>
  data: Record<string, unknown>
  editable: boolean
}>()
</script>

<template>
  <div class="rounded-lg border border-neutral-200 bg-white p-4">
    <p class="mb-3 text-sm font-medium text-neutral-700">趋势图 / 柱状图 / 饼图 / 雷达图</p>
    <ReportChart type="line|bar|pie|radar" :config="config" :data="data" />
  </div>
</template>
```

`editable` 可以不参与渲染，但 props 必须声明。

- [ ] **Step 3: 类型检查**

Run: `cd frontend && npx vue-tsc --noEmit`
Expected: exit 0。

- [ ] **Step 4: 提交**

```bash
git add frontend/src/components/reports/ReportChart.vue \
        frontend/src/components/reports/blocks/TrendChartBlock.vue \
        frontend/src/components/reports/blocks/BarChartBlock.vue \
        frontend/src/components/reports/blocks/PieChartBlock.vue \
        frontend/src/components/reports/blocks/RadarChartBlock.vue
git commit -m "feat(report-editor): 增加图表渲染器与四类图表块" \
           -m "Co-Authored-By: Claude Code <noreply@anthropic.com>"
```

---

### Task 4: 其余 9 类 block

**Files:**
- Create: `frontend/src/components/reports/blocks/CoverBlock.vue`
- Create: `frontend/src/components/reports/blocks/ScoreBlock.vue`
- Create: `frontend/src/components/reports/blocks/TableBlock.vue`
- Create: `frontend/src/components/reports/blocks/PersonaBlock.vue`
- Create: `frontend/src/components/reports/blocks/PainPointsBlock.vue`
- Create: `frontend/src/components/reports/blocks/OpportunityGridBlock.vue`
- Create: `frontend/src/components/reports/blocks/AIInsightBlock.vue`
- Create: `frontend/src/components/reports/blocks/RichTextBlock.vue`
- Create: `frontend/src/components/reports/blocks/PageBreakBlock.vue`

**Interfaces:**
- Consumes: Task 1 的类型；`@tiptap/vue-3`、`@tiptap/starter-kit`。
- Produces: 9 个 block 组件，props 均为 `{ config, data, editable }`；CoverBlock 额外 `reportTitle?: string`、`coverConfig?: CoverConfig`；RichTextBlock 额外 emit `update:config`（`{ html: string }`）。

- [ ] **Step 1: 实现展示型 block**

- `CoverBlock`：标题取 `reportTitle`；副标题 `coverConfig?.subtitle || config.subtitle`；有 `coverConfig.brandLogo` 时显示 `<img>`，否则品牌渐变占位；主色作为装饰条。`editable` 不影响展示（编辑通过配置面板）。
- `ScoreBlock`：从 `data.score`（number，缺省 82）渲染环形分数 + `data.breakdown` 数组；无 breakdown 时显示三条示例分项。
- `TableBlock`：`data.rows` 为 `Array<Record<string, string|number>>`；列取 `config.columns`（string[]）或首行 keys；空数据渲染 2 行示例。
- `PersonaBlock`：`data.personas` 数组卡片；空数据时 2 张示例。
- `PainPointsBlock`：`data.items` 列表；severity 0-5 用宽度条；空数据 3 条示例。
- `OpportunityGridBlock`：`data.items` 二维网格（impact/effort）；空数据 4 条示例。
- `AIInsightBlock`：`config.content` 字符串；空时显示“点击配置输入 AI 洞察”；右上角“AI 洞察”徽标；`autoRefresh` 只显示标签。
- `PageBreakBlock`：虚线 + “分页”标签。

所有组件对 `config/data` 做防御性取值（`typeof` 检查），不因缺字段抛错。

- [ ] **Step 2: 实现 `RichTextBlock.vue`**

- `useEditor({ extensions: [StarterKit.configure({ history: false })], content: config.html, editable })`；若安装的是 TipTap v3 且 StarterKit 用 `undoRedo` 配置项，则改为 `{ undoRedo: false }`（以实际版本为准），确保不使用内置 history。
- `onUpdate` emit `update:config`，payload `{ html: editor.getHTML() }`。
- `watch(() => config.html, ...)`：与 `editor.getHTML()` 不同才 `setContent`，避免循环。
- `editable=false` 时仍用 editor 渲染（只读），不使用 `v-html`。
- 可编辑时顶部显示迷你工具栏：粗体、斜体、标题、无序列表、有序列表；按钮调用 `editor.chain().focus().toggle...().run()`。
- ProseMirror 样式：`min-h-[80px] outline-none`，`p` 间距、列表样式。
- 组件卸载时 `editor.destroy()`（`useEditor` 自动处理；若手动 watch 需确认）。

- [ ] **Step 3: 类型检查**

Run: `cd frontend && npx vue-tsc --noEmit`
Expected: exit 0；无 `v-html`。

- [ ] **Step 4: 提交**

```bash
git add frontend/src/components/reports/blocks
git commit -m "feat(report-editor): 增加封面、表格、画像、富文本等内容块" \
           -m "Co-Authored-By: Claude Code <noreply@anthropic.com>"
```

---

### Task 5: BlockRenderer、组件面板与画布拖拽

**Files:**
- Create: `frontend/src/components/reports/BlockRenderer.vue`
- Create: `frontend/src/components/reports/BlockPalette.vue`
- Create: `frontend/src/components/reports/ReportCanvas.vue`

**Interfaces:**
- Consumes: Task 1 `BLOCK_LIST`/`createBlock`/`normalizeBlockOrders`/`getPreviewData`；Task 3/4 全部 block 组件。
- Produces: `BlockRenderer` props `{ block, editable, reportTitle?, coverConfig? }`，emits `configure(id)`、`remove(id)`、`update(id, patch)`。
- Produces: `BlockPalette` emits `drag-start`。
- Produces: `ReportCanvas` props `{ editable, preview, reportTitle?, coverConfig? }`，`v-model` blocks；emits `drag-start`、`change`、`configure(id)`、`remove(id)`、`update(id, patch)`。

- [ ] **Step 1: 实现 `BlockRenderer.vue`**

- `componentMap: Record<ReportBlockType, Component>` 映射 13 种；未知 type 显示占位。
- `resolvedData = getPreviewData(block)`；传给子组件 `:config="block.config" :data="resolvedData" :editable="editable"`。
- CoverBlock 额外传 `:report-title`、`:cover-config`。
- 外层 `group relative rounded-lg border border-transparent hover:border-brand-400 transition-colors`。
- 操作区绝对定位右上，`opacity-0 group-hover:opacity-100 focus-within:opacity-100`；三个按钮：拖动（class `block-drag-handle`，`GripVerticalIcon`）、配置（`Cog6ToothIcon`）、删除（`TrashIcon`）。`editable=false` 时整块不渲染操作区。
- 拖动手柄用 `cursor-grab active:cursor-grabbing`；拖动时不要触发点击。
- 子组件 `update:config` 转发 `emit('update', block.id, { config })`。

- [ ] **Step 2: 实现 `BlockPalette.vue`**

- `VueDraggable` 绑定 `paletteItems = ref(BLOCK_LIST)`；`group="{ name: 'report-blocks', pull: 'clone', put: false }"`、`:sort="false"`、`:clone="cloneDefinition"`。
- `cloneDefinition(def: BlockDefinition) => createBlock(def.type, 0)`。
- `@start="emit('drag-start')"`。
- 每项显示图标、label、description（description 可 `line-clamp-2`），点击 `emit('add', def.type)`。
- 140px 宽、`overflow-y-auto`、`space-y-2`、选中/悬停样式与设计系统一致。
- props：`disabled?: boolean`；disabled 时不响应点击/拖拽（`sort=false` + `:disabled="disabled"`）。

- [ ] **Step 3: 实现 `ReportCanvas.vue`**

- `const blocks = defineModel<ReportBlock[]>({ required: true })`。
- `VueDraggable`：`v-model="blocks"`、`group="report-blocks"`、`handle=".block-drag-handle"`、`:animation="180"`、`ghost-class="block-ghost"`、`chosen-class="block-chosen"`、`drag-class="block-drag"`。
- `@start="emit('drag-start')"`；`@end`/`@add` 都 emit `change`（页面调用 `commitBlocks`）。
- 外层滚动区 + 居中 A4 纸：`w-[794px] max-w-full min-h-[1123px] bg-white p-12 shadow-xl`。
- 循环 `BlockRenderer`，传 `reportTitle/coverConfig`；事件透传。
- 空状态：虚线框“从左侧拖拽组件开始”。
- 底部固定提示“拖拽组件到此处”，`border-dashed border-brand-300 text-brand-500`。
- scoped CSS：`.block-ghost { opacity:.45; border:2px dashed #6366F1; background:#EEF0FF; }`；`.block-chosen`/`.block-drag` 轻微阴影。
- `preview` 为 true 时隐藏底部提示和操作区（`editable=false` 已足够）。

- [ ] **Step 4: 类型检查**

Run: `cd frontend && npx vue-tsc --noEmit`
Expected: exit 0。

- [ ] **Step 5: 提交**

```bash
git add frontend/src/components/reports/BlockRenderer.vue \
        frontend/src/components/reports/BlockPalette.vue \
        frontend/src/components/reports/ReportCanvas.vue
git commit -m "feat(report-editor): 增加画布、组件面板与拖拽渲染" \
           -m "Co-Authored-By: Claude Code <noreply@anthropic.com>"
```

---

### Task 6: 配置面板、导出面板与模板选择

**Files:**
- Create: `frontend/src/components/reports/BlockConfigPanel.vue`
- Create: `frontend/src/components/reports/ExportPanel.vue`
- Create: `frontend/src/components/reports/TemplateSelector.vue`

**Interfaces:**
- Consumes: Task 1 类型与 `templateApi`；Task 5 `BlockRenderer` 的 configure 事件。
- Produces: `BlockConfigPanel` props `{ open, block, coverConfig }`，emits `close`、`update(id, config)`、`update-cover(patch)`。
- Produces: `ExportPanel` props `{ coverConfig, settings }`，emits `update:coverConfig`、`update:settings`、`export`、`share`。
- Produces: `TemplateSelector` props `{ open }`，emits `close`、`select(template)`。

- [ ] **Step 1: `BlockConfigPanel.vue`**

- `Teleport` 到 body；`Transition` 从右滑入；`fixed top-16 bottom-0 right-0 w-[320px] z-40 bg-surface border-l shadow-2xl`；遮罩可选（点击关闭）。
- 头部：block label + 关闭；底部“完成”。
- `watch(block, ...)` 初始化表单；按 type 渲染 spec 第 9.6 节表格中的字段。
- 字段组件用原生 input/select/textarea + Tailwind；多选用 checkbox 组。
- cover 的副标题输入 emit `update-cover({ subtitle })`；其他 emit `update(block.id, nextConfig)`。
- `page_break`/`rich_text` 显示说明文案。
- Esc 关闭。
- 移动端由父组件不渲染；组件本身不做媒体查询。

- [ ] **Step 2: `ExportPanel.vue`**

- 170px 宽、`space-y-4 text-xs`、`overflow-y-auto`。
- 导出格式复选框本地状态：PDF 默认选中，PPT/Excel/在线链接可勾选。
- 内容选项：数据来源注释/图表交互/品牌 → emit `update:settings({ showDataSources/showCharts/showLogo })`；原始数据附录仅本地。
- 品牌：`input type="color"` 值 `coverConfig.brandColor ?? '#6366F1'`；URL 输入 ≤500，emit `update:coverConfig({ brandLogo })`；上传按钮 `input[type=file]` → `URL.createObjectURL` 仅本地预览，toast 提示“上传仅预览，持久化请填写 URL”。
- 定时生成：`el-switch` 或原生 checkbox + cron 输入；切换 toast “定时生成将在后续版本接入”，不保存。
- 底部两个按钮：主“导出 PDF” emit export；次“分享链接” emit share。
- 不发起任何网络请求。

- [ ] **Step 3: `TemplateSelector.vue`**

- Headless UI `Dialog` + `DialogPanel` + `DialogTitle` + Transition（与 `CustomUploadWizard.vue` 一致）。
- 打开时 `templateApi.list()`；loading/error/retry；网格 3 列（小屏 1-2 列）。
- 卡片显示名称、描述、页数、`isPremium` 徽标、缩略图占位（渐变）。
- 点击卡片 emit `select(template)`，不自行关闭；父组件处理 confirm/套用后关闭。
- 空列表显示“暂无模板”。

- [ ] **Step 4: 类型检查**

Run: `cd frontend && npx vue-tsc --noEmit`
Expected: exit 0。

- [ ] **Step 5: 提交**

```bash
git add frontend/src/components/reports/BlockConfigPanel.vue \
        frontend/src/components/reports/ExportPanel.vue \
        frontend/src/components/reports/TemplateSelector.vue
git commit -m "feat(report-editor): 增加配置、导出与模板面板" \
           -m "Co-Authored-By: Claude Code <noreply@anthropic.com>"
```

---

### Task 7: 编辑器页面与交互编排

**Files:**
- Create: `frontend/src/views/reports/ReportEditView.vue`

**Interfaces:**
- Consumes: Task 2 `useReportEditor`；Task 5 `BlockPalette`/`ReportCanvas`；Task 6 三个面板；`confirm`/`toast`。
- Produces: 完整编辑器页面；`onBeforeRouteLeave` 保存保护；快捷键；预览/移动端模式。

- [ ] **Step 1: 页面结构与加载**

- `const reportId = computed(() => Number(route.params.id))`；按页面实际使用解构 composable（项目开启 `noUnusedLocals`，不要解构未使用项）：
  ```ts
  const {
    blocks, title, coverConfig, settings,
    loading, error, canUndo, canRedo, lastSavedLabel,
    load, addBlock, removeBlock, updateBlock, updateBlockConfig,
    updateTitle, updateCover, updateSettings, applyTemplate,
    beginHistory, commitBlocks, undo, redo, saveNow, retrySave,
  } = useReportEditor(reportId)
  ```
  顶层 refs 在模板中自动解包，`v-model="blocks"` 才能正确绑定。`const reportStore = useReportStore()`；`onMounted(load)`。
- `const isMobile = useMediaQuery('(max-width: 1023px)')`；`const editable = computed(() => !previewing.value && !isMobile.value)`。
- 加载失败/非法 id：toast + `router.replace('/reports')`。
- 外层 `-m-6 lg:-m-8 h-[calc(100vh-4rem)] flex flex-col bg-[color:var(--color-canvas)]`。
- 顶栏：返回 `/reports`、受控标题输入（`:value="title"` + `@input="updateTitle(($event.target as HTMLInputElement).value)"`）、保存状态、错误图标、预览/版本/AI 优化/模板按钮。
- 保存状态：`isSaving ? '保存中…' : isDirty ? '有未保存更改' : lastSavedLabel`。
- 错误：红色 `ExclamationCircleIcon`，`title="保存失败，点击重试"`，点击 `retrySave`；同时显示 `saveError` 文本 title。
- AI 指令栏：输入 + 提交；提交 toast “AI 优化将在后续版本接入”，清空输入；移动端/预览隐藏。
- 主体：`BlockPalette` 140px / `ReportCanvas` flex-1 / `ExportPanel` 170px；左右在 `<lg` 隐藏。
- 配置面板：`configBlockId` ref；`configBlock = blocks.find(...)`；`BlockConfigPanel @update="updateBlockConfig" @update-cover="updateCover"`。
- 模板选择：`templateOpen`；`@select` 时若 `isDirty` 先 `confirm('切换模板会替换当前内容，是否继续？')`；确认后 `applyTemplate(template)`，关闭弹窗。
- 预览：`previewing` ref；打开时隐藏左右面板/AI 栏/操作区，画布 `editable=false`；顶栏“退出预览”。
- 版本弹窗：显示 `currentReport.version` 与占位文案。
- 导出/分享：toast “导出/分享能力将在后续版本接入”。
- 移动端：使用前面定义的 `isMobile`/`editable`；显示黄色提示条，标题 input `readonly`，隐藏左右面板/AI/配置。

- [ ] **Step 2: 拖拽/历史/保存接线**

- `BlockPalette @drag-start="beginHistory"`、`@add="addBlock"`。
- `ReportCanvas v-model="blocks" @drag-start="beginHistory" @change="commitBlocks" @configure="configBlockId = $event" @remove="removeBlock" @update="updateBlock"`。
- 拖拽从面板进入时 `drag-start` 先入历史；`change` 再归一化/保存。
- 标题/封面/设置变化直接调用 editor 方法（内部已防抖）。

- [ ] **Step 3: 路由离开与快捷键**

```ts
import { onBeforeRouteLeave } from 'vue-router'

onBeforeRouteLeave(async () => {
  if (!reportStore.isDirty) return true
  const ok = await saveNow()
  if (ok) return true
  return await confirm('保存失败，离开将丢失未保存的修改。仍要离开吗？', '未保存的修改', {
    confirmText: '仍要离开', cancelText: '留在页面', danger: true,
  })
})
```

- `onMounted` 注册 `keydown`：
  - `(metaKey || ctrlKey) && key === 's'` → preventDefault + `saveNow()`；
  - `(metaKey || ctrlKey) && key === 'z'` → preventDefault；shift ? `redo()` : `undo()`；
  - 所有目标（含 input/contenteditable）都走全局栈。
- `onBeforeUnmount` 移除监听。

- [ ] **Step 4: 类型检查**

Run: `cd frontend && npx vue-tsc --noEmit`
Expected: exit 0。

- [ ] **Step 5: 提交**

```bash
git add frontend/src/views/reports/ReportEditView.vue
git commit -m "feat(report-editor): 增加三栏报告编辑页面" \
           -m "Co-Authored-By: Claude Code <noreply@anthropic.com>"
```

---

### Task 8: 报告列表、路由、导航与文档

**Files:**
- Create: `frontend/src/views/reports/ReportListView.vue`
- Modify: `frontend/src/router/index.ts`
- Modify: `frontend/src/layouts/MainLayout.vue`
- Modify: `CLAUDE.md`
- Add: `docs/superpowers/specs/2026-12-04-report-editor-design.md`
- Add: `docs/superpowers/plans/2026-12-04-report-editor.md`

**Interfaces:**
- Consumes: Task 1 `reportApi`/`templateApi`/`REPORT_TEMPLATE_NAMES`；Task 7 编辑器路由目标。
- Produces: `/reports` 列表 + 创建；`/reports/:id/edit`；主导航“报告”。

- [ ] **Step 1: `ReportListView.vue`**

- `PageHeader` 标题“报告”，操作“新建报告”。
- 列表状态：`reports`、`loading`、`error`、`page`、`total`；`reportApi.list({page,size:12,keyword,status})`。
- 筛选：关键词输入（回车/按钮触发）、状态 select（全部/草稿/已发布/已归档）。
- 卡片/行显示：标题、模板中文名（`REPORT_TEMPLATE_NAMES[templateCode] ?? templateCode ?? '无模板'`）、状态徽标、`版本 vN`、更新时间（`dayjs` 格式化）。
- 点击进入 `/reports/${id}/edit`。
- 空状态：说明 + 新建按钮；错误态：重试。
- 分页：上一页/下一页，显示 `page/totalPages`。

- [ ] **Step 2: 创建弹窗**

- Headless UI Dialog；字段：
  - 标题（必填，≤200）；
  - 项目 select：`projectApi.list({page:1,size:100})` 后过滤 `status !== 2`；空时提示先去创建项目；
  - 模板 select：`templateApi.list()`；默认第一个/`full_analysis`。
- 提交 `reportApi.create({ projectId, title, templateCode })`；成功后 `router.push('/reports/' + report.id + '/edit')`。
- 提交中禁用按钮；失败 toast 保持弹窗。

- [ ] **Step 3: 路由与导航**

- `router/index.ts` 增加：
  - `/reports` → `ReportListView`，`meta: { title:'报告', requiresAuth:true, breadcrumb:['报告'] }`；
  - `/reports/:id/edit` → `ReportEditView`，`meta: { title:'编辑报告', requiresAuth:true, breadcrumb:['报告','编辑'] }`。
- `MainLayout.vue` `primaryNav` 在“项目”后加 `{ path:'/reports', label:'报告', icon: DocumentTextIcon }`；导入 `DocumentTextIcon`。
- 管理员“数据源”入口保持在最后。

- [ ] **Step 4: 文档**

- `CLAUDE.md` 前端架构后增加“报告编辑器（Phase 3）”：
  - 路由 `/reports`、`/reports/:id/edit`；状态在 `useReportEditor`，store 只存元信息。
  - 13 种 block 由 `BlockRenderer` 映射；图表共用 `ReportChart`；富文本 TipTap，禁用内置 history，不用 `v-html`。
  - 自动保存 2s，离开前保存；导出/版本/AI/定时/分享为占位。
  - 移动端只读；依赖 `vue-draggable-plus` + TipTap。
- 提交 spec/plan。

- [ ] **Step 5: 全量构建**

Run: `cd frontend && npm run build`
Expected: `vue-tsc` 无错误，`vite build` 成功，exit 0。

- [ ] **Step 6: 提交**

```bash
git add frontend/src/views/reports/ReportListView.vue frontend/src/router/index.ts \
        frontend/src/layouts/MainLayout.vue CLAUDE.md \
        docs/superpowers/specs/2026-12-04-report-editor-design.md \
        docs/superpowers/plans/2026-12-04-report-editor.md
git commit -m "feat(report-editor): 增加报告列表、路由与导航入口" \
           -m "Co-Authored-By: Claude Code <noreply@anthropic.com>"
```

---

## 手工验收（Task 8 后）

前端无测试框架；由实现者/审查者按以下清单在浏览器验证，并在报告中记录结果：

1. `/reports` 新建报告 → 自动进入编辑器；刷新列表可见。
2. 从左侧拖入趋势图、富文本、分页；画布出现，顺序正确；拖动排序后刷新仍保持。
3. 删除 block → Cmd+Z 恢复；再 Cmd+Shift+Z 重做。
4. 配置面板修改趋势图指标/时间范围 → 预览立即变化；2 秒后显示“已保存”。
5. 刷新页面内容不丢；标题旁无错误图标。
6. 断网或模拟 PUT 失败 → 红色感叹号 + “保存失败，点击重试”；恢复网络后点击重试成功。
7. 切换模板 → 内容替换、`templateCode` 更新；Cmd+Z 恢复旧内容。
8. 预览模式隐藏编辑 UI；`showCharts=false` 时图表隐藏，退出预览后编辑模式仍显示。
9. 窗口缩到 <1024px → 只读画布 + 提示，侧栏/配置/AI 栏消失。
10. 离开页面时 dirty → 自动保存；保存失败弹确认。

## 自检记录

- **Spec 覆盖**：Task 1 类型/API/注册表；Task 2 状态/历史/保存；Task 3 图表；Task 4 其余 block；Task 5 拖拽画布/渲染；Task 6 面板；Task 7 页面/快捷键/移动端；Task 8 列表/路由/文档。
- **类型一致性**：`useReportEditor` 返回字段在 Task 7 消费一致；`ReportCanvas` v-model 与 `blocks` 类型一致；`BlockConfigPanel` 的 cover 专用 `update-cover` 与 `updateCover` 对齐。
- **Review Focus 覆盖**：离开保存（Task 7）、拖拽 id/order（Task 5+7）、富文本安全/单一历史（Task 2+4）、模板/封面（Task 6+7）、移动端/预览开关（Task 7+6）。
- **无自动化测试**：项目没有前端测试框架；不新增框架，验证为 `vue-tsc` + `npm run build` + 手工清单。
