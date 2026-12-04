import { defineStore } from 'pinia'
import { ref } from 'vue'
import { teamApi } from '@/api/team'
import { confirm } from '@/utils/feedback'
import type { Team, TeamMember, CreateTeamRequest } from '@/types/team'

/** 当前团队对象与 ID 的 localStorage 键，登录切换账号时必须清空 */
export const TEAM_STORAGE_KEY = 'marketai_team'
export const TEAM_ID_STORAGE_KEY = 'marketai_team_id'

export function clearStoredTeam(): void {
  localStorage.removeItem(TEAM_STORAGE_KEY)
  localStorage.removeItem(TEAM_ID_STORAGE_KEY)
}

function readStoredTeam(): Team | null {
  try {
    const raw = localStorage.getItem(TEAM_STORAGE_KEY)
    return raw ? (JSON.parse(raw) as Team) : null
  } catch {
    return null
  }
}

export const useTeamStore = defineStore('team', () => {
  const teams = ref<Team[]>([])
  const currentTeam = ref<Team | null>(readStoredTeam())
  const members = ref<TeamMember[]>([])
  const loading = ref(false)

  // request.ts 无法直接依赖 store（会形成循环导入），通过 DOM 事件通知重置内存状态
  window.addEventListener('team-context-invalid', () => {
    teams.value = []
    currentTeam.value = null
    members.value = []
  })

  // 内存状态与 localStorage 保持同步，请求拦截器统一从 localStorage 读取 X-Team-Id
  function applyCurrentTeam(team: Team | null): void {
    currentTeam.value = team
    if (team) {
      localStorage.setItem(TEAM_STORAGE_KEY, JSON.stringify(team))
      localStorage.setItem(TEAM_ID_STORAGE_KEY, String(team.id))
    } else {
      clearStoredTeam()
    }
  }

  /**
   * 拉取我的团队列表并确定当前团队。
   * 优先级：localStorage 中仍有效的团队 > 后端激活团队 > 列表第一个。
   */
  async function fetchTeams(): Promise<void> {
    loading.value = true
    try {
      const list = await teamApi.list()
      teams.value = list
      const storedId = Number(localStorage.getItem(TEAM_ID_STORAGE_KEY))
      const preferred =
        list.find((team) => team.id === storedId) ||
        list.find((team) => team.id === currentTeam.value?.id) ||
        list.find((team) => team.active) ||
        list[0] ||
        null
      applyCurrentTeam(preferred)
    } finally {
      loading.value = false
    }
  }

  let readyPromise: Promise<void> | null = null

  /**
   * 进入受保护页面前确保团队状态可用，避免子组件先发资源请求拿到 8010。
   * 并发调用共享同一个请求。
   */
  async function ensureReady(): Promise<void> {
    if (teams.value.length > 0 && currentTeam.value) return
    if (!readyPromise) {
      readyPromise = (async () => {
        if (teams.value.length === 0) {
          await fetchTeams()
        }
        if (!currentTeam.value && teams.value.length > 0) {
          applyCurrentTeam(teams.value.find((team) => team.active) || teams.value[0] || null)
        }
      })().finally(() => {
        readyPromise = null
      })
    }
    return readyPromise
  }

  /** 切换团队：确认后调用后端，成功即离开当前页（资源路由回工作台，其他页面刷新） */
  async function switchTeam(id: number): Promise<void> {
    if (currentTeam.value?.id === id) return
    const ok = await confirm('切换团队会离开当前页面，未保存修改将丢失', '切换团队', {
      confirmText: '切换',
      type: 'warning',
    })
    if (!ok) return

    loading.value = true
    try {
      const team = await teamApi.switch(id)
      applyCurrentTeam(team)
      // /projects/:id 或 /reports/:id 下的资源属于旧团队，必须回工作台
      if (/^\/(projects|reports)\/[^/]+/.test(window.location.pathname)) {
        window.location.href = '/dashboard'
      } else {
        window.location.reload()
      }
    } finally {
      loading.value = false
    }
  }

  async function fetchMembers(id: number): Promise<TeamMember[]> {
    const detail = await teamApi.detail(id)
    members.value = detail.members ?? []
    return members.value
  }

  /** 创建团队；后端会把新团队设为激活团队，前端同步本地状态 */
  async function createTeam(payload: CreateTeamRequest): Promise<Team> {
    const team = await teamApi.create(payload)
    teams.value = [...teams.value, team]
    applyCurrentTeam(team)
    return team
  }

  return {
    teams,
    currentTeam,
    members,
    loading,
    fetchTeams,
    ensureReady,
    switchTeam,
    fetchMembers,
    createTeam,
  }
})
