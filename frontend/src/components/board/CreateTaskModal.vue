<script setup lang="ts">
import { reactive, ref } from 'vue'
import { PlusIcon, XMarkIcon } from '@heroicons/vue/24/outline'
import AppButton from '@/components/ui/AppButton.vue'
import { toast } from '@/utils/feedback'
import type { CreateTaskInput } from '@/api/board'
import type { BoardCategory, BoardPriority, BoardStatus, BoardTask } from '@/types/board'
import type { TeamMember } from '@/types/team'

const props = withDefaults(
  defineProps<{
    members: TeamMember[]
    createTask: (data: CreateTaskInput) => Promise<BoardTask>
    defaultStatus?: BoardStatus
  }>(),
  { defaultStatus: 'todo' },
)

const emit = defineEmits<{ close: []; created: [] }>()

const STATUS_OPTIONS: { value: BoardStatus; label: string }[] = [
  { value: 'todo', label: '待办' },
  { value: 'in_progress', label: '进行中' },
  { value: 'review', label: '待审核' },
  { value: 'done', label: '已完成' },
]

const CATEGORY_OPTIONS: { value: BoardCategory; label: string }[] = [
  { value: 'research', label: '研究' },
  { value: 'competitor', label: '竞品' },
  { value: 'persona', label: '用户画像' },
  { value: 'strategy', label: '策略' },
  { value: 'report', label: '报告' },
  { value: 'tech', label: '技术' },
  { value: 'custom', label: '自定义' },
]

const PRIORITY_OPTIONS: { value: BoardPriority; label: string }[] = [
  { value: 'low', label: '低' },
  { value: 'normal', label: '普通' },
  { value: 'high', label: '高' },
  { value: 'urgent', label: '紧急' },
]

const form = reactive({
  title: '',
  description: '',
  status: props.defaultStatus,
  category: 'research' as BoardCategory,
  priority: 'normal' as BoardPriority,
  assigneeId: null as number | null,
  dueDate: '',
})

const submitting = ref(false)
const errorMsg = ref('')
const visible = ref(true)

function close(): void {
  visible.value = false
  setTimeout(() => emit('close'), 180)
}

async function submit(): Promise<void> {
  const title = form.title.trim()
  if (!title || submitting.value) return
  submitting.value = true
  errorMsg.value = ''
  try {
    await props.createTask({
      title,
      description: form.description.trim() || null,
      status: form.status,
      category: form.category,
      priority: form.priority,
      assigneeId: form.assigneeId,
      dueDate: form.dueDate || null,
    })
    emit('created')
  } catch (e) {
    errorMsg.value = e instanceof Error ? e.message : '创建任务失败'
    toast.error(errorMsg.value)
  } finally {
    submitting.value = false
  }
}
</script>

<template>
  <Teleport to="body">
    <transition name="fade">
      <div v-if="visible" class="fixed inset-0 z-[1000] flex items-center justify-center p-4">
        <div class="absolute inset-0 bg-neutral-900/60 backdrop-blur-sm" @click="close" />

        <transition
          appear
          enter-active-class="transition duration-200 ease-out"
          enter-from-class="opacity-0 scale-95 translate-y-2"
          enter-to-class="opacity-100 scale-100 translate-y-0"
        >
          <div class="relative flex max-h-[92vh] w-full max-w-xl flex-col overflow-hidden rounded-2xl border border-[color:var(--color-border)] bg-[color:var(--color-surface-elevated)] shadow-overlay">
            <!-- Header -->
            <div class="flex items-start justify-between border-b border-[color:var(--color-border)] px-6 py-5">
              <div class="flex items-start gap-3">
                <div class="flex h-10 w-10 flex-shrink-0 items-center justify-center rounded-lg bg-brand-100 dark:bg-brand-500/15">
                  <PlusIcon class="h-5 w-5 text-brand-600 dark:text-brand-400" />
                </div>
                <div>
                  <h3 class="text-base font-semibold text-neutral-900 dark:text-neutral-100">新增任务</h3>
                  <p class="mt-0.5 text-xs text-neutral-500">创建后可在看板中拖拽调整状态</p>
                </div>
              </div>
              <button
                class="rounded p-1 text-neutral-400 hover:bg-neutral-100 hover:text-neutral-700 dark:hover:bg-neutral-800 dark:hover:text-neutral-200"
                @click="close"
              >
                <XMarkIcon class="h-5 w-5" />
              </button>
            </div>

            <!-- Body -->
            <div class="flex-1 space-y-4 overflow-y-auto px-6 py-5">
              <div>
                <label class="mb-1.5 block text-[13px] font-medium text-neutral-700 dark:text-neutral-300">
                  任务标题 <span class="text-red-500">*</span>
                </label>
                <input
                  v-model="form.title"
                  type="text"
                  maxlength="200"
                  placeholder="例如：梳理竞品定价策略"
                  class="w-full rounded-md border border-[color:var(--color-border)] bg-[color:var(--color-surface)] px-3.5 py-2.5 text-sm focus:border-brand-500 focus:outline-none focus:ring-2 focus:ring-brand-500/15"
                  @keyup.enter.prevent="submit"
                />
              </div>

              <div>
                <label class="mb-1.5 block text-[13px] font-medium text-neutral-700 dark:text-neutral-300">任务描述</label>
                <textarea
                  v-model="form.description"
                  rows="3"
                  maxlength="5000"
                  placeholder="补充任务背景、目标或验收标准"
                  class="w-full resize-none rounded-md border border-[color:var(--color-border)] bg-[color:var(--color-surface)] px-3.5 py-2.5 text-sm focus:border-brand-500 focus:outline-none focus:ring-2 focus:ring-brand-500/15"
                />
              </div>

              <div class="grid grid-cols-2 gap-3">
                <div>
                  <label class="mb-1.5 block text-[13px] font-medium text-neutral-700 dark:text-neutral-300">状态</label>
                  <select
                    v-model="form.status"
                    class="w-full rounded-md border border-[color:var(--color-border)] bg-[color:var(--color-surface)] px-3.5 py-2.5 text-sm focus:border-brand-500 focus:outline-none focus:ring-2 focus:ring-brand-500/15"
                  >
                    <option v-for="opt in STATUS_OPTIONS" :key="opt.value" :value="opt.value">{{ opt.label }}</option>
                  </select>
                </div>
                <div>
                  <label class="mb-1.5 block text-[13px] font-medium text-neutral-700 dark:text-neutral-300">分类</label>
                  <select
                    v-model="form.category"
                    class="w-full rounded-md border border-[color:var(--color-border)] bg-[color:var(--color-surface)] px-3.5 py-2.5 text-sm focus:border-brand-500 focus:outline-none focus:ring-2 focus:ring-brand-500/15"
                  >
                    <option v-for="opt in CATEGORY_OPTIONS" :key="opt.value" :value="opt.value">{{ opt.label }}</option>
                  </select>
                </div>
              </div>

              <div class="grid grid-cols-2 gap-3">
                <div>
                  <label class="mb-1.5 block text-[13px] font-medium text-neutral-700 dark:text-neutral-300">优先级</label>
                  <select
                    v-model="form.priority"
                    class="w-full rounded-md border border-[color:var(--color-border)] bg-[color:var(--color-surface)] px-3.5 py-2.5 text-sm focus:border-brand-500 focus:outline-none focus:ring-2 focus:ring-brand-500/15"
                  >
                    <option v-for="opt in PRIORITY_OPTIONS" :key="opt.value" :value="opt.value">{{ opt.label }}</option>
                  </select>
                </div>
                <div>
                  <label class="mb-1.5 block text-[13px] font-medium text-neutral-700 dark:text-neutral-300">负责人</label>
                  <select
                    v-model="form.assigneeId"
                    class="w-full rounded-md border border-[color:var(--color-border)] bg-[color:var(--color-surface)] px-3.5 py-2.5 text-sm focus:border-brand-500 focus:outline-none focus:ring-2 focus:ring-brand-500/15"
                  >
                    <option :value="null">未指派</option>
                    <option v-for="member in members" :key="member.userId" :value="member.userId">
                      {{ member.nickname || member.email }}
                    </option>
                  </select>
                </div>
              </div>

              <div>
                <label class="mb-1.5 block text-[13px] font-medium text-neutral-700 dark:text-neutral-300">截止日期</label>
                <input
                  v-model="form.dueDate"
                  type="date"
                  class="w-full rounded-md border border-[color:var(--color-border)] bg-[color:var(--color-surface)] px-3.5 py-2.5 text-sm focus:border-brand-500 focus:outline-none focus:ring-2 focus:ring-brand-500/15"
                />
              </div>

              <p v-if="errorMsg" class="text-sm text-red-500">{{ errorMsg }}</p>
            </div>

            <!-- Footer -->
            <div class="flex items-center justify-end gap-2 border-t border-[color:var(--color-border)] bg-[color:var(--color-surface-muted)]/40 px-6 py-4">
              <AppButton variant="ghost" @click="close">取消</AppButton>
              <AppButton variant="primary" :loading="submitting" :disabled="!form.title.trim()" @click="submit">
                {{ submitting ? '创建中…' : '创建任务' }}
              </AppButton>
            </div>
          </div>
        </transition>
      </div>
    </transition>
  </Teleport>
</template>
