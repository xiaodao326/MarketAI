<script setup lang="ts">
import { computed, ref } from 'vue'
import { CheckCircleIcon, ClipboardDocumentIcon, ExclamationCircleIcon, XMarkIcon } from '@heroicons/vue/24/outline'
import AppButton from '@/components/ui/AppButton.vue'
import { teamApi } from '@/api/team'
import { toast } from '@/utils/feedback'
import type { InviteResult, TeamRole } from '@/types/team'

const props = defineProps<{ teamId: number }>()

const emit = defineEmits<{ close: []; sent: [] }>()

const EMAIL_PATTERN = /^[^\s@]+@[^\s@]+\.[^\s@]+$/
const MAX_EMAILS = 20

const visible = ref(true)
const submitting = ref(false)
const emailsText = ref('')
const role = ref<TeamRole>('editor')
const results = ref<InviteResult[]>([])
const errorMessage = ref('')

const roleOptions: Array<{ value: TeamRole; label: string }> = [
  { value: 'admin', label: '管理员' },
  { value: 'editor', label: '编辑者' },
  { value: 'viewer', label: '查看者' },
]

/** 逗号（中英文）、换行、分号、空白均可分隔，重复邮箱按小写去重 */
const parsedEmails = computed<string[]>(() => {
  const seen = new Set<string>()
  const emails: string[] = []
  for (const raw of emailsText.value.split(/[\s,，;；]+/)) {
    const email = raw.trim().toLowerCase()
    if (!email || seen.has(email)) continue
    seen.add(email)
    emails.push(email)
  }
  return emails
})

const emailCount = computed(() => parsedEmails.value.length)

const successCount = computed(() => results.value.filter((item) => item.success).length)
const failureCount = computed(() => results.value.length - successCount.value)

function close(): void {
  if (submitting.value) return
  visible.value = false
  setTimeout(() => emit('close'), 180)
}

async function submit(): Promise<void> {
  if (submitting.value) return
  errorMessage.value = ''
  const emails = parsedEmails.value
  if (emails.length === 0) {
    errorMessage.value = '请至少输入一个邮箱'
    return
  }
  if (emails.length > MAX_EMAILS) {
    errorMessage.value = `每次最多邀请 ${MAX_EMAILS} 个邮箱`
    return
  }
  const invalid = emails.filter((email) => !EMAIL_PATTERN.test(email))
  if (invalid.length > 0) {
    errorMessage.value = `邮箱格式不正确：${invalid.join('、')}`
    return
  }

  submitting.value = true
  try {
    results.value = await teamApi.invite(props.teamId, { emails, role: role.value })
    if (successCount.value > 0) {
      emit('sent')
    }
    if (failureCount.value === 0) {
      toast.success(`已发送 ${successCount.value} 个邀请`)
    } else if (successCount.value > 0) {
      toast.warning(`成功 ${successCount.value} 个，失败 ${failureCount.value} 个`)
    } else {
      toast.error('邀请发送失败，请查看失败原因')
    }
  } catch (e: unknown) {
    errorMessage.value = e instanceof Error && e.message ? e.message : '邀请发送失败'
    toast.error(errorMessage.value)
  } finally {
    submitting.value = false
  }
}

async function copyLink(url: string): Promise<void> {
  try {
    await navigator.clipboard.writeText(url)
    toast.success('邀请链接已复制')
  } catch {
    toast.error('复制失败，请手动复制链接')
  }
}
</script>

<template>
  <Teleport to="body">
    <transition name="fade">
      <div
        v-if="visible"
        class="fixed inset-0 z-[1000] flex items-center justify-center bg-neutral-900/60 p-4 backdrop-blur-sm"
        @click.self="close"
      >
        <div
          class="flex max-h-[90vh] w-full max-w-2xl flex-col overflow-hidden rounded-2xl border border-[color:var(--color-border)] bg-[color:var(--color-surface-elevated)] shadow-overlay"
          role="dialog"
          aria-modal="true"
          aria-label="邀请成员"
        >
          <div class="flex items-start justify-between border-b border-[color:var(--color-border)] px-6 py-5">
            <div>
              <h3 class="text-base font-semibold text-neutral-900 dark:text-neutral-100">邀请成员</h3>
              <p class="mt-0.5 text-xs text-neutral-500">
                支持逗号、换行分隔，一次最多 {{ MAX_EMAILS }} 个邮箱
              </p>
            </div>
            <button
              type="button"
              class="rounded p-1 text-neutral-400 transition-colors hover:bg-neutral-100 hover:text-neutral-700 dark:hover:bg-neutral-800 dark:hover:text-neutral-200"
              aria-label="关闭"
              @click="close"
            >
              <XMarkIcon class="h-5 w-5" />
            </button>
          </div>

          <div class="flex-1 space-y-4 overflow-y-auto px-6 py-5">
            <div>
              <label class="mb-1.5 block text-[13px] font-medium text-neutral-700 dark:text-neutral-300">
                邮箱地址 <span class="text-red-500">*</span>
              </label>
              <textarea
                v-model="emailsText"
                rows="5"
                placeholder="多个邮箱用逗号或换行分隔，例如：&#10;alice@example.com, bob@example.com"
                class="w-full rounded-md border border-[color:var(--color-border)] bg-[color:var(--color-surface)] px-3.5 py-2.5 text-sm focus:border-brand-500 focus:outline-none focus:ring-2 focus:ring-brand-500/15"
              ></textarea>
              <p class="mt-1.5 text-xs" :class="emailCount > MAX_EMAILS ? 'text-red-500' : 'text-neutral-400'">
                已识别 {{ emailCount }} / {{ MAX_EMAILS }} 个邮箱
              </p>
            </div>

            <div>
              <label class="mb-1.5 block text-[13px] font-medium text-neutral-700 dark:text-neutral-300">
                成员角色
              </label>
              <select
                v-model="role"
                class="w-full rounded-md border border-[color:var(--color-border)] bg-[color:var(--color-surface)] px-3.5 py-2.5 text-sm focus:border-brand-500 focus:outline-none focus:ring-2 focus:ring-brand-500/15"
              >
                <option v-for="option in roleOptions" :key="option.value" :value="option.value">
                  {{ option.label }}
                </option>
              </select>
              <p class="mt-1.5 text-xs text-neutral-400">
                管理员可管理成员与设置，编辑者可创建和编辑内容，查看者只读。
              </p>
            </div>

            <p v-if="errorMessage" class="text-sm text-red-500">{{ errorMessage }}</p>

            <!-- 逐条邀请结果 -->
            <div v-if="results.length" class="space-y-2">
              <div class="flex items-center justify-between">
                <h4 class="text-sm font-semibold text-neutral-900 dark:text-neutral-100">发送结果</h4>
                <span class="text-xs text-neutral-500">
                  成功 {{ successCount }} 条<span v-if="failureCount"> · 失败 {{ failureCount }} 条</span>
                </span>
              </div>
              <div
                v-for="result in results"
                :key="result.email"
                class="rounded-lg border p-3"
                :class="result.success
                  ? 'border-emerald-200 bg-emerald-50/60 dark:border-emerald-500/30 dark:bg-emerald-500/10'
                  : 'border-red-200 bg-red-50/60 dark:border-red-500/30 dark:bg-red-500/10'"
              >
                <div class="flex items-center gap-2">
                  <CheckCircleIcon v-if="result.success" class="h-4 w-4 flex-shrink-0 text-emerald-500" />
                  <ExclamationCircleIcon v-else class="h-4 w-4 flex-shrink-0 text-red-500" />
                  <span class="min-w-0 flex-1 truncate text-sm text-neutral-800 dark:text-neutral-100">
                    {{ result.email }}
                  </span>
                  <span class="text-xs" :class="result.success ? 'text-emerald-600 dark:text-emerald-400' : 'text-red-500'">
                    {{ result.success ? '已创建邀请' : '失败' }}
                  </span>
                </div>
                <p v-if="!result.success" class="mt-1.5 text-xs text-red-600 dark:text-red-400">
                  {{ result.errorMessage || '邀请失败' }}
                  <span v-if="result.errorCode" class="text-red-400">（错误码 {{ result.errorCode }}）</span>
                </p>
                <div v-else-if="result.inviteUrl" class="mt-2 flex items-center gap-2">
                  <input
                    :value="result.inviteUrl"
                    readonly
                    class="min-w-0 flex-1 rounded border border-[color:var(--color-border)] bg-white px-2 py-1.5 text-xs text-neutral-600 dark:bg-neutral-900 dark:text-neutral-300"
                  />
                  <button
                    type="button"
                    class="inline-flex flex-shrink-0 items-center gap-1 rounded px-2 py-1 text-xs text-brand-600 transition-colors hover:bg-brand-50 dark:text-brand-400 dark:hover:bg-brand-500/10"
                    @click="copyLink(result.inviteUrl)"
                  >
                    <ClipboardDocumentIcon class="h-3.5 w-3.5" />复制
                  </button>
                </div>
              </div>
              <p class="text-xs text-neutral-400">
                复制邀请链接发送给成员；若团队已配置邮件服务，系统也会尝试发送邀请邮件。
              </p>
            </div>
          </div>

          <div class="flex items-center justify-end gap-2 border-t border-[color:var(--color-border)] bg-[color:var(--color-surface-muted)]/40 px-6 py-4">
            <AppButton variant="ghost" :disabled="submitting" @click="close">关闭</AppButton>
            <AppButton
              variant="gradient"
              :loading="submitting"
              :disabled="submitting"
              @click="submit"
            >
              {{ submitting ? '发送中…' : '发送邀请' }}
            </AppButton>
          </div>
        </div>
      </div>
    </transition>
  </Teleport>
</template>

<style scoped>
.fade-enter-active,
.fade-leave-active {
  transition: opacity 0.18s ease;
}
.fade-enter-from,
.fade-leave-to {
  opacity: 0;
}
</style>
