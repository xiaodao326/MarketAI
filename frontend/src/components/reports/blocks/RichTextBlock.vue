<script setup lang="ts">
import { watch } from 'vue'
import { EditorContent, useEditor } from '@tiptap/vue-3'
import StarterKit from '@tiptap/starter-kit'

const props = defineProps<{
  config: Record<string, unknown>
  data: Record<string, unknown>
  editable: boolean
}>()

const emit = defineEmits<{
  'update:config': [payload: { html: string }]
}>()

function resolveHtml(value: unknown): string {
  return typeof value === 'string' ? value : '<p></p>'
}

// TipTap v3 用 undoRedo 关闭内置历史，撤销统一交给编辑器全局历史栈
const editor = useEditor({
  extensions: [StarterKit.configure({ undoRedo: false })],
  content: resolveHtml(props.config.html),
  editable: props.editable,
  onUpdate: ({ editor: current }) => {
    emit('update:config', { html: current.getHTML() })
  },
})

// 外部 config.html 变化（撤销/套模板）时同步内容，比较后再写入避免循环
watch(
  () => props.config.html,
  (value) => {
    const instance = editor.value
    if (!instance) return
    const html = resolveHtml(value)
    if (instance.getHTML() !== html) {
      instance.commands.setContent(html, { emitUpdate: false })
    }
  },
)

// 预览/编辑模式切换时同步可编辑状态
watch(
  () => props.editable,
  (value) => {
    // 第二个参数传 false，避免切换编辑/预览时触发 update 事件造成误标脏
    editor.value?.setEditable(value, false)
  },
)

function toolbarClass(active: boolean): string {
  return [
    'inline-flex h-7 min-w-7 items-center justify-center rounded px-1.5 text-xs transition-colors',
    active
      ? 'bg-brand-100 text-brand-700'
      : 'text-neutral-500 hover:bg-neutral-100 hover:text-neutral-800',
  ].join(' ')
}
</script>

<template>
  <div class="rounded-lg border border-neutral-200 bg-white p-4">
    <!-- 迷你工具栏：仅可编辑时展示 -->
    <div
      v-if="editable && editor"
      class="mb-2 flex flex-wrap items-center gap-1 border-b border-neutral-200 pb-2"
    >
      <button
        type="button"
        title="粗体"
        :class="toolbarClass(editor.isActive('bold'))"
        @click="editor.chain().focus().toggleBold().run()"
      >
        <span class="font-bold">B</span>
      </button>
      <button
        type="button"
        title="斜体"
        :class="toolbarClass(editor.isActive('italic'))"
        @click="editor.chain().focus().toggleItalic().run()"
      >
        <span class="italic">I</span>
      </button>
      <button
        type="button"
        title="标题"
        :class="toolbarClass(editor.isActive('heading', { level: 2 }))"
        @click="editor.chain().focus().toggleHeading({ level: 2 }).run()"
      >
        H2
      </button>
      <button
        type="button"
        title="无序列表"
        :class="toolbarClass(editor.isActive('bulletList'))"
        @click="editor.chain().focus().toggleBulletList().run()"
      >
        • 列表
      </button>
      <button
        type="button"
        title="有序列表"
        :class="toolbarClass(editor.isActive('orderedList'))"
        @click="editor.chain().focus().toggleOrderedList().run()"
      >
        1. 列表
      </button>
    </div>

    <EditorContent :editor="editor" class="rich-text" />
  </div>
</template>

<style scoped>
.rich-text :deep(.ProseMirror) {
  min-height: 80px;
  outline: none;
}

.rich-text :deep(.ProseMirror p) {
  margin: 0.5rem 0;
}

.rich-text :deep(.ProseMirror p:first-child) {
  margin-top: 0;
}

.rich-text :deep(.ProseMirror h2) {
  margin: 0.75rem 0 0.5rem;
  font-size: 1.125rem;
  font-weight: 600;
}

.rich-text :deep(.ProseMirror ul) {
  list-style: disc;
  padding-left: 1.25rem;
}

.rich-text :deep(.ProseMirror ol) {
  list-style: decimal;
  padding-left: 1.25rem;
}

.rich-text :deep(.ProseMirror li) {
  margin: 0.25rem 0;
}
</style>
