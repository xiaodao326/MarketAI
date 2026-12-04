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
  ClipboardDocumentIcon,
  LinkIcon,
  LockClosedIcon,
  XMarkIcon,
} from '@heroicons/vue/24/outline'
import AppButton from '@/components/ui/AppButton.vue'
import { reportApi } from '@/api/report'
import type { ShareAccessLog, ShareSettings } from '@/types/report'
import { confirm, toast } from '@/utils/feedback'

const props = withDefaults(
  defineProps<{
    open: boolean
    reportId: number
    /** 当前报告的分享 token；为空表示尚未创建分享 */
    shareToken?: string | null
    /** 当前分享是否已设置密码 */
    hasPassword?: boolean
  }>(),
  { shareToken: null, hasPassword: false },
)

const emit = defineEmits<{
  close: []
  updated: [settings: ShareSettings | null]
}>()

const token = ref<string | null>(null)
const shareUrl = ref('')
const passwordProtected = ref(false)
const passwordEnabled = ref(false)
const password = ref('')
const saving = ref(false)
const disabling = ref(false)
const errorMessage = ref('')

const logs = ref<ShareAccessLog[]>([])
const logsLoading = ref(false)
const logsError = ref('')
// 每次打开/重载递增，丢弃关闭或报告切换后才返回的旧日志
let logsRunId = 0

/** 前端本地拼出的分享地址，仅在后端未返回 shareUrl 时兜底 */
function buildLocalShareUrl(value: string): string {
  return `${window.location.origin}/share/${value}`
}

/** 打开弹窗时从报告详情同步分享状态，并清空上一次的密码输入与错误 */
function syncFromProps(): void {
  token.value = props.shareToken ?? null
  shareUrl.value = token.value ? buildLocalShareUrl(token.value) : ''
  passwordProtected.value = props.hasPassword
  passwordEnabled.value = props.hasPassword
  password.value = ''
  errorMessage.value = ''
}

watch(
  () => props.open,
  (open) => {
    if (open) {
      syncFromProps()
      void loadLogs()
      return
    }
    // 关闭时作废在途请求并复位加载态
    logsRunId += 1
    logsLoading.value = false
  },
  { immediate: true },
)

async function loadLogs(): Promise<void> {
  if (!props.reportId) return
  const current = ++logsRunId
  logsLoading.value = true
  logsError.value = ''
  try {
    const result = await reportApi.listShareLogs(props.reportId, 1, 10)
    if (current !== logsRunId) return
    logs.value = result.records ?? []
  } catch (e: unknown) {
    if (current !== logsRunId) return
    logsError.value = e instanceof Error ? e.message : '访问日志加载失败'
  } finally {
    if (current === logsRunId) logsLoading.value = false
  }
}

/** 保存成功后以后端返回值为准，并同步本地密码开关状态 */
function applySettings(settings: ShareSettings): void {
  token.value = settings.token
  shareUrl.value = settings.shareUrl || buildLocalShareUrl(settings.token)
  passwordProtected.value = settings.hasPassword
  passwordEnabled.value = settings.hasPassword
  password.value = ''
}

type PasswordPayload =
  | { ok: true; password: string | null | undefined }
  | { ok: false; message: string }

/**
 * 解析密码提交值：
 * - 未启用密码：新建时不设密码，已分享时传空串清除；
 * - 已启用且输入非空：替换密码；
 * - 已启用但输入为空：已有密码时保持，否则提示输入。
 */
function resolvePasswordPayload(): PasswordPayload {
  const trimmed = password.value.trim()
  if (!passwordEnabled.value) {
    return { ok: true, password: token.value ? '' : null }
  }
  if (trimmed.length > 0) {
    if (trimmed.length < 4 || trimmed.length > 64) {
      return { ok: false, message: '访问密码长度应为 4-64 个字符' }
    }
    return { ok: true, password: trimmed }
  }
  if (token.value && passwordProtected.value) {
    return { ok: true, password: undefined }
  }
  return { ok: false, message: '请输入 4-64 位访问密码' }
}

async function handleSave(): Promise<void> {
  if (saving.value) return
  const payload = resolvePasswordPayload()
  if (!payload.ok) {
    errorMessage.value = payload.message
    return
  }

  const creating = !token.value
  saving.value = true
  errorMessage.value = ''
  try {
    const settings = creating
      ? await reportApi.createShare(props.reportId, {
          permission: 'view',
          password: payload.password ?? null,
        })
      : await reportApi.updateShare(props.reportId, {
          permission: 'view',
          password: payload.password,
        })
    applySettings(settings)
    toast.success(creating ? '分享链接已创建' : '分享设置已保存')
    emit('updated', settings)
    void loadLogs()
  } catch (e: unknown) {
    errorMessage.value = e instanceof Error ? e.message : '分享设置保存失败'
  } finally {
    saving.value = false
  }
}

async function handleDisable(): Promise<void> {
  if (!token.value || disabling.value) return
  const ok = await confirm(
    '关闭后现有分享链接将立即失效，已打开的页面刷新后也无法访问。确定关闭分享吗？',
    '关闭分享',
    { confirmText: '关闭分享', cancelText: '取消', danger: true },
  )
  if (!ok) return

  disabling.value = true
  errorMessage.value = ''
  try {
    await reportApi.deleteShare(props.reportId)
    token.value = null
    shareUrl.value = ''
    passwordProtected.value = false
    passwordEnabled.value = false
    password.value = ''
    toast.success('已关闭分享')
    emit('updated', null)
  } catch (e: unknown) {
    errorMessage.value = e instanceof Error ? e.message : '关闭分享失败'
  } finally {
    disabling.value = false
  }
}

/** 兼容非安全上下文（clipboard API 不可用）的复制兜底 */
function fallbackCopy(text: string): void {
  const textarea = document.createElement('textarea')
  textarea.value = text
  textarea.style.position = 'fixed'
  textarea.style.opacity = '0'
  document.body.appendChild(textarea)
  textarea.select()
  const copied = document.execCommand('copy')
  document.body.removeChild(textarea)
  if (!copied) throw new Error('copy failed')
}

async function handleCopy(): Promise<void> {
  if (!shareUrl.value) return
  try {
    if (navigator.clipboard?.writeText) {
      await navigator.clipboard.writeText(shareUrl.value)
    } else {
      fallbackCopy(shareUrl.value)
    }
    toast.success('分享链接已复制')
  } catch {
    toast.error('复制失败，请手动选择链接复制')
  }
}

function formatTime(value?: string): string {
  if (!value) return '—'
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return value
  return date.toLocaleString('zh-CN', { hour12: false })
}

const LOG_STATUS: Record<string, { label: string; class: string }> = {
  success: { label: '成功', class: 'text-emerald-600 dark:text-emerald-400' },
  password_required: { label: '需要密码', class: 'text-amber-600 dark:text-amber-400' },
  password_invalid: { label: '密码错误', class: 'text-red-500 dark:text-red-400' },
}

function logStatus(status: string): { label: string; class: string } {
  return LOG_STATUS[status] ?? { label: status || '未知', class: 'text-neutral-500' }
}

const saveButtonLabel = computed(() => {
  if (saving.value) return token.value ? '保存中…' : '创建中…'
  return token.value ? '保存设置' : '创建分享链接'
})

function handleClose(): void {
  emit('close')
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
                class="relative flex max-h-[92vh] w-full max-w-2xl flex-col overflow-hidden rounded-2xl border border-[color:var(--color-border)] bg-[color:var(--color-surface-elevated)] shadow-overlay"
              >
                <!-- 标题栏 -->
                <div
                  class="flex items-start justify-between border-b border-[color:var(--color-border)] px-6 py-5"
                >
                  <div>
                    <DialogTitle
                      as="h3"
                      class="text-base font-semibold text-neutral-900 dark:text-neutral-100"
                    >
                      分享报告
                    </DialogTitle>
                    <p class="mt-0.5 text-xs text-neutral-500">
                      生成只读链接，访问者无需登录即可查看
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

                <div class="min-h-0 flex-1 space-y-6 overflow-y-auto px-6 py-5">
                  <!-- 操作错误统一提示 -->
                  <p
                    v-if="errorMessage"
                    class="rounded-lg border border-red-200 bg-red-50 px-3 py-2 text-xs text-red-600 dark:border-red-500/30 dark:bg-red-500/10 dark:text-red-300"
                  >
                    {{ errorMessage }}
                  </p>

                  <!-- 分享链接 -->
                  <section>
                    <h4 class="text-xs font-semibold text-neutral-500 dark:text-neutral-400">
                      分享链接
                    </h4>

                    <template v-if="token">
                      <div class="mt-2 flex items-center gap-2">
                        <div class="relative min-w-0 flex-1">
                          <LinkIcon
                            class="pointer-events-none absolute left-2.5 top-1/2 h-4 w-4 -translate-y-1/2 text-neutral-400"
                          />
                          <input
                            :value="shareUrl"
                            type="text"
                            readonly
                            class="w-full rounded-md border border-neutral-200 bg-neutral-50 py-1.5 pl-8 pr-2 text-xs text-neutral-700 outline-none dark:border-neutral-700 dark:bg-neutral-800 dark:text-neutral-200"
                            @focus="($event.target as HTMLInputElement).select()"
                          >
                        </div>
                        <AppButton
                          size="sm"
                          variant="secondary"
                          @click="handleCopy"
                        >
                          <ClipboardDocumentIcon class="h-4 w-4" />
                          复制
                        </AppButton>
                      </div>

                      <div
                        class="mt-3 flex flex-wrap items-center gap-2 text-xs text-neutral-500 dark:text-neutral-400"
                      >
                        <span class="inline-flex items-center gap-1">
                          <LockClosedIcon class="h-3.5 w-3.5" />
                          访问权限：只读（view）
                        </span>
                        <span
                          class="rounded-full px-2 py-0.5 text-[10px]"
                          :class="
                            passwordProtected
                              ? 'bg-amber-50 text-amber-600 dark:bg-amber-500/10 dark:text-amber-400'
                              : 'bg-neutral-100 text-neutral-500 dark:bg-neutral-800'
                          "
                        >
                          {{ passwordProtected ? '已设置访问密码' : '无需密码' }}
                        </span>
                      </div>
                    </template>

                    <p
                      v-else
                      class="mt-2 rounded-lg border border-dashed border-neutral-200 px-3 py-3 text-xs leading-relaxed text-neutral-400 dark:border-neutral-700"
                    >
                      尚未创建分享链接。设置访问密码（可选）后点击“创建分享链接”即可生成。
                    </p>
                  </section>

                  <!-- 访问密码 -->
                  <section>
                    <h4 class="text-xs font-semibold text-neutral-500 dark:text-neutral-400">
                      访问密码
                    </h4>

                    <label
                      class="mt-2 flex cursor-pointer items-center gap-2 text-sm text-neutral-600 dark:text-neutral-300"
                    >
                      <input
                        v-model="passwordEnabled"
                        type="checkbox"
                        class="h-4 w-4 accent-brand-500"
                        @change="errorMessage = ''"
                      >
                      <span>启用访问密码（4-64 位，可选）</span>
                    </label>

                    <div v-if="passwordEnabled" class="mt-2">
                      <input
                        v-model="password"
                        type="password"
                        maxlength="64"
                        autocomplete="new-password"
                        :placeholder="
                          token && passwordProtected
                            ? '留空则保留当前密码'
                            : '请输入 4-64 位访问密码'
                        "
                        class="w-full rounded-md border border-neutral-200 bg-white px-3 py-2 text-sm text-neutral-700 placeholder:text-neutral-400 focus:border-brand-400 focus:outline-none focus:ring-2 focus:ring-brand-500/15 dark:border-neutral-700 dark:bg-neutral-800 dark:text-neutral-200"
                        @keydown.enter.prevent="handleSave"
                      >
                      <p class="mt-1 text-[11px] leading-relaxed text-neutral-400">
                        密码至少 4 位、最多 64 位；设置后访问者需先输入密码才能查看。
                      </p>
                    </div>
                  </section>

                  <!-- 访问日志 -->
                  <section>
                    <div class="flex items-center justify-between gap-2">
                      <h4 class="text-xs font-semibold text-neutral-500 dark:text-neutral-400">
                        最近访问
                      </h4>
                      <span class="text-[11px] text-neutral-400">最近 10 条</span>
                    </div>

                    <div
                      v-if="logsLoading"
                      class="mt-2 py-6 text-center text-xs text-neutral-400"
                    >
                      正在加载访问日志…
                    </div>
                    <div
                      v-else-if="logsError"
                      class="mt-2 flex flex-col items-center gap-2 py-6 text-xs"
                    >
                      <p class="text-red-500 dark:text-red-400">{{ logsError }}</p>
                      <button
                        type="button"
                        class="rounded-md border border-neutral-200 px-3 py-1 text-neutral-600 hover:bg-neutral-100 dark:border-neutral-700 dark:text-neutral-300 dark:hover:bg-neutral-800"
                        @click="loadLogs"
                      >
                        重试
                      </button>
                    </div>
                    <p
                      v-else-if="logs.length === 0"
                      class="mt-2 rounded-lg border border-dashed border-neutral-200 px-3 py-6 text-center text-xs text-neutral-400 dark:border-neutral-700"
                    >
                      暂无访问记录
                    </p>
                    <div
                      v-else
                      class="mt-2 overflow-x-auto rounded-lg border border-neutral-200 dark:border-neutral-700"
                    >
                      <table class="w-full border-collapse text-left text-xs">
                        <thead class="bg-neutral-50 dark:bg-neutral-800/60">
                          <tr class="text-neutral-500 dark:text-neutral-400">
                            <th class="whitespace-nowrap px-3 py-2 font-medium">时间</th>
                            <th class="whitespace-nowrap px-3 py-2 font-medium">IP</th>
                            <th class="whitespace-nowrap px-3 py-2 font-medium">来源</th>
                            <th class="whitespace-nowrap px-3 py-2 font-medium">状态</th>
                          </tr>
                        </thead>
                        <tbody>
                          <tr
                            v-for="log in logs"
                            :key="log.id"
                            class="border-t border-neutral-100 dark:border-neutral-700/60"
                          >
                            <td class="whitespace-nowrap px-3 py-2 text-neutral-600 dark:text-neutral-300">
                              {{ formatTime(log.createdAt) }}
                            </td>
                            <td class="whitespace-nowrap px-3 py-2 font-mono text-neutral-600 dark:text-neutral-300">
                              {{ log.ip || '—' }}
                            </td>
                            <td
                              class="max-w-[180px] truncate px-3 py-2 text-neutral-500"
                              :title="log.referer || '—'"
                            >
                              {{ log.referer || '—' }}
                            </td>
                            <td class="whitespace-nowrap px-3 py-2" :class="logStatus(log.status).class">
                              {{ logStatus(log.status).label }}
                            </td>
                          </tr>
                        </tbody>
                      </table>
                    </div>
                  </section>
                </div>

                <!-- 底部操作 -->
                <div
                  class="flex items-center justify-between gap-3 border-t border-[color:var(--color-border)] px-6 py-4"
                >
                  <AppButton
                    v-if="token"
                    size="sm"
                    variant="danger"
                    :loading="disabling"
                    :disabled="disabling || saving"
                    @click="handleDisable"
                  >
                    关闭分享
                  </AppButton>
                  <span v-else />

                  <div class="flex items-center gap-2">
                    <AppButton
                      size="sm"
                      variant="secondary"
                      @click="handleClose"
                    >
                      取消
                    </AppButton>
                    <AppButton
                      size="sm"
                      variant="primary"
                      :loading="saving"
                      :disabled="saving || disabling"
                      @click="handleSave"
                    >
                      {{ saveButtonLabel }}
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
