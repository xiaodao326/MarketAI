<script setup lang="ts">
import { ref, watch } from 'vue'
import {
  Dialog,
  DialogPanel,
  DialogTitle,
  TransitionChild,
  TransitionRoot,
} from '@headlessui/vue'
import { XMarkIcon } from '@heroicons/vue/24/outline'
import { templateApi } from '@/api/report'
import type { ReportTemplate } from '@/types/report'

const props = defineProps<{
  open: boolean
}>()

const emit = defineEmits<{
  close: []
  select: [template: ReportTemplate]
}>()

const templates = ref<ReportTemplate[]>([])
const loading = ref(false)
const error = ref('')

/** 每次打开/关闭递增，丢弃关闭前发出、重新打开后才返回的旧结果 */
let runId = 0

function getErrorMessage(e: unknown): string {
  return e instanceof Error && e.message ? e.message : '模板加载失败，请稍后重试'
}

async function loadTemplates(): Promise<void> {
  const current = ++runId
  loading.value = true
  error.value = ''
  try {
    const list = await templateApi.list()
    if (current !== runId) return
    templates.value = list ?? []
  } catch (e: unknown) {
    if (current !== runId) return
    error.value = getErrorMessage(e)
  } finally {
    if (current === runId) loading.value = false
  }
}

watch(
  () => props.open,
  (open) => {
    if (open) {
      void loadTemplates()
      return
    }
    // 关闭时作废在途请求并复位加载态
    runId++
    loading.value = false
  },
  { immediate: true },
)

function handleClose(): void {
  emit('close')
}

/** 只负责选中，confirm 与套用由页面处理 */
function handleSelect(template: ReportTemplate): void {
  emit('select', template)
}
</script>

<template>
  <Teleport to="body">
    <TransitionRoot
      as="template"
      :show="open"
    >
      <Dialog
        as="div"
        class="relative z-[1000]"
        @close="handleClose"
      >
        <TransitionChild
          as="template"
          enter="duration-200 ease-out"
          enter-from="opacity-0"
          enter-to="opacity-100"
          leave="duration-150 ease-in"
          leave-from="opacity-100"
          leave-to="opacity-0"
        >
          <div class="fixed inset-0 bg-neutral-900/60 backdrop-blur-sm" />
        </TransitionChild>

        <div class="fixed inset-0 overflow-y-auto">
          <div class="flex min-h-full items-center justify-center p-4">
            <TransitionChild
              as="template"
              enter="duration-200 ease-out"
              enter-from="opacity-0 scale-95 translate-y-2"
              enter-to="opacity-100 scale-100 translate-y-0"
              leave="duration-150 ease-in"
              leave-from="opacity-100 scale-100 translate-y-0"
              leave-to="opacity-0 scale-95 translate-y-2"
            >
              <DialogPanel
                class="relative flex max-h-[92vh] w-full max-w-4xl flex-col overflow-hidden rounded-2xl border border-[color:var(--color-border)] bg-[color:var(--color-surface-elevated)] shadow-overlay"
              >
                <div
                  class="flex items-start justify-between border-b border-[color:var(--color-border)] px-6 py-5"
                >
                  <div>
                    <DialogTitle
                      as="h3"
                      class="text-base font-semibold text-neutral-900 dark:text-neutral-100"
                    >
                      选择模板
                    </DialogTitle>
                    <p class="mt-0.5 text-xs text-neutral-500">
                      套用模板会替换当前报告的全部内容块
                    </p>
                  </div>
                  <button
                    type="button"
                    class="rounded p-1 text-neutral-400 hover:bg-neutral-100 hover:text-neutral-700 dark:hover:bg-neutral-800 dark:hover:text-neutral-200"
                    aria-label="关闭"
                    @click="handleClose"
                  >
                    <XMarkIcon class="h-5 w-5" />
                  </button>
                </div>

                <div class="min-h-0 flex-1 overflow-y-auto px-6 py-5">
                  <!-- 加载中 -->
                  <div
                    v-if="loading"
                    class="flex items-center justify-center gap-2 py-16 text-sm text-neutral-400"
                  >
                    <svg
                      class="h-5 w-5 animate-spin text-brand-500"
                      viewBox="0 0 24 24"
                      fill="none"
                    >
                      <circle
                        cx="12"
                        cy="12"
                        r="10"
                        stroke="currentColor"
                        stroke-width="3"
                        class="opacity-25"
                      />
                      <path
                        d="M4 12a8 8 0 018-8"
                        stroke="currentColor"
                        stroke-width="3"
                        stroke-linecap="round"
                      />
                    </svg>
                    正在加载模板…
                  </div>

                  <!-- 加载失败 -->
                  <div
                    v-else-if="error"
                    class="flex flex-col items-center gap-3 py-16"
                  >
                    <p class="text-sm text-red-500 dark:text-red-400">
                      {{ error }}
                    </p>
                    <button
                      type="button"
                      class="rounded-md border border-neutral-200 px-3 py-1.5 text-xs text-neutral-600 hover:bg-neutral-100 dark:border-neutral-700 dark:text-neutral-300 dark:hover:bg-neutral-800"
                      @click="loadTemplates"
                    >
                      重试
                    </button>
                  </div>

                  <!-- 空列表 -->
                  <p
                    v-else-if="templates.length === 0"
                    class="py-16 text-center text-sm text-neutral-400"
                  >
                    暂无模板
                  </p>

                  <!-- 模板网格 -->
                  <div
                    v-else
                    class="grid grid-cols-1 gap-4 sm:grid-cols-2 lg:grid-cols-3"
                  >
                    <button
                      v-for="template in templates"
                      :key="template.id"
                      type="button"
                      class="group rounded-xl border border-neutral-200 bg-white p-3 text-left transition-all hover:-translate-y-0.5 hover:border-brand-400 hover:shadow-card-hover dark:border-neutral-700 dark:bg-neutral-800 dark:hover:border-brand-500"
                      @click="handleSelect(template)"
                    >
                      <div
                        class="relative aspect-[4/3] overflow-hidden rounded-lg border border-neutral-200 dark:border-neutral-700"
                      >
                        <img
                          v-if="template.thumbnailUrl"
                          :src="template.thumbnailUrl"
                          :alt="template.name"
                          class="h-full w-full object-cover"
                        >
                        <div
                          v-else
                          class="flex h-full w-full items-center justify-center bg-gradient-to-br from-brand-500 via-violet-500 to-accent-500"
                        >
                          <span class="text-2xl font-semibold text-white/90">
                            {{ template.name.slice(0, 2) }}
                          </span>
                        </div>
                        <span
                          v-if="template.isPremium"
                          class="absolute right-2 top-2 rounded-full bg-amber-400 px-2 py-0.5 text-[10px] font-semibold text-amber-950 shadow-sm"
                        >
                          付费
                        </span>
                      </div>

                      <div class="mt-3">
                        <div class="flex items-center justify-between gap-2">
                          <p class="truncate text-sm font-semibold text-neutral-900 dark:text-neutral-100">
                            {{ template.name }}
                          </p>
                          <span class="flex-shrink-0 text-[11px] text-neutral-400">
                            {{ template.pageCount }} 页
                          </span>
                        </div>
                        <p class="mt-1 line-clamp-2 text-xs leading-relaxed text-neutral-500">
                          {{ template.description || '暂无描述' }}
                        </p>
                      </div>
                    </button>
                  </div>
                </div>
              </DialogPanel>
            </TransitionChild>
          </div>
        </div>
      </Dialog>
    </TransitionRoot>
  </Teleport>
</template>
