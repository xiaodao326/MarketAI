<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import {
  Dialog,
  DialogPanel,
  DialogTitle,
  TransitionChild,
  TransitionRoot,
} from '@headlessui/vue'
import {
  CheckCircleIcon,
  CircleStackIcon,
  ExclamationCircleIcon,
  EyeIcon,
  EyeSlashIcon,
  XMarkIcon,
} from '@heroicons/vue/24/outline'
import AppButton from '@/components/ui/AppButton.vue'
import AppBadge from '@/components/ui/AppBadge.vue'
import { useDataSources } from '@/composables/useDataSources'
import { SOURCE_META } from '@/utils/datasourceMeta'
import { toast } from '@/utils/feedback'
import type { DataSource, TestResult } from '@/types/datasource'

const props = defineProps<{
  source: DataSource | null
  open: boolean
}>()

const emit = defineEmits<{
  close: []
  saved: []
}>()

const { updateConfig, testConnection, toggleSource } = useDataSources()

/** 同步频率选项；0 表示仅手动触发，不参与定时调度 */
const INTERVAL_OPTIONS: Array<{ value: number; label: string }> = [
  { value: 1, label: '每 1 小时' },
  { value: 4, label: '每 4 小时' },
  { value: 6, label: '每 6 小时' },
  { value: 12, label: '每 12 小时' },
  { value: 24, label: '每 24 小时' },
  { value: 0, label: '手动' },
]

/** text/password 存字符串，number 存数字（空串表示未填写）；switch 单独存放 */
const formValues = ref<Record<string, string | number>>({})
const switchValues = ref<Record<string, boolean>>({})
const passwordVisible = ref<Record<string, boolean>>({})
const syncIntervalHours = ref(24)

const testing = ref(false)
const saving = ref(false)
/** 每次打开/切换数据源或发起新测试都递增，用于丢弃陈旧响应 */
let testRunId = 0
const enabling = ref(false)
const testResult = ref<TestResult | null>(null)
const errorMessage = ref('')

const schema = computed(() => props.source?.configSchema ?? [])

const sourceName = computed(() => props.source?.name ?? '数据源')

const connectorAvailable = computed(() => props.source?.connectorAvailable ?? false)

const sourceIcon = computed(() => {
  const code = props.source?.code
  return (code ? SOURCE_META[code]?.icon : undefined) ?? CircleStackIcon
})

/** 保存/启用期间锁定弹窗与表单，避免重复提交 */
const busy = computed(() => saving.value || enabling.value)

/** 当前频率不在标准选项中时补充展示，避免保存时被静默改值 */
const intervalOptions = computed(() => {
  const current = syncIntervalHours.value
  if (INTERVAL_OPTIONS.some((option) => option.value === current)) {
    return INTERVAL_OPTIONS
  }
  return [
    ...INTERVAL_OPTIONS,
    { value: current, label: current > 0 ? `每 ${current} 小时` : '手动' },
  ]
})

function toBoolean(value: unknown): boolean {
  if (typeof value === 'boolean') return value
  if (typeof value === 'string') return value.trim().toLowerCase() === 'true'
  return Boolean(value)
}

function toNumberInput(value: unknown): number | '' {
  if (value === '' || value == null) return ''
  const num = typeof value === 'number' ? value : Number(value)
  return Number.isFinite(num) ? num : ''
}

function normalizeInterval(value: number | null | undefined): number {
  if (value == null || !Number.isFinite(value)) return 24
  return value <= 0 ? 0 : value
}

/** 打开弹窗或切换数据源时，从 source.config 初始化表单 */
function initForm(): void {
  // 使进行中的测试请求失效，并复位测试状态
  testRunId++
  testing.value = false
  const source = props.source
  if (!source) {
    formValues.value = {}
    switchValues.value = {}
    passwordVisible.value = {}
    testResult.value = null
    errorMessage.value = ''
    return
  }

  const values: Record<string, string | number> = {}
  const switches: Record<string, boolean> = {}
  for (const field of source.configSchema) {
    const raw = source.config?.[field.key]
    if (field.type === 'switch') {
      switches[field.key] = toBoolean(raw)
    } else if (field.type === 'number') {
      values[field.key] = toNumberInput(raw)
    } else {
      values[field.key] = raw == null ? '' : String(raw)
    }
  }

  formValues.value = values
  switchValues.value = switches
  passwordVisible.value = {}
  syncIntervalHours.value = normalizeInterval(source.syncIntervalHours)
  testResult.value = null
  errorMessage.value = ''
}

// 只在打开或切换到另一个数据源时重置，保存过程中 source 对象被替换不会清空表单
watch(
  () => (props.open ? props.source?.code ?? null : null),
  () => {
    if (props.open) initForm()
  },
  { immediate: true },
)

// 表单改动后，之前的测试结果不再对应当前配置，清除以免误导
watch(
  [formValues, switchValues],
  () => {
    testResult.value = null
  },
  { deep: true },
)

function isSwitchOn(key: string): boolean {
  return switchValues.value[key] ?? false
}

function toggleSwitch(key: string): void {
  if (busy.value) return
  switchValues.value[key] = !isSwitchOn(key)
}

function togglePassword(key: string): void {
  passwordVisible.value[key] = !passwordVisible.value[key]
}

function isMaskedValue(key: string): boolean {
  const value = formValues.value[key]
  return typeof value === 'string' && value.endsWith('****')
}

function getErrorMessage(error: unknown): string {
  return error instanceof Error && error.message ? error.message : '操作失败，请稍后重试'
}

/** 只写回 schema 字段；未知键保留 source.config 中的原值（含掩码密钥） */
function buildConfig(): Record<string, unknown> {
  const config: Record<string, unknown> = { ...(props.source?.config ?? {}) }
  for (const field of schema.value) {
    if (field.type === 'switch') {
      config[field.key] = isSwitchOn(field.key)
    } else if (field.type === 'number') {
      const value = formValues.value[field.key]
      const num = typeof value === 'number' ? value : Number(value)
      config[field.key] = value === '' || !Number.isFinite(num) ? null : num
    } else {
      config[field.key] = formValues.value[field.key] ?? ''
    }
  }
  return config
}

function handleClose(): void {
  if (busy.value) return
  emit('close')
}

async function handleTest(): Promise<void> {
  const source = props.source
  if (!source || !source.connectorAvailable || testing.value || busy.value) return
  const runId = ++testRunId
  const code = source.code
  testing.value = true
  testResult.value = null
  /** 请求返回时弹窗已关闭、切换了数据源或又发起了新测试，则不写入结果 */
  const isCurrent = () => runId === testRunId && props.open && props.source?.code === code
  try {
    const result = await testConnection(code)
    if (isCurrent()) testResult.value = result
  } catch (error) {
    if (isCurrent()) {
      testResult.value = { healthy: false, latencyMs: 0, message: getErrorMessage(error) }
    }
  } finally {
    if (runId === testRunId) testing.value = false
  }
}

async function handleSave(): Promise<void> {
  const source = props.source
  if (!source || busy.value) return
  saving.value = true
  errorMessage.value = ''
  try {
    await updateConfig(source.code, buildConfig(), syncIntervalHours.value)
    toast.success('数据源配置已保存')
    emit('saved')
    emit('close')
  } catch (error) {
    errorMessage.value = getErrorMessage(error)
    toast.error(errorMessage.value)
  } finally {
    saving.value = false
  }
}

async function handleSaveAndEnable(): Promise<void> {
  const source = props.source
  if (!source || !source.connectorAvailable || busy.value) return
  enabling.value = true
  errorMessage.value = ''

  // 先保存配置；保存失败直接保留弹窗，不尝试启用
  try {
    await updateConfig(source.code, buildConfig(), syncIntervalHours.value)
  } catch (error) {
    errorMessage.value = getErrorMessage(error)
    toast.error(errorMessage.value)
    enabling.value = false
    return
  }

  // 配置已落库，启用失败时保留弹窗并提示，便于用户重试
  try {
    await toggleSource(source.code, true)
    toast.success('数据源已保存并启用')
    emit('saved')
    emit('close')
  } catch (error) {
    errorMessage.value = `配置已保存，但启用失败：${getErrorMessage(error)}`
    toast.error(errorMessage.value)
  } finally {
    enabling.value = false
  }
}
</script>

<template>
  <Teleport to="body">
    <TransitionRoot as="template" :show="open && !!source">
      <Dialog as="div" class="relative z-[1000]" @close="handleClose">
        <!-- 遮罩 -->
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
                class="relative w-full max-w-lg rounded-2xl bg-[color:var(--color-surface-elevated)] shadow-overlay border border-[color:var(--color-border)] overflow-hidden max-h-[92vh] flex flex-col"
              >
                <!-- Header -->
                <div
                  class="flex items-start justify-between px-6 py-5 border-b border-[color:var(--color-border)]"
                >
                  <div class="flex items-start gap-3">
                    <div
                      class="w-10 h-10 rounded-lg bg-brand-gradient flex items-center justify-center flex-shrink-0"
                    >
                      <component :is="sourceIcon" class="w-5 h-5 text-white" />
                    </div>
                    <div>
                      <DialogTitle
                        as="h3"
                        class="text-base font-semibold text-neutral-900 dark:text-neutral-100"
                      >
                        {{ sourceName }} · 配置
                      </DialogTitle>
                      <p class="text-xs text-neutral-500 mt-0.5">
                        敏感信息以掩码展示，保持原值不会修改已保存的密钥
                      </p>
                    </div>
                  </div>
                  <button
                    :disabled="busy"
                    class="p-1 rounded text-neutral-400 hover:text-neutral-700 dark:hover:text-neutral-200 hover:bg-neutral-100 dark:hover:bg-neutral-800 disabled:opacity-40"
                    aria-label="关闭"
                    @click="handleClose"
                  >
                    <XMarkIcon class="w-5 h-5" />
                  </button>
                </div>

                <!-- 表单 -->
                <div class="flex-1 overflow-y-auto px-6 py-5 space-y-5">
                  <div v-if="schema.length" class="space-y-4">
                    <div v-for="field in schema" :key="field.key">
                      <!-- 开关 -->
                      <div
                        v-if="field.type === 'switch'"
                        class="flex items-start justify-between gap-4"
                      >
                        <div class="min-w-0">
                          <p class="text-[13px] font-medium text-neutral-700 dark:text-neutral-300">
                            {{ field.label }}
                          </p>
                          <p
                            v-if="field.description"
                            class="text-xs text-neutral-400 mt-0.5 leading-relaxed"
                          >
                            {{ field.description }}
                          </p>
                        </div>
                        <button
                          type="button"
                          role="switch"
                          :aria-checked="isSwitchOn(field.key)"
                          :disabled="busy"
                          :class="[
                            'relative inline-flex h-6 w-11 flex-shrink-0 items-center rounded-full transition-colors',
                            'disabled:opacity-50 disabled:cursor-not-allowed',
                            isSwitchOn(field.key) ? 'bg-brand-500' : 'bg-neutral-300 dark:bg-neutral-600',
                          ]"
                          @click="toggleSwitch(field.key)"
                        >
                          <span class="sr-only">{{ field.label }}</span>
                          <span
                            :class="[
                              'inline-block h-4 w-4 rounded-full bg-white shadow transition-transform',
                              isSwitchOn(field.key) ? 'translate-x-6' : 'translate-x-1',
                            ]"
                            aria-hidden="true"
                          />
                        </button>
                      </div>

                      <!-- 文本 / 密码 / 数字 -->
                      <div v-else>
                        <div class="flex items-center gap-2 mb-1.5">
                          <label
                            :for="`ds-config-${field.key}`"
                            class="block text-[13px] font-medium text-neutral-700 dark:text-neutral-300"
                          >
                            {{ field.label }}
                          </label>
                          <AppBadge
                            v-if="field.type === 'password' && isMaskedValue(field.key)"
                            tone="success"
                          >
                            已保存
                          </AppBadge>
                        </div>

                        <!-- 密码：显示/隐藏切换，掩码值原样提交由后端保留真实密钥 -->
                        <div v-if="field.type === 'password'" class="relative">
                          <input
                            :id="`ds-config-${field.key}`"
                            v-model="formValues[field.key]"
                            :type="passwordVisible[field.key] ? 'text' : 'password'"
                            :placeholder="field.placeholder"
                            :disabled="busy"
                            autocomplete="off"
                            class="w-full px-3.5 py-2.5 pr-10 rounded-md border border-[color:var(--color-border)] bg-[color:var(--color-surface)] text-sm focus:outline-none focus:border-brand-500 focus:ring-2 focus:ring-brand-500/15 disabled:opacity-60"
                          />
                          <button
                            type="button"
                            class="absolute right-2 top-1/2 -translate-y-1/2 p-1 rounded text-neutral-400 hover:text-neutral-700 dark:hover:text-neutral-200"
                            :aria-label="passwordVisible[field.key] ? '隐藏内容' : '显示内容'"
                            @click="togglePassword(field.key)"
                          >
                            <EyeSlashIcon v-if="passwordVisible[field.key]" class="w-4 h-4" />
                            <EyeIcon v-else class="w-4 h-4" />
                          </button>
                        </div>

                        <!-- 数字：带 min/max 约束 -->
                        <input
                          v-else-if="field.type === 'number'"
                          :id="`ds-config-${field.key}`"
                          v-model.number="formValues[field.key]"
                          type="number"
                          step="1"
                          :min="field.min"
                          :max="field.max"
                          :placeholder="field.placeholder"
                          :disabled="busy"
                          class="w-full px-3.5 py-2.5 rounded-md border border-[color:var(--color-border)] bg-[color:var(--color-surface)] text-sm tabular-nums focus:outline-none focus:border-brand-500 focus:ring-2 focus:ring-brand-500/15 disabled:opacity-60"
                        />

                        <!-- 普通文本 -->
                        <input
                          v-else
                          :id="`ds-config-${field.key}`"
                          v-model="formValues[field.key]"
                          type="text"
                          :placeholder="field.placeholder"
                          :disabled="busy"
                          class="w-full px-3.5 py-2.5 rounded-md border border-[color:var(--color-border)] bg-[color:var(--color-surface)] text-sm focus:outline-none focus:border-brand-500 focus:ring-2 focus:ring-brand-500/15 disabled:opacity-60"
                        />

                        <p
                          v-if="field.description"
                          class="text-xs text-neutral-400 mt-1.5 leading-relaxed"
                        >
                          {{ field.description }}
                        </p>
                      </div>
                    </div>
                  </div>

                  <p v-else class="text-sm text-neutral-500 dark:text-neutral-400">
                    该数据源暂无可配置项
                  </p>

                  <!-- 同步频率 -->
                  <div>
                    <label
                      for="ds-config-interval"
                      class="block text-[13px] font-medium text-neutral-700 dark:text-neutral-300 mb-1.5"
                    >
                      同步频率
                    </label>
                    <select
                      id="ds-config-interval"
                      v-model.number="syncIntervalHours"
                      :disabled="busy"
                      class="w-full px-3.5 py-2.5 rounded-md border border-[color:var(--color-border)] bg-[color:var(--color-surface)] text-sm focus:outline-none focus:border-brand-500 focus:ring-2 focus:ring-brand-500/15 disabled:opacity-60"
                    >
                      <option v-for="option in intervalOptions" :key="option.value" :value="option.value">
                        {{ option.label }}
                      </option>
                    </select>
                    <p class="text-xs text-neutral-400 mt-1.5">
                      「手动」表示不参与定时调度，仅可通过「立即同步」触发。
                    </p>
                  </div>

                  <!-- 测试连接结果 -->
                  <div
                    v-if="testResult"
                    class="flex items-start gap-2.5 rounded-lg border border-[color:var(--color-border)] bg-[color:var(--color-surface-muted)]/50 px-3.5 py-3"
                  >
                    <CheckCircleIcon
                      v-if="testResult.healthy"
                      class="w-4 h-4 text-emerald-500 flex-shrink-0 mt-0.5"
                    />
                    <ExclamationCircleIcon
                      v-else
                      class="w-4 h-4 text-red-500 flex-shrink-0 mt-0.5"
                    />
                    <div class="min-w-0">
                      <div class="flex items-center gap-2 flex-wrap">
                        <AppBadge :tone="testResult.healthy ? 'success' : 'danger'">
                          {{ testResult.healthy ? '连接成功' : '连接失败' }}
                        </AppBadge>
                        <span
                          v-if="testResult.latencyMs > 0"
                          class="text-xs text-neutral-500 tabular-nums"
                        >
                          耗时 {{ testResult.latencyMs }} ms
                        </span>
                      </div>
                      <p class="text-xs text-neutral-500 dark:text-neutral-400 mt-1 break-all">
                        {{ testResult.message || '—' }}
                      </p>
                    </div>
                  </div>

                  <!-- 未接入连接器提示 -->
                  <p
                    v-if="!connectorAvailable"
                    class="text-xs text-amber-600 dark:text-amber-400 leading-relaxed"
                  >
                    该数据源连接器尚未接入，暂不支持测试连接与启用，仅可保存配置。
                  </p>

                  <!-- 操作错误 -->
                  <p v-if="errorMessage" class="text-sm text-red-500 dark:text-red-400">
                    {{ errorMessage }}
                  </p>
                </div>

                <!-- Footer -->
                <div
                  class="flex flex-col-reverse sm:flex-row sm:items-center sm:justify-between gap-2 px-6 py-4 border-t border-[color:var(--color-border)] bg-[color:var(--color-surface-muted)]/40"
                >
                  <AppButton
                    variant="secondary"
                    :loading="testing"
                    :disabled="!connectorAvailable || busy"
                    :title="connectorAvailable ? '使用已保存的配置测试连通性' : '连接器尚未接入'"
                    @click="handleTest"
                  >
                    {{ testing ? '测试中…' : '测试连接' }}
                  </AppButton>

                  <div class="flex flex-wrap justify-end gap-2">
                    <AppButton variant="ghost" :disabled="busy" @click="handleClose">
                      取消
                    </AppButton>
                    <AppButton
                      variant="secondary"
                      :loading="saving"
                      :disabled="enabling"
                      @click="handleSave"
                    >
                      {{ saving ? '保存中…' : '保存' }}
                    </AppButton>
                    <AppButton
                      v-if="connectorAvailable"
                      variant="primary"
                      :loading="enabling"
                      :disabled="saving"
                      @click="handleSaveAndEnable"
                    >
                      {{ enabling ? '启用中…' : '保存并启用' }}
                    </AppButton>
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
