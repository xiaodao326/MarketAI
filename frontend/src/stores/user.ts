import { defineStore } from 'pinia'
import { ref, computed, watch } from 'vue'
import { authApi } from '@/api/auth'
import { clearStoredTeam } from '@/stores/team'
import type { UserInfo, LoginRequest, RegisterRequest } from '@/types/auth'

export const useUserStore = defineStore('user', () => {
  const token = ref(localStorage.getItem('marketai_token') || '')
  const userInfo = ref<UserInfo | null>(
    JSON.parse(localStorage.getItem('marketai_user') || 'null'),
  )

  const isLoggedIn = computed(() => !!token.value)

  // 管理员标识由后端下发（marketai.admin.emails），用于控制管理页面与侧边栏入口
  const isAdmin = computed(() => !!userInfo.value?.isAdmin)

  // 持久化到 localStorage
  watch(token, (val) => {
    if (val) {
      localStorage.setItem('marketai_token', val)
    } else {
      localStorage.removeItem('marketai_token')
    }
  })

  watch(userInfo, (val) => {
    if (val) {
      localStorage.setItem('marketai_user', JSON.stringify(val))
    } else {
      localStorage.removeItem('marketai_user')
    }
  }, { deep: true })

  async function login(data: LoginRequest) {
    const res = await authApi.login(data)
    // 清空上一个账号残留的团队状态，避免把旧团队 Header 带给新账号
    clearStoredTeam()
    token.value = res.token
    userInfo.value = {
      userId: res.userId,
      email: res.email,
      nickname: res.nickname,
      avatarUrl: res.avatarUrl,
      isAdmin: res.isAdmin,
      createdAt: '',
    }
  }

  async function register(data: RegisterRequest) {
    const res = await authApi.register(data)
    clearStoredTeam()
    token.value = res.token
    await fetchUserInfo()
  }

  async function fetchUserInfo() {
    const info = await authApi.getMe()
    userInfo.value = info
  }

  /**
   * 确保 userInfo 已加载且带有 isAdmin 字段。
   * 旧版本缓存的 userInfo 没有 isAdmin，刷新页面后需要重新拉取，
   * 否则管理员会被误判为非管理员。
   */
  async function ensureUserInfo(): Promise<UserInfo | null> {
    if (!token.value) return userInfo.value
    if (!userInfo.value || typeof userInfo.value.isAdmin !== 'boolean') {
      await fetchUserInfo()
    }
    return userInfo.value
  }

  async function logout() {
    try {
      await authApi.logout()
    } catch {
      // token 可能已失效，响应拦截器会处理清理
    }
    clearStoredTeam()
    token.value = ''
    userInfo.value = null
  }

  return {
    token,
    userInfo,
    isLoggedIn,
    isAdmin,
    login,
    register,
    fetchUserInfo,
    ensureUserInfo,
    logout,
  }
})
