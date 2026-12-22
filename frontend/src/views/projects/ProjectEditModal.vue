<script setup lang="ts">
import { ref, reactive } from 'vue'
import { useProjectStore } from '@/stores/project'
import { XMarkIcon, PlusIcon, PencilSquareIcon } from '@heroicons/vue/24/outline'
import type { Project, UpdateProjectRequest } from '@/types/project'
import AppButton from '@/components/ui/AppButton.vue'
import { usePermission } from '@/composables/usePermission'
import { toast } from '@/utils/feedback'

const props = defineProps<{ project: Project }>()
const emit = defineEmits<{ close: []; updated: [project: Project] }>()
const projectStore = useProjectStore()
const { canManageTeam } = usePermission()
const submitting = ref(false)
const errorMsg = ref('')

const industries = ['企业服务', 'SaaS', '电商零售', '金融', '医疗', '教育', '制造', '其他']
const markets = ['中国', '美国', '欧洲', '东南亚', '全球']
const statusOptions = [
  { value: 1, label: '活跃', desc: '进行中' },
  { value: 0, label: '草稿', desc: '筹备中' },
  { value: 2, label: '归档', desc: '已完结' },
]

const form = reactive<UpdateProjectRequest>({
  name: props.project.name,
  description: props.project.description || '',
  industry: props.project.industry,
  targetMarket: props.project.targetMarket,
  keywords: [...props.project.keywords],
  competitors: [...props.project.competitors],
  status: props.project.status,
})

const keywordInput = ref('')
const competitorInput = ref('')

const visible = ref(true)
function close() {
  visible.value = false
  setTimeout(() => emit('close'), 180)
}

function addKeyword() {
  const val = keywordInput.value.trim()
  if (!val) return
  if (form.keywords!.length >= 20) { errorMsg.value = '关键词最多 20 个'; return }
  if (!form.keywords!.includes(val)) form.keywords!.push(val)
  keywordInput.value = ''
  errorMsg.value = ''
}

function removeKeyword(idx: number) { form.keywords!.splice(idx, 1) }

function addCompetitor() {
  const val = competitorInput.value.trim()
  if (!val) return
  if (!form.competitors!.includes(val)) form.competitors!.push(val)
  competitorInput.value = ''
}

function removeCompetitor(idx: number) { form.competitors?.splice(idx, 1) }

async function submit() {
  if (!form.name?.trim() || !form.industry || !form.targetMarket || submitting.value) return
  if (!form.keywords || form.keywords.length === 0) { errorMsg.value = '至少保留 1 个关键词'; return }
  submitting.value = true
  errorMsg.value = ''
  try {
    const updated = await projectStore.update(props.project.id, { ...form })
    toast.success('项目已更新')
    emit('updated', updated)
  } catch (e: unknown) {
    errorMsg.value = e instanceof Error ? e.message : '更新失败'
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
          <div class="relative w-full max-w-xl rounded-2xl bg-[color:var(--color-surface-elevated)] shadow-overlay border border-[color:var(--color-border)] overflow-hidden max-h-[92vh] flex flex-col">
            <!-- Header -->
            <div class="flex items-start justify-between px-6 py-5 border-b border-[color:var(--color-border)]">
              <div class="flex items-start gap-3">
                <div class="w-10 h-10 rounded-lg bg-brand-100 dark:bg-brand-500/15 flex items-center justify-center flex-shrink-0">
                  <PencilSquareIcon class="w-5 h-5 text-brand-600 dark:text-brand-400" />
                </div>
                <div>
                  <h3 class="text-base font-semibold text-neutral-900 dark:text-neutral-100">编辑项目</h3>
                  <p class="text-xs text-neutral-500 mt-0.5">修改项目基础信息与监控关键词</p>
                </div>
              </div>
              <button
                class="p-1 rounded text-neutral-400 hover:text-neutral-700 dark:hover:text-neutral-200 hover:bg-neutral-100 dark:hover:bg-neutral-800"
                @click="close"
              >
                <XMarkIcon class="w-5 h-5" />
              </button>
            </div>

            <!-- Body -->
            <div class="flex-1 overflow-y-auto px-6 py-5 space-y-4">
              <div>
                <label class="block text-[13px] font-medium text-neutral-700 dark:text-neutral-300 mb-1.5">
                  项目名称 <span class="text-red-500">*</span>
                </label>
                <input
                  v-model="form.name"
                  type="text"
                  maxlength="50"
                  class="w-full px-3.5 py-2.5 rounded-md border border-[color:var(--color-border)] bg-[color:var(--color-surface)] text-sm focus:outline-none focus:border-brand-500 focus:ring-2 focus:ring-brand-500/15"
                />
              </div>
              <div>
                <label class="block text-[13px] font-medium text-neutral-700 dark:text-neutral-300 mb-1.5">项目状态</label>
                <div class="grid grid-cols-3 gap-2">
                  <button
                    v-for="opt in statusOptions"
                    :key="opt.value"
                    type="button"
                    :disabled="opt.value === 2 && !canManageTeam"
                    :class="[
                      'px-3 py-2 rounded-lg border text-left transition-all disabled:opacity-40 disabled:cursor-not-allowed',
                      form.status === opt.value
                        ? 'border-brand-500 bg-brand-50/70 dark:bg-brand-500/15 ring-1 ring-brand-500/30'
                        : 'border-[color:var(--color-border)] bg-[color:var(--color-surface)] hover:border-[color:var(--color-border-strong)]',
                    ]"
                    @click="form.status = opt.value"
                  >
                    <div class="text-xs font-semibold text-neutral-900 dark:text-neutral-100">{{ opt.label }}</div>
                    <div class="text-[11px] text-neutral-500 dark:text-neutral-400">{{ opt.desc }}</div>
                  </button>
                </div>
              </div>
              <div>
                <label class="block text-[13px] font-medium text-neutral-700 dark:text-neutral-300 mb-1.5">项目描述</label>
                <textarea
                  v-model="form.description"
                  rows="3"
                  class="w-full px-3.5 py-2.5 rounded-md border border-[color:var(--color-border)] bg-[color:var(--color-surface)] text-sm focus:outline-none focus:border-brand-500 focus:ring-2 focus:ring-brand-500/15 resize-none"
                />
              </div>
              <div class="grid grid-cols-2 gap-3">
                <div>
                  <label class="block text-[13px] font-medium text-neutral-700 dark:text-neutral-300 mb-1.5">
                    行业 <span class="text-red-500">*</span>
                  </label>
                  <select
                    v-model="form.industry"
                    class="w-full px-3.5 py-2.5 rounded-md border border-[color:var(--color-border)] bg-[color:var(--color-surface)] text-sm focus:outline-none focus:border-brand-500 focus:ring-2 focus:ring-brand-500/15"
                  >
                    <option v-for="ind in industries" :key="ind" :value="ind">{{ ind }}</option>
                  </select>
                </div>
                <div>
                  <label class="block text-[13px] font-medium text-neutral-700 dark:text-neutral-300 mb-1.5">
                    目标市场 <span class="text-red-500">*</span>
                  </label>
                  <select
                    v-model="form.targetMarket"
                    class="w-full px-3.5 py-2.5 rounded-md border border-[color:var(--color-border)] bg-[color:var(--color-surface)] text-sm focus:outline-none focus:border-brand-500 focus:ring-2 focus:ring-brand-500/15"
                  >
                    <option v-for="m in markets" :key="m" :value="m">{{ m }}</option>
                  </select>
                </div>
              </div>
              <div>
                <div class="flex items-center justify-between mb-1.5">
                  <label class="text-[13px] font-medium text-neutral-700 dark:text-neutral-300">
                    监控关键词 <span class="text-red-500">*</span>
                  </label>
                  <span class="text-xs text-neutral-400">{{ form.keywords?.length || 0 }} / 20</span>
                </div>
                <div class="flex items-center gap-2">
                  <input
                    v-model="keywordInput"
                    type="text"
                    placeholder="输入关键词后回车添加"
                    class="flex-1 px-3.5 py-2.5 rounded-md border border-[color:var(--color-border)] bg-[color:var(--color-surface)] text-sm focus:outline-none focus:border-brand-500 focus:ring-2 focus:ring-brand-500/15"
                    @keyup.enter.prevent="addKeyword"
                  />
                  <button
                    type="button"
                    class="p-2.5 rounded-md text-brand-600 dark:text-brand-400 hover:bg-brand-50 dark:hover:bg-brand-500/10 transition-colors border border-[color:var(--color-border)]"
                    @click="addKeyword"
                  >
                    <PlusIcon class="w-4 h-4" />
                  </button>
                </div>
                <div class="flex flex-wrap gap-1.5 mt-3 min-h-[28px]">
                  <span
                    v-for="(kw, idx) in form.keywords"
                    :key="idx"
                    class="inline-flex items-center gap-1 px-2.5 py-1 bg-brand-50 dark:bg-brand-500/15 text-brand-700 dark:text-brand-300 text-xs rounded-full"
                  >
                    {{ kw }}
                    <button class="text-brand-400 hover:text-brand-700 dark:hover:text-brand-200" @click="removeKeyword(idx)">
                      <XMarkIcon class="w-3 h-3" />
                    </button>
                  </span>
                </div>
              </div>
              <div>
                <label class="text-[13px] font-medium text-neutral-700 dark:text-neutral-300 mb-1.5 block">竞品名称</label>
                <div class="flex items-center gap-2">
                  <input
                    v-model="competitorInput"
                    type="text"
                    placeholder="输入竞品名称后回车添加"
                    class="flex-1 px-3.5 py-2.5 rounded-md border border-[color:var(--color-border)] bg-[color:var(--color-surface)] text-sm focus:outline-none focus:border-brand-500 focus:ring-2 focus:ring-brand-500/15"
                    @keyup.enter.prevent="addCompetitor"
                  />
                  <button
                    type="button"
                    class="p-2.5 rounded-md text-brand-600 dark:text-brand-400 hover:bg-brand-50 dark:hover:bg-brand-500/10 transition-colors border border-[color:var(--color-border)]"
                    @click="addCompetitor"
                  >
                    <PlusIcon class="w-4 h-4" />
                  </button>
                </div>
                <div class="flex flex-wrap gap-1.5 mt-3 min-h-[28px]">
                  <span
                    v-for="(cp, idx) in form.competitors"
                    :key="idx"
                    class="inline-flex items-center gap-1 px-2.5 py-1 bg-neutral-100 dark:bg-neutral-800 text-neutral-700 dark:text-neutral-300 text-xs rounded-full"
                  >
                    {{ cp }}
                    <button class="text-neutral-400 hover:text-neutral-700 dark:hover:text-neutral-100" @click="removeCompetitor(idx)">
                      <XMarkIcon class="w-3 h-3" />
                    </button>
                  </span>
                </div>
              </div>

              <p v-if="errorMsg" class="text-sm text-red-500">{{ errorMsg }}</p>
            </div>

            <!-- Footer -->
            <div class="flex items-center justify-end gap-2 px-6 py-4 border-t border-[color:var(--color-border)] bg-[color:var(--color-surface-muted)]/40">
              <AppButton variant="ghost" @click="close">取消</AppButton>
              <AppButton variant="primary" :loading="submitting" @click="submit">
                {{ submitting ? '保存中…' : '保存修改' }}
              </AppButton>
            </div>
          </div>
        </transition>
      </div>
    </transition>
  </Teleport>
</template>
