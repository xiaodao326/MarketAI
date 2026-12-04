// 团队模块类型：与后端 TeamVO / TeamMemberVO / InvitationVO 对齐
export type TeamRole = 'admin' | 'editor' | 'viewer'

export interface TeamBrandConfig {
  logo?: string | null
  primaryColor?: string | null
  watermark?: string | null
}

export interface Team {
  id: number
  name: string
  description: string | null
  ownerUserId: number
  plan: string
  brandConfig: TeamBrandConfig | null
  /** 当前用户在该团队中的角色 */
  role: TeamRole
  memberCount: number
  /** 是否为后端记录的激活团队 */
  active: boolean
  createdAt: string
  updatedAt: string
}

export interface TeamDetail extends Team {
  members: TeamMember[]
}

export interface TeamMember {
  userId: number
  nickname: string | null
  email: string | null
  avatarUrl: string | null
  role: TeamRole
  status: 'active' | 'invited' | 'removed'
  joinedAt: string | null
  invitedAt: string | null
}

export interface Invitation {
  id: number
  email: string
  role: TeamRole
  status: string
  expiresAt: string
  /** 邀请链接，由后端 inviteBaseUrl + token 拼装 */
  inviteUrl: string
  createdAt: string
}

export interface InviteResult {
  email: string
  success: boolean
  invitationId?: number
  inviteUrl?: string
  errorCode?: number
  errorMessage?: string
}

export interface InvitationPreview {
  teamName: string
  role: TeamRole
  emailMasked: string
  status: string
  expiresAt: string
}

export interface CreateTeamRequest {
  name: string
  description?: string
  brandConfig?: TeamBrandConfig
}

export interface UpdateTeamRequest {
  name?: string
  description?: string
  plan?: 'free' | 'growth' | 'enterprise'
  brandConfig?: TeamBrandConfig
}
