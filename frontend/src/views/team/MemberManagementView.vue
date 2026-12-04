<script setup lang="ts">
import { computed, ref } from 'vue'
import { TrashIcon, UserPlusIcon } from '@heroicons/vue/24/outline'
import AppBadge from '@/components/ui/AppBadge.vue'
import AppButton from '@/components/ui/AppButton.vue'
import { teamApi } from '@/api/team'
import { useUserStore } from '@/stores/user'
import { confirm, toast } from '@/utils/feedback'
import type { Team, TeamMember, TeamRole } from '@/types/team'

const props = defineProps<{
  team: Team
  members: TeamMember[]
  loading?: boolean
  /** 仅管理员可修改角色或移除成员 */
  canManage: boolean
}>()

const emit = defineEmits<{ refresh: []; invite: [] }>()

const userStore = useUserStore()

const roleOptions: Array<{ value: TeamRole; label: string }> = [
  { value: 'admin', label: '管理员' },
  { value: 'editor', label: '编辑者' },
  { value: 'viewer', label: '查看者' },
]

const ROLE_LABELS: Record<TeamRole, string> = {
  admin: '管理员',
  editor: '编辑者',
  viewer: '查看者',
}

/** 正在修改角色/移除的成员 ID，避免重复操作 */
const updatingId = ref<number | null>(null)

const selfId = computed(() => userStore.userInfo?.userId ?? null)

function isOwner(member: TeamMember): boolean {
  return member.userId === props.team.ownerUserId
}

/** 当前登录用户是否为团队所有者 */
const isCurrentUserOwner = computed(
  () => selfId.value !== null && selfId.value === props.team.ownerUserId,
)

function canModify(member: TeamMember): boolean {
  if (!props.canManage || isOwner(member) || member.userId === selfId.value) return false
  // 非 owner 的 admin 不能管理其他 admin，与后端 8004 规则保持一致
  if (member.role === 'admin' && !isCurrentUserOwner.value) return false
  return true
}

function memberInitial(member: TeamMember): string {
  const name = member.nickname || member.email || 'U'
  return name.charAt(0).toUpperCase()
}

function statusMeta(status: TeamMember['status']): {
  label: string
  tone: 'success' | 'warning' | 'neutral'
} {
  switch (status) {
    case 'active':
      return { label: '已加入', tone: 'success' }
    case 'invited':
      return { label: '已邀请', tone: 'warning' }
    default:
      return { label: '已移除', tone: 'neutral' }
  }
}

async function onRoleChange(member: TeamMember, event: Event): Promise<void> {
  const nextRole = (event.target as HTMLSelectElement).value as TeamRole
  if (nextRole === member.role || updatingId.value !== null) return
  updatingId.value = member.userId
  try {
    await teamApi.updateRole(props.team.id, member.userId, nextRole)
    toast.success(`已将 ${member.nickname || member.email || '成员'} 设为${ROLE_LABELS[nextRole]}`)
  } catch (e: unknown) {
    toast.error(e instanceof Error && e.message ? e.message : '修改角色失败')
  } finally {
    updatingId.value = null
    emit('refresh')
  }
}

async function handleRemove(member: TeamMember): Promise<void> {
  if (updatingId.value !== null) return
  const name = member.nickname || member.email || '该成员'
  const ok = await confirm(`将 ${name} 移出团队后，其将无法继续访问团队资源。`, '移除成员', {
    confirmText: '移除',
    danger: true,
  })
  if (!ok) return
  updatingId.value = member.userId
  try {
    await teamApi.removeMember(props.team.id, member.userId)
    toast.success('成员已移除')
  } catch (e: unknown) {
    toast.error(e instanceof Error && e.message ? e.message : '移除成员失败')
  } finally {
    updatingId.value = null
    emit('refresh')
  }
}
</script>

<template>
  <div class="rounded-xl border border-[color:var(--color-border)] bg-[color:var(--color-surface)] shadow-card">
    <div class="flex flex-wrap items-center justify-between gap-3 border-b border-[color:var(--color-border)] px-5 py-4">
      <div>
        <h3 class="text-sm font-semibold text-neutral-900 dark:text-neutral-100">成员管理</h3>
        <p class="mt-0.5 text-xs text-neutral-500">
          共 {{ members.length }} 名成员<span v-if="!canManage"> · 仅管理员可修改</span>
        </p>
      </div>
      <AppButton v-if="canManage" variant="gradient" size="sm" @click="emit('invite')">
        <UserPlusIcon class="h-4 w-4" />邀请成员
      </AppButton>
    </div>

    <div class="overflow-x-auto">
      <table class="w-full min-w-[640px] text-sm">
        <thead>
          <tr class="border-b border-[color:var(--color-border)] text-left text-xs text-neutral-500 dark:text-neutral-400">
            <th class="px-5 py-3 font-medium">成员</th>
            <th class="px-4 py-3 font-medium">邮箱</th>
            <th class="px-4 py-3 font-medium">角色</th>
            <th class="px-4 py-3 font-medium">状态</th>
            <th class="px-5 py-3 text-right font-medium">操作</th>
          </tr>
        </thead>
        <tbody>
          <tr
            v-for="member in members"
            :key="member.userId"
            class="border-b border-[color:var(--color-border)]/60 last:border-0"
          >
            <td class="px-5 py-3">
              <div class="flex items-center gap-2.5">
                <img
                  v-if="member.avatarUrl"
                  :src="member.avatarUrl"
                  :alt="member.nickname || member.email || '成员头像'"
                  class="h-8 w-8 flex-shrink-0 rounded-full object-cover"
                />
                <div
                  v-else
                  class="flex h-8 w-8 flex-shrink-0 items-center justify-center rounded-full bg-brand-50 text-xs font-semibold text-brand-600 dark:bg-brand-500/15 dark:text-brand-300"
                >
                  {{ memberInitial(member) }}
                </div>
                <div class="min-w-0">
                  <p class="truncate font-medium text-neutral-900 dark:text-neutral-100">
                    {{ member.nickname || '未命名成员' }}
                  </p>
                  <p v-if="isOwner(member)" class="text-[11px] text-neutral-400">团队所有者</p>
                </div>
              </div>
            </td>
            <td class="px-4 py-3 text-neutral-600 dark:text-neutral-300">
              <span class="block max-w-[220px] truncate" :title="member.email || ''">
                {{ member.email || '—' }}
              </span>
            </td>
            <td class="px-4 py-3">
              <select
                v-if="canModify(member)"
                :value="member.role"
                :disabled="updatingId === member.userId"
                class="rounded-md border border-[color:var(--color-border)] bg-[color:var(--color-surface)] px-2 py-1.5 text-xs focus:border-brand-500 focus:outline-none focus:ring-2 focus:ring-brand-500/15 disabled:opacity-60"
                @change="onRoleChange(member, $event)"
              >
                <option v-for="option in roleOptions" :key="option.value" :value="option.value">
                  {{ option.label }}
                </option>
              </select>
              <AppBadge
                v-else
                :tone="member.role === 'admin' ? 'brand' : member.role === 'editor' ? 'success' : 'neutral'"
              >
                {{ ROLE_LABELS[member.role] }}
              </AppBadge>
            </td>
            <td class="px-4 py-3">
              <AppBadge :tone="statusMeta(member.status).tone" dot>
                {{ statusMeta(member.status).label }}
              </AppBadge>
            </td>
            <td class="px-5 py-3 text-right">
              <button
                v-if="canModify(member)"
                type="button"
                class="inline-flex items-center gap-1 rounded px-2 py-1 text-xs text-neutral-500 transition-colors hover:bg-red-50 hover:text-red-600 dark:text-neutral-400 dark:hover:bg-red-500/10 dark:hover:text-red-400 disabled:cursor-not-allowed disabled:opacity-40"
                :disabled="updatingId === member.userId"
                @click="handleRemove(member)"
              >
                <TrashIcon class="h-3.5 w-3.5" />移除
              </button>
              <span v-else class="text-xs text-neutral-300 dark:text-neutral-600">—</span>
            </td>
          </tr>
          <tr v-if="!members.length && !loading">
            <td colspan="5" class="px-5 py-10 text-center text-sm text-neutral-400">
              暂无成员
            </td>
          </tr>
          <tr v-if="loading && !members.length">
            <td colspan="5" class="px-5 py-10 text-center text-sm text-neutral-400">
              正在加载成员…
            </td>
          </tr>
        </tbody>
      </table>
    </div>
  </div>
</template>
