<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import dayjs from 'dayjs'
import { CheckCircleIcon, ExclamationCircleIcon, SparklesIcon, UserGroupIcon } from '@heroicons/vue/24/outline'
import AppBadge from '@/components/ui/AppBadge.vue'
import AppButton from '@/components/ui/AppButton.vue'
import AppCard from '@/components/ui/AppCard.vue'
import { teamApi } from '@/api/team'
import { useTeamStore, TEAM_ID_STORAGE_KEY, TEAM_STORAGE_KEY } from '@/stores/team'
import { useUserStore } from '@/stores/user'
import { toast } from '@/utils/feedback'
import type { InvitationPreview, TeamRole } from '@/types/team'

type StatusTone = 'success' | 'warning' | 'danger' | 'neutral'

const route = useRoute()
const router = useRouter()
const userStore = useUserStore()
const teamStore = useTeamStore()

const ROLE_LABELS: Record<TeamRole, string> = {
  admin: '管理员',
  editor: '编辑者',
  viewer: '查看者',
}

const INVITATION_ERRORS: Record<number, string> = {
  8006: '邀请不存在，链接可能无效或已被删除',
  8007: '邀请已过期，请联系管理员重新发送',
  8008: '邀请邮箱与当前登录账号不一致，请使用被邀请的邮箱登录',
  8009: '邀请已被使用或已撤销',
}

const token = computed(() => (typeof route.query.token === 'string' ? route.query.token : ''))
const preview = ref<InvitationPreview | null>(null)
const loading = ref(true)
const loadError = ref('')
const accepting = ref(false)
const acceptError = ref('')

/** 业务错误带有 code 属性，用于区分邀请失效的具体原因 */
function readErrorCode(value: unknown): number | null {
  if (typeof value === 'object' && value !== null && 'code' in value) {
    const code = (value as { code?: unknown }).code
    return typeof code === 'number' ? code : null
  }
  return null
}

function invitationErrorMessage(error: unknown): string {
  const code = readErrorCode(error)
  if (code !== null && INVITATION_ERRORS[code]) {
    return INVITATION_ERRORS[code]
  }
  return error instanceof Error && error.message ? error.message : '操作失败，请稍后重试'
}

function roleLabel(role: TeamRole): string {
  return ROLE_LABELS[role] ?? role
}

function statusMeta(status: string): { label: string; tone: StatusTone } {
  switch (status) {
    case 'pending':
      return { label: '待接受', tone: 'warning' }
    case 'accepted':
      return { label: '已接受', tone: 'success' }
    case 'expired':
      return { label: '已过期', tone: 'neutral' }
    case 'revoked':
      return { label: '已撤销', tone: 'danger' }
    default:
      return { label: status || '未知', tone: 'neutral' }
  }
}

function formatTime(value: string | null): string {
  if (!value) return '—'
  const parsed = dayjs(value)
  return parsed.isValid() ? parsed.format('YYYY-MM-DD HH:mm') : value
}

async function loadPreview(): Promise<void> {
  if (!token.value) {
    loadError.value = '邀请链接缺少 token，请向团队管理员重新获取完整链接'
    loading.value = false
    return
  }
  loading.value = true
  loadError.value = ''
  try {
    preview.value = await teamApi.preview(token.value)
  } catch (e: unknown) {
    loadError.value = invitationErrorMessage(e)
  } finally {
    loading.value = false
  }
}

function goLogin(): void {
  void router.push({ name: 'login', query: { redirect: route.fullPath } })
}

function goRegister(): void {
  void router.push({ name: 'register', query: { redirect: route.fullPath } })
}

async function acceptInvitation(): Promise<void> {
  if (!preview.value || accepting.value) return
  accepting.value = true
  acceptError.value = ''
  try {
    const team = await teamApi.accept(token.value)
    // 接受后后端已把该团队设为激活团队；同步本地团队上下文再刷新列表
    localStorage.setItem(TEAM_STORAGE_KEY, JSON.stringify(team))
    localStorage.setItem(TEAM_ID_STORAGE_KEY, String(team.id))
    try {
      await teamStore.fetchTeams()
    } catch {
      // 列表刷新失败不阻断跳转，进入工作台后路由守卫会再次确保团队就绪
    }
    toast.success(`已加入团队「${team.name}」`)
    await router.replace('/dashboard')
  } catch (e: unknown) {
    acceptError.value = invitationErrorMessage(e)
  } finally {
    accepting.value = false
  }
}

onMounted(loadPreview)
</script>

<template>
  <div class="relative flex min-h-screen items-center justify-center overflow-hidden bg-[color:var(--color-canvas)] px-4 py-10">
    <!-- 背景装饰 -->
    <div class="pointer-events-none absolute inset-0 bg-mesh [background-size:48px_48px] opacity-40 dark:opacity-20"></div>
    <div class="pointer-events-none absolute -left-32 -top-32 h-[420px] w-[420px] rounded-full bg-brand-500/20 blur-[120px]"></div>
    <div class="pointer-events-none absolute -bottom-32 -right-32 h-[420px] w-[420px] rounded-full bg-accent-500/20 blur-[120px]"></div>

    <div class="relative z-10 w-full max-w-lg">
      <div class="mb-6 flex items-center justify-center gap-2.5">
        <div class="flex h-10 w-10 items-center justify-center rounded-xl bg-brand-gradient shadow-glow">
          <SparklesIcon class="h-5 w-5 text-white" />
        </div>
        <div>
          <p class="text-base font-bold text-neutral-900 dark:text-neutral-100">MarketAI</p>
          <p class="text-[11px] text-neutral-500">AI 市场需求分析平台</p>
        </div>
      </div>

      <AppCard padding="lg">
        <!-- 加载态 -->
        <div v-if="loading" class="py-10 text-center text-sm text-neutral-400">
          正在加载邀请信息…
        </div>

        <!-- 加载失败 -->
        <div v-else-if="loadError" class="flex flex-col items-center gap-4 py-8 text-center">
          <div class="flex h-12 w-12 items-center justify-center rounded-full bg-red-50 dark:bg-red-500/10">
            <ExclamationCircleIcon class="h-6 w-6 text-red-500" />
          </div>
          <div>
            <h2 class="text-base font-semibold text-neutral-900 dark:text-neutral-100">邀请无法打开</h2>
            <p class="mt-1.5 text-sm text-neutral-500">{{ loadError }}</p>
          </div>
          <AppButton v-if="userStore.isLoggedIn" variant="secondary" @click="router.replace('/dashboard')">
            返回工作台
          </AppButton>
          <AppButton v-else variant="secondary" @click="goLogin">去登录</AppButton>
        </div>

        <!-- 邀请预览 -->
        <div v-else-if="preview" class="text-center">
          <div class="mx-auto flex h-14 w-14 items-center justify-center rounded-2xl bg-brand-50 text-brand-600 dark:bg-brand-500/15 dark:text-brand-300">
            <UserGroupIcon class="h-7 w-7" />
          </div>
          <p class="mt-4 text-sm text-neutral-500">你被邀请加入团队</p>
          <h1 class="mt-1 font-serif text-[24px] font-semibold tracking-normal text-neutral-900 dark:text-neutral-100">
            {{ preview.teamName }}
          </h1>

          <div class="mt-3 flex items-center justify-center gap-2">
            <AppBadge tone="brand">{{ roleLabel(preview.role) }}</AppBadge>
            <AppBadge :tone="statusMeta(preview.status).tone" dot>
              {{ statusMeta(preview.status).label }}
            </AppBadge>
          </div>

          <dl class="mt-6 space-y-2 rounded-xl border border-[color:var(--color-border)] bg-[color:var(--color-surface-muted)]/40 px-4 py-3 text-left text-xs">
            <div class="flex items-center justify-between gap-3">
              <dt class="text-neutral-500">邀请邮箱</dt>
              <dd class="font-medium text-neutral-800 dark:text-neutral-200">{{ preview.emailMasked }}</dd>
            </div>
            <div class="flex items-center justify-between gap-3">
              <dt class="text-neutral-500">有效期至</dt>
              <dd class="font-medium text-neutral-800 dark:text-neutral-200">{{ formatTime(preview.expiresAt) }}</dd>
            </div>
          </dl>

          <p v-if="acceptError" class="mt-4 flex items-start justify-center gap-1.5 text-sm text-red-500">
            <ExclamationCircleIcon class="mt-0.5 h-4 w-4 flex-shrink-0" />
            <span>{{ acceptError }}</span>
          </p>

          <!-- 待接受 -->
          <template v-if="preview.status === 'pending'">
            <template v-if="userStore.isLoggedIn">
              <AppButton
                variant="gradient"
                size="lg"
                block
                class="mt-5"
                :loading="accepting"
                :disabled="accepting"
                @click="acceptInvitation"
              >
                {{ accepting ? '正在加入…' : '接受邀请' }}
              </AppButton>
              <p class="mt-3 text-xs text-neutral-400">
                当前登录账号：{{ userStore.userInfo?.email || '—' }}，请确保与被邀请邮箱一致
              </p>
            </template>
            <template v-else>
              <AppButton variant="gradient" size="lg" block class="mt-5" @click="goLogin">
                登录后接受
              </AppButton>
              <AppButton variant="secondary" size="lg" block class="mt-2.5" @click="goRegister">
                注册并接受
              </AppButton>
              <p class="mt-3 text-xs text-neutral-400">
                请使用被邀请邮箱 {{ preview.emailMasked }} 登录或注册
              </p>
            </template>
          </template>

          <!-- 已失效 -->
          <template v-else>
            <p class="mt-5 flex items-center justify-center gap-1.5 text-sm text-neutral-500">
              <CheckCircleIcon v-if="preview.status === 'accepted'" class="h-4 w-4 text-emerald-500" />
              该邀请当前状态为「{{ statusMeta(preview.status).label }}」，无法继续接受。
            </p>
            <AppButton
              v-if="userStore.isLoggedIn"
              variant="secondary"
              size="lg"
              block
              class="mt-4"
              @click="router.replace('/dashboard')"
            >
              返回工作台
            </AppButton>
            <AppButton v-else variant="secondary" size="lg" block class="mt-4" @click="goLogin">
              去登录
            </AppButton>
          </template>
        </div>
      </AppCard>

      <p class="mt-4 text-center text-xs text-neutral-400">
        由 MarketAI 团队协作发送 · 如非本人操作请忽略此链接
      </p>
    </div>
  </div>
</template>
