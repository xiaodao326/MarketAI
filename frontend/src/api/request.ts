import axios from 'axios'
import type { AxiosInstance, AxiosRequestConfig, AxiosResponse } from 'axios'
import type { ApiResponse } from '@/types'
import { toast } from '@/utils/feedback'

let sessionExpiredNotified = false
let teamErrorNotified = false

/** 团队上下文失效: 无权访问当前团队 / 尚未选择团队 */
const TEAM_ERROR_CODES = new Set([8002, 8010])

/**
 * 团队请求失败时清空本地团队状态并回到工作台重新选择团队。
 * 通过 DOM 事件通知 Pinia store 重置内存状态, 避免 request ↔ store 循环依赖。
 * 3 秒内只提示一次, 工作台自身请求失败时也不会反复弹 toast。
 */
function handleTeamError(code: number, message: string): void {
  if (!TEAM_ERROR_CODES.has(code)) return
  localStorage.removeItem('marketai_team')
  localStorage.removeItem('marketai_team_id')
  window.dispatchEvent(new CustomEvent('team-context-invalid'))
  if (!teamErrorNotified) {
    teamErrorNotified = true
    toast.warning(message || '团队状态已失效，请重新选择团队')
    setTimeout(() => { teamErrorNotified = false }, 3000)
  }
  // 已经在工作台时不跳转, 避免页面自身请求反复失败造成刷新循环
  if (window.location.pathname !== '/dashboard') {
    window.location.href = '/dashboard'
  }
}

// 创建指定 baseURL 的 axios 实例,并安装统一的请求/响应拦截器
function createClient(baseURL: string): AxiosInstance {
  const client: AxiosInstance = axios.create({
    baseURL,
    timeout: 15000,
    headers: { 'Content-Type': 'application/json' },
  })

  // 请求拦截器 — 自动附加 token
  client.interceptors.request.use((config) => {
    const token = localStorage.getItem('marketai_token')
    if (token && config.headers) {
      config.headers.Authorization = `Bearer ${token}`
    }
    // 当前团队 ID: 后端据此解析团队上下文, 未选择团队时由后端回退
    const teamId = localStorage.getItem('marketai_team_id')
    if (teamId && config.headers) {
      config.headers['X-Team-Id'] = teamId
    }
    return config
  })

  // 响应拦截器 — 统一处理业务错误和 401/403
  client.interceptors.response.use(
    (response: AxiosResponse<ApiResponse>) => {
      const { code, message } = response.data
      if (code !== 0) {
        // 团队上下文失效时统一清理并引导用户重新选择团队
        handleTeamError(code, message)
        // 保留业务错误码，调用方可据此区分任务不存在(7011)/下载过期(7012)等状态
        return Promise.reject(Object.assign(new Error(message || '请求失败'), { code }))
      }
      return response
    },
    (error) => {
      const status = error.response?.status

      if (status === 401 || status === 403) {
        localStorage.removeItem('marketai_token')
        localStorage.removeItem('marketai_user')
        // 防止登录页内的接口请求触发重定向循环;同时避免连续刷新出现多条 toast
        if (window.location.pathname !== '/login') {
          if (!sessionExpiredNotified) {
            sessionExpiredNotified = true
            toast.warning('登录状态已失效,请重新登录')
            setTimeout(() => { sessionExpiredNotified = false }, 3000)
          }
          window.location.href = '/login'
        }
      } else if (!error.response) {
        // 网络层错误(超时、断网)主动提示;业务错误留给调用方 catch
        toast.error(error.message || '网络异常,请检查连接')
      }

      return Promise.reject(error)
    },
  )

  return client
}

const instance = createClient(import.meta.env.VITE_API_BASE_URL || '/api/v1')

// v2 客户端 — 与 v1 共用同一套拦截器
const v2Instance = createClient('/api/v2')

// 公开接口客户端 — 不带 JWT，也不做 401 跳转（分享页等无需登录的场景）
const publicInstance: AxiosInstance = axios.create({
  baseURL: '/api/v2',
  timeout: 15000,
  headers: { 'Content-Type': 'application/json' },
})

publicInstance.interceptors.response.use((response: AxiosResponse<ApiResponse>) => {
  const { code, message } = response.data
  if (code !== 0) {
    // 保留业务错误码，调用方可据此区分「需要密码」(7009) 与「密码错误」(7010)
    return Promise.reject(Object.assign(new Error(message || '请求失败'), { code }))
  }
  return response
})

export async function get<T>(url: string, params?: Record<string, unknown>): Promise<T> {
  const res = await instance.get<ApiResponse<T>>(url, { params })
  return res.data.data
}

export async function post<T>(url: string, data?: unknown, config?: AxiosRequestConfig): Promise<T> {
  const res = await instance.post<ApiResponse<T>>(url, data, config)
  return res.data.data
}

export async function put<T>(url: string, data?: unknown): Promise<T> {
  const res = await instance.put<ApiResponse<T>>(url, data)
  return res.data.data
}

export async function del<T>(url: string): Promise<T> {
  const res = await instance.delete<ApiResponse<T>>(url)
  return res.data.data
}

export async function v2get<T>(url: string, params?: Record<string, unknown>): Promise<T> {
  const res = await v2Instance.get<ApiResponse<T>>(url, { params })
  return res.data.data
}

export async function v2post<T>(url: string, data?: unknown, config?: AxiosRequestConfig): Promise<T> {
  const res = await v2Instance.post<ApiResponse<T>>(url, data, config)
  return res.data.data
}

export async function v2put<T>(url: string, data?: unknown): Promise<T> {
  const res = await v2Instance.put<ApiResponse<T>>(url, data)
  return res.data.data
}

export async function v2del<T>(url: string): Promise<T> {
  const res = await v2Instance.delete<ApiResponse<T>>(url)
  return res.data.data
}

/**
 * 公开 GET 请求：不带 JWT，也不触发 401 跳转。
 * 业务错误（code !== 0）以带 code 属性的 Error 抛出，便于分享页区分密码状态。
 */
export async function publicGet<T>(
  url: string,
  params?: Record<string, unknown>,
  headers?: Record<string, string>,
): Promise<T> {
  const res = await publicInstance.get<ApiResponse<T>>(url, { params, headers })
  return res.data.data
}

/**
 * 上传文件,通过 onUploadProgress 回报百分比进度。
 * 不手动设置 Content-Type:显式置空以清掉实例默认的 application/json,
 * 让浏览器自动生成带 boundary 的 multipart/form-data。
 */
export async function v2upload<T>(
  url: string,
  formData: FormData,
  onProgress?: (percent: number) => void,
): Promise<T> {
  const res = await v2Instance.post<ApiResponse<T>>(url, formData, {
    // 上传与后端解析可能较慢,v2 上传单独放宽超时,不影响 v1 的 15s 默认
    timeout: 120_000,
    headers: { 'Content-Type': null },
    onUploadProgress: (event) => {
      if (onProgress && event.total) {
        onProgress(Math.round((event.loaded / event.total) * 100))
      }
    },
  })
  return res.data.data
}

export default instance
