import { computed } from 'vue'
import { useTeamStore } from '@/stores/team'
import type { TeamRole } from '@/types/team'

/** 角色层级：admin > editor > viewer */
const ROLE_RANK: Record<TeamRole, number> = {
  viewer: 1,
  editor: 2,
  admin: 3,
}

function rank(role: TeamRole | null): number {
  return role ? ROLE_RANK[role] : 0
}

/**
 * 基于当前团队角色的权限判断。
 * hasRole/hasAnyRole 读取 computed，模板中调用会随 currentTeam 变化重新计算。
 */
export function usePermission() {
  const teamStore = useTeamStore()

  const currentRole = computed<TeamRole | null>(() => teamStore.currentTeam?.role ?? null)

  function hasRole(role: TeamRole): boolean {
    return rank(currentRole.value) >= rank(role)
  }

  function hasAnyRole(roles: TeamRole[]): boolean {
    return roles.some((role) => hasRole(role))
  }

  /** editor 及以上可以创建/编辑项目、报告与 AI 任务 */
  const canEditContent = computed(() => hasRole('editor'))

  /** 仅 admin 可以管理团队、成员与邀请 */
  const canManageTeam = computed(() => hasRole('admin'))

  return {
    currentRole,
    hasRole,
    hasAnyRole,
    canEditContent,
    canManageTeam,
  }
}
