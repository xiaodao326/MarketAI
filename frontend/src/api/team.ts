import { v2get, v2post, v2put, v2del, publicGet } from './request'
import type {
  Team,
  TeamDetail,
  Invitation,
  InviteResult,
  InvitationPreview,
  CreateTeamRequest,
  UpdateTeamRequest,
  TeamRole,
} from '@/types/team'

const BASE = '/teams'

export const teamApi = {
  list() {
    return v2get<Team[]>(BASE)
  },

  create(data: CreateTeamRequest) {
    return v2post<Team>(BASE, data)
  },

  detail(id: number) {
    return v2get<TeamDetail>(`${BASE}/${id}`)
  },

  update(id: number, data: UpdateTeamRequest) {
    return v2put<Team>(`${BASE}/${id}`, data)
  },

  switch(id: number) {
    return v2post<Team>(`${BASE}/${id}/switch`)
  },

  invite(id: number, data: { emails: string[]; role: TeamRole }) {
    return v2post<InviteResult[]>(`${BASE}/${id}/invitations`, data)
  },

  listInvitations(id: number) {
    return v2get<Invitation[]>(`${BASE}/${id}/invitations`)
  },

  revoke(id: number, invitationId: number) {
    return v2del<void>(`${BASE}/${id}/invitations/${invitationId}`)
  },

  accept(token: string) {
    return v2post<Team>('/invitations/accept', { token })
  },

  preview(token: string) {
    return publicGet<InvitationPreview>(`/invitations/${encodeURIComponent(token)}`)
  },

  updateRole(id: number, userId: number, role: TeamRole) {
    return v2put<void>(`${BASE}/${id}/members/${userId}/role`, { role })
  },

  removeMember(id: number, userId: number) {
    return v2del<void>(`${BASE}/${id}/members/${userId}`)
  },

  leave(id: number) {
    return v2post<void>(`${BASE}/${id}/leave`)
  },
}
