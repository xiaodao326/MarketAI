<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import dayjs from 'dayjs'
import {
  ArrowLeftOnRectangleIcon,
  ArrowPathIcon,
  CheckBadgeIcon,
  ClipboardDocumentIcon,
  TrashIcon,
  UserPlusIcon,
} from '@heroicons/vue/24/outline'
import PageHeader from '@/components/ui/PageHeader.vue'
import AppBadge from '@/components/ui/AppBadge.vue'
import AppButton from '@/components/ui/AppButton.vue'
import AppCard from '@/components/ui/AppCard.vue'
import InviteMemberModal from '@/components/team/InviteMemberModal.vue'
import MemberManagementView from './MemberManagementView.vue'
import { teamApi } from '@/api/team'
import { clearStoredTeam, useTeamStore } from '@/stores/team'
import { useUserStore } from '@/stores/user'
import { usePermission } from '@/composables/usePermission'
import { confirm, toast } from '@/utils/feedback'
import type { Invitation, TeamBrandConfig, TeamDetail, TeamRole } from '@/types/team'

type TabKey = 'info' | 'members' | 'invitations' | 'brand' | 'billing'
type InvitationTone = 'success' | 'warning' | 'danger' | 'neutral'

const tabs: Array<{ key: TabKey; label: string }> = [
  { key: 'info', label: '团队信息' },
  { key: 'members', label: '成员管理' },
  { key: 'invitations', label: '邀请' },
  { key: 'brand', label: '品牌定制' },
  { key: 'billing', label: '计费' },
]

const ROLE_LABELS: Record<TeamRole, string> = {
  admin: '管理员',
  editor: '编辑者',
  viewer: '查看者',
}

const PLAN_LABELS: Record<string, string> = {
  free: '免费版',
  growth: '成长版',
  enterprise: '企业版',
}

const teamStore = useTeamStore()
const userStore = useUserStore()
const { canManageTeam, currentRole } = usePermission()

const activeTab = ref<TabKey>('info')
const team = ref<TeamDetail | null>(null)
const loading = ref(false)
const loadError = ref('')
const invitations = ref<Invitation[]>([])
const invitationsLoading = ref(false)
const inviteOpen = ref(false)

const savingInfo = ref(false)
const savingBrand = ref(false)
const leaving = ref(false)

/** 团队所有者不能退出团队，后端仍以 8005 为最终保护 */
const isOwner = computed(
  () => !!team.value && userStore.userInfo?.userId === team.value.ownerUserId,
)

const infoForm = reactive({ name: '', description: '' })
const brandForm = reactive({ logo: '', primaryColor: '', watermark: '' })

const teamId = computed(() => teamStore.currentTeam?.id ?? null)

const roleLabel = computed(() => (currentRole.value ? ROLE_LABELS[currentRole.value] : '—'))

/** 颜色选择器需要合法值，未配置品牌色时展示默认品牌色 */
const colorPickerValue = computed(() =>
  /^#[0-9A-Fa-f]{6}$/.test(brandForm.primaryColor) ? brandForm.primaryColor : '#315F92',
)

function syncForms(detail: TeamDetail): void {
  infoForm.name = detail.name
  infoForm.description = detail.description ?? ''
  const brand: TeamBrandConfig = detail.brandConfig ?? {}
  brandForm.logo = brand.logo ?? ''
  brandForm.primaryColor = brand.primaryColor ?? ''
  brandForm.watermark = brand.watermark ?? ''
}

async function loadInvitations(): Promise<void> {
  if (!canManageTeam.value || !teamId.value) {
    invitations.value = []
    return
  }
  invitationsLoading.value = true
  try {
    invitations.value = await teamApi.listInvitations(teamId.value)
  } catch (e: unknown) {
    toast.error(e instanceof Error && e.message ? e.message : '邀请列表加载失败')
  } finally {
    invitationsLoading.value = false
  }
}

async function loadTeam(): Promise<void> {
  if (!teamId.value) {
    loadError.value = '尚未选择团队，请先在顶部切换团队'
    return
  }
  loading.value = true
  loadError.value = ''
  try {
    const detail = await teamApi.detail(teamId.value)
    team.value = detail
    teamStore.members = detail.members ?? []
    syncForms(detail)
    if (canManageTeam.value) {
      await loadInvitations()
    }
  } catch (e: unknown) {
    loadError.value = e instanceof Error && e.message ? e.message : '团队信息加载失败'
  } finally {
    loading.value = false
  }
}

async function saveInfo(): Promise<void> {
  if (!team.value || savingInfo.value) return
  const name = infoForm.name.trim()
  if (!name) {
    toast.warning('请输入团队名称')
    return
  }
  if (name.length > 100) {
    toast.warning('团队名称不能超过 100 个字符')
    return
  }
  savingInfo.value = true
  try {
    const updated = await teamApi.update(team.value.id, {
      name,
      description: infoForm.description.trim(),
    })
    team.value = { ...team.value, ...updated }
    syncForms(team.value)
    toast.success('团队信息已更新')
    try {
      await teamStore.fetchTeams()
    } catch {
      // 列表刷新失败不影响保存结果
    }
  } catch (e: unknown) {
    toast.error(e instanceof Error && e.message ? e.message : '保存失败')
  } finally {
    savingInfo.value = false
  }
}

async function saveBrand(): Promise<void> {
  if (!team.value || savingBrand.value) return
  const logo = brandForm.logo.trim()
  const primaryColor = brandForm.primaryColor.trim()
  const watermark = brandForm.watermark.trim()
  if (logo.length > 500) {
    toast.warning('Logo URL 最长 500 个字符')
    return
  }
  if (primaryColor && !/^#[0-9A-Fa-f]{6}$/.test(primaryColor)) {
    toast.warning('品牌色必须为 #RRGGBB 格式')
    return
  }
  if (watermark.length > 200) {
    toast.warning('水印文字最长 200 个字符')
    return
  }
  const brandConfig: TeamBrandConfig = {
    logo: logo || null,
    primaryColor: primaryColor || null,
    watermark: watermark || null,
  }
  savingBrand.value = true
  try {
    const updated = await teamApi.update(team.value.id, { brandConfig })
    team.value = { ...team.value, ...updated }
    syncForms(team.value)
    toast.success('品牌配置已保存')
    try {
      await teamStore.fetchTeams()
    } catch {
      // 列表刷新失败不影响保存结果
    }
  } catch (e: unknown) {
    toast.error(e instanceof Error && e.message ? e.message : '保存失败')
  } finally {
    savingBrand.value = false
  }
}

async function handleLeave(): Promise<void> {
  if (!team.value || leaving.value || isOwner.value) return
  const ok = await confirm(
    `退出「${team.value.name}」后，你将无法继续访问该团队的项目与报告，需要重新接受邀请才能加入。`,
    '退出团队',
    { confirmText: '退出', danger: true },
  )
  if (!ok) return
  leaving.value = true
  try {
    await teamApi.leave(team.value.id)
    clearStoredTeam()
    toast.success('已退出团队')
    window.location.href = '/dashboard'
  } catch (e: unknown) {
    toast.error(e instanceof Error && e.message ? e.message : '退出团队失败')
    leaving.value = false
  }
}

function invitationStatus(status: string): { label: string; tone: InvitationTone } {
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

async function copyInviteUrl(url: string): Promise<void> {
  try {
    await navigator.clipboard.writeText(url)
    toast.success('邀请链接已复制')
  } catch {
    toast.error('复制失败，请手动复制链接')
  }
}

async function revokeInvitation(invitation: Invitation): Promise<void> {
  if (!team.value) return
  const ok = await confirm(`撤销对 ${invitation.email} 的邀请？`, '撤销邀请', {
    confirmText: '撤销',
    danger: true,
  })
  if (!ok) return
  try {
    await teamApi.revoke(team.value.id, invitation.id)
    toast.success('邀请已撤销')
    await loadInvitations()
  } catch (e: unknown) {
    toast.error(e instanceof Error && e.message ? e.message : '撤销失败')
  }
}

function handleInvited(): void {
  void loadTeam()
}

onMounted(loadTeam)
</script>

<template>
  <div class="mx-auto max-w-[1200px]">
    <PageHeader title="团队设置" subtitle="管理团队信息、成员、邀请与品牌配置">
      <template #subtitle>
        <span v-if="team">{{ team.name }} · 你的角色：{{ roleLabel }}</span>
        <span v-else>管理团队信息、成员、邀请与品牌配置</span>
      </template>
      <template #actions>
        <AppButton variant="secondary" :disabled="loading" @click="loadTeam">
          <ArrowPathIcon :class="['h-4 w-4', loading && 'animate-spin']" />刷新
        </AppButton>
      </template>
    </PageHeader>

    <!-- 加载态 -->
    <AppCard v-if="loading && !team" padding="lg">
      <p class="py-8 text-center text-sm text-neutral-400">正在加载团队信息…</p>
    </AppCard>

    <!-- 错误态 -->
    <AppCard v-else-if="loadError" padding="lg">
      <div class="flex flex-col items-center gap-3 py-8 text-center">
        <p class="text-sm text-red-500">{{ loadError }}</p>
        <AppButton variant="secondary" @click="loadTeam">重试</AppButton>
      </div>
    </AppCard>

    <template v-else-if="team">
      <!-- Tab 切换 -->
      <div class="mb-5 flex flex-wrap items-center gap-1 border-b border-[color:var(--color-border)]">
        <button
          v-for="tab in tabs"
          :key="tab.key"
          type="button"
          :class="[
            'relative -mb-px border-b-2 px-4 py-2.5 text-sm font-medium transition-colors',
            activeTab === tab.key
              ? 'border-brand-500 text-brand-600 dark:text-brand-400'
              : 'border-transparent text-neutral-500 hover:text-neutral-700 dark:text-neutral-400 dark:hover:text-neutral-200',
          ]"
          @click="activeTab = tab.key"
        >
          {{ tab.label }}
        </button>
      </div>

      <!-- 团队信息 -->
      <AppCard v-if="activeTab === 'info'" padding="lg" class="max-w-3xl">
        <div class="flex items-start justify-between gap-4">
          <div>
            <h3 class="text-sm font-semibold text-neutral-900 dark:text-neutral-100">团队信息</h3>
            <p class="mt-0.5 text-xs text-neutral-500">
              {{ canManageTeam ? '管理员可修改团队名称与描述' : '当前角色仅可查看，修改需管理员权限' }}
            </p>
          </div>
          <AppBadge tone="brand">{{ PLAN_LABELS[team.plan] || team.plan }}</AppBadge>
        </div>

        <div class="mt-5 space-y-4">
          <div>
            <label class="mb-1.5 block text-[13px] font-medium text-neutral-700 dark:text-neutral-300">
              团队名称 <span class="text-red-500">*</span>
            </label>
            <input
              v-model="infoForm.name"
              type="text"
              maxlength="100"
              :disabled="!canManageTeam"
              class="w-full rounded-md border border-[color:var(--color-border)] bg-[color:var(--color-surface)] px-3.5 py-2.5 text-sm focus:border-brand-500 focus:outline-none focus:ring-2 focus:ring-brand-500/15 disabled:cursor-not-allowed disabled:opacity-60"
            />
            <p class="mt-1.5 text-xs text-neutral-400">{{ infoForm.name.length }} / 100</p>
          </div>
          <div>
            <label class="mb-1.5 block text-[13px] font-medium text-neutral-700 dark:text-neutral-300">
              团队描述
            </label>
            <textarea
              v-model="infoForm.description"
              rows="4"
              maxlength="2000"
              :disabled="!canManageTeam"
              placeholder="介绍团队的目标或成员（可选）"
              class="w-full rounded-md border border-[color:var(--color-border)] bg-[color:var(--color-surface)] px-3.5 py-2.5 text-sm focus:border-brand-500 focus:outline-none focus:ring-2 focus:ring-brand-500/15 disabled:cursor-not-allowed disabled:opacity-60"
            ></textarea>
          </div>
          <div class="flex items-center gap-4 text-xs text-neutral-500">
            <span>创建于 {{ formatTime(team.createdAt) }}</span>
            <span>成员 {{ team.memberCount }} 人</span>
          </div>
          <div v-if="canManageTeam" class="flex justify-end">
            <AppButton variant="gradient" :loading="savingInfo" :disabled="savingInfo" @click="saveInfo">
              保存信息
            </AppButton>
          </div>

          <!-- 非 owner 成员可以主动退出团队 -->
          <div
            v-if="!isOwner"
            class="flex flex-wrap items-center justify-between gap-3 border-t border-[color:var(--color-border)] pt-5"
          >
            <div>
              <p class="text-[13px] font-medium text-neutral-700 dark:text-neutral-300">退出团队</p>
              <p class="mt-0.5 text-xs text-neutral-500">退出后需要新的邀请才能重新加入该团队。</p>
            </div>
            <AppButton
              variant="danger"
              size="sm"
              :loading="leaving"
              :disabled="leaving"
              @click="handleLeave"
            >
              <ArrowLeftOnRectangleIcon class="h-4 w-4" />退出团队
            </AppButton>
          </div>
        </div>
      </AppCard>

      <!-- 成员管理 -->
      <MemberManagementView
        v-else-if="activeTab === 'members'"
        :team="team"
        :members="team.members ?? []"
        :loading="loading"
        :can-manage="canManageTeam"
        @refresh="loadTeam"
        @invite="inviteOpen = true"
      />

      <!-- 邀请 -->
      <template v-else-if="activeTab === 'invitations'">
        <AppCard v-if="!canManageTeam" padding="lg">
          <p class="py-6 text-center text-sm text-neutral-500">仅管理员可查看和管理邀请。</p>
        </AppCard>
        <div v-else class="rounded-xl border border-[color:var(--color-border)] bg-[color:var(--color-surface)] shadow-card">
          <div class="flex flex-wrap items-center justify-between gap-3 border-b border-[color:var(--color-border)] px-5 py-4">
            <div>
              <h3 class="text-sm font-semibold text-neutral-900 dark:text-neutral-100">待处理邀请</h3>
              <p class="mt-0.5 text-xs text-neutral-500">
                邀请链接有效期 7 天，过期后需要重新发送
              </p>
            </div>
            <AppButton variant="gradient" size="sm" @click="inviteOpen = true">
              <UserPlusIcon class="h-4 w-4" />邀请成员
            </AppButton>
          </div>

          <div class="overflow-x-auto">
            <table class="w-full min-w-[720px] text-sm">
              <thead>
                <tr class="border-b border-[color:var(--color-border)] text-left text-xs text-neutral-500 dark:text-neutral-400">
                  <th class="px-5 py-3 font-medium">邮箱</th>
                  <th class="px-4 py-3 font-medium">角色</th>
                  <th class="px-4 py-3 font-medium">状态</th>
                  <th class="px-4 py-3 font-medium">过期时间</th>
                  <th class="px-5 py-3 text-right font-medium">操作</th>
                </tr>
              </thead>
              <tbody>
                <tr
                  v-for="invitation in invitations"
                  :key="invitation.id"
                  class="border-b border-[color:var(--color-border)]/60 last:border-0"
                >
                  <td class="px-5 py-3 text-neutral-700 dark:text-neutral-200">
                    <span class="block max-w-[240px] truncate" :title="invitation.email">{{ invitation.email }}</span>
                  </td>
                  <td class="px-4 py-3">
                    <AppBadge tone="brand">{{ ROLE_LABELS[invitation.role] }}</AppBadge>
                  </td>
                  <td class="px-4 py-3">
                    <AppBadge :tone="invitationStatus(invitation.status).tone" dot>
                      {{ invitationStatus(invitation.status).label }}
                    </AppBadge>
                  </td>
                  <td class="px-4 py-3 text-xs text-neutral-500">{{ formatTime(invitation.expiresAt) }}</td>
                  <td class="px-5 py-3 text-right">
                    <div class="inline-flex items-center gap-1">
                      <button
                        type="button"
                        class="inline-flex items-center gap-1 rounded px-2 py-1 text-xs text-brand-600 transition-colors hover:bg-brand-50 dark:text-brand-400 dark:hover:bg-brand-500/10"
                        @click="copyInviteUrl(invitation.inviteUrl)"
                      >
                        <ClipboardDocumentIcon class="h-3.5 w-3.5" />复制链接
                      </button>
                      <button
                        v-if="invitation.status === 'pending'"
                        type="button"
                        class="inline-flex items-center gap-1 rounded px-2 py-1 text-xs text-neutral-500 transition-colors hover:bg-red-50 hover:text-red-600 dark:text-neutral-400 dark:hover:bg-red-500/10 dark:hover:text-red-400"
                        @click="revokeInvitation(invitation)"
                      >
                        <TrashIcon class="h-3.5 w-3.5" />撤销
                      </button>
                    </div>
                  </td>
                </tr>
                <tr v-if="!invitations.length && !invitationsLoading">
                  <td colspan="5" class="px-5 py-10 text-center text-sm text-neutral-400">
                    暂无邀请记录
                  </td>
                </tr>
                <tr v-if="invitationsLoading && !invitations.length">
                  <td colspan="5" class="px-5 py-10 text-center text-sm text-neutral-400">
                    正在加载邀请…
                  </td>
                </tr>
              </tbody>
            </table>
          </div>
        </div>
      </template>

      <!-- 品牌定制 -->
      <AppCard v-else-if="activeTab === 'brand'" padding="lg" class="max-w-3xl">
        <div>
          <h3 class="text-sm font-semibold text-neutral-900 dark:text-neutral-100">品牌定制</h3>
          <p class="mt-0.5 text-xs text-neutral-500">
            {{ canManageTeam ? '配置团队 Logo、品牌色与水印文字' : '当前角色仅可查看，修改需管理员权限' }}
          </p>
        </div>

        <div class="mt-5 space-y-5">
          <div>
            <label class="mb-1.5 block text-[13px] font-medium text-neutral-700 dark:text-neutral-300">
              Logo URL
            </label>
            <div class="flex items-center gap-3">
              <img
                v-if="brandForm.logo"
                :src="brandForm.logo"
                alt="团队 Logo 预览"
                class="h-10 w-10 flex-shrink-0 rounded border border-[color:var(--color-border)] bg-white object-contain p-0.5"
              />
              <input
                v-model="brandForm.logo"
                type="text"
                maxlength="500"
                :disabled="!canManageTeam"
                placeholder="https://example.com/logo.png"
                class="min-w-0 flex-1 rounded-md border border-[color:var(--color-border)] bg-[color:var(--color-surface)] px-3.5 py-2.5 text-sm focus:border-brand-500 focus:outline-none focus:ring-2 focus:ring-brand-500/15 disabled:cursor-not-allowed disabled:opacity-60"
              />
            </div>
            <p class="mt-1.5 text-xs text-neutral-400">最长 500 个字符</p>
          </div>

          <div>
            <label class="mb-1.5 block text-[13px] font-medium text-neutral-700 dark:text-neutral-300">
              品牌色
            </label>
            <div class="flex items-center gap-3">
              <input
                type="color"
                :value="colorPickerValue"
                :disabled="!canManageTeam"
                class="h-9 w-12 cursor-pointer rounded border border-[color:var(--color-border)] bg-white p-0.5 disabled:cursor-not-allowed disabled:opacity-60"
                aria-label="品牌色"
                @input="brandForm.primaryColor = ($event.target as HTMLInputElement).value"
              />
              <input
                v-model="brandForm.primaryColor"
                type="text"
                maxlength="7"
                :disabled="!canManageTeam"
                placeholder="#315F92"
                class="w-40 rounded-md border border-[color:var(--color-border)] bg-[color:var(--color-surface)] px-3.5 py-2.5 text-sm focus:border-brand-500 focus:outline-none focus:ring-2 focus:ring-brand-500/15 disabled:cursor-not-allowed disabled:opacity-60"
              />
            </div>
            <p class="mt-1.5 text-xs text-neutral-400">使用 #RRGGBB 格式</p>
          </div>

          <div>
            <label class="mb-1.5 block text-[13px] font-medium text-neutral-700 dark:text-neutral-300">
              水印文字
            </label>
            <input
              v-model="brandForm.watermark"
              type="text"
              maxlength="200"
              :disabled="!canManageTeam"
              placeholder="例如：MarketAI 内部资料"
              class="w-full rounded-md border border-[color:var(--color-border)] bg-[color:var(--color-surface)] px-3.5 py-2.5 text-sm focus:border-brand-500 focus:outline-none focus:ring-2 focus:ring-brand-500/15 disabled:cursor-not-allowed disabled:opacity-60"
            />
            <p class="mt-1.5 text-xs text-neutral-400">{{ brandForm.watermark.length }} / 200</p>
          </div>

          <p class="rounded-lg border border-dashed border-[color:var(--color-border)] px-4 py-3 text-xs leading-relaxed text-neutral-500">
            品牌配置本期仅存储与展示，暂不覆盖报告封面、导出文件页眉或分享页水印。
          </p>

          <div v-if="canManageTeam" class="flex justify-end">
            <AppButton variant="gradient" :loading="savingBrand" :disabled="savingBrand" @click="saveBrand">
              保存品牌配置
            </AppButton>
          </div>
        </div>
      </AppCard>

      <!-- 计费 -->
      <AppCard v-else-if="activeTab === 'billing'" padding="lg" class="max-w-3xl">
        <div class="flex items-start justify-between gap-4">
          <div>
            <h3 class="text-sm font-semibold text-neutral-900 dark:text-neutral-100">计费</h3>
            <p class="mt-0.5 text-xs text-neutral-500">当前套餐与配额信息</p>
          </div>
          <AppBadge tone="warning">即将支持</AppBadge>
        </div>

        <div class="mt-5 flex items-center gap-4 rounded-xl border border-[color:var(--color-border)] bg-[color:var(--color-surface-muted)]/40 p-5">
          <div class="flex h-11 w-11 flex-shrink-0 items-center justify-center rounded-xl bg-brand-50 text-brand-600 dark:bg-brand-500/15 dark:text-brand-300">
            <CheckBadgeIcon class="h-6 w-6" />
          </div>
          <div>
            <p class="text-sm font-semibold text-neutral-900 dark:text-neutral-100">
              {{ PLAN_LABELS[team.plan] || team.plan }}
            </p>
            <p class="mt-0.5 text-xs text-neutral-500">
              当前套餐由系统默认分配，在线升级、发票与用量账单将在后续版本提供。
            </p>
          </div>
        </div>

        <p class="mt-4 rounded-lg border border-dashed border-[color:var(--color-border)] px-4 py-6 text-center text-xs text-neutral-400">
          计费与套餐管理即将支持。
        </p>
      </AppCard>
    </template>

    <InviteMemberModal
      v-if="inviteOpen && team"
      :team-id="team.id"
      @close="inviteOpen = false"
      @sent="handleInvited"
    />
  </div>
</template>
