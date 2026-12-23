import { httpClient } from '@/shared/api/httpClient'
import type {
  AuthPagedResponse,
  CreateUserPayload,
  StudyAreaGrant,
  UpdateUserRolesPayload,
  UpdateUserStatusPayload,
  UserProfile,
} from '@/shared/types/domain'

export async function listUsers(
  page = 0,
  size = 20,
): Promise<AuthPagedResponse<UserProfile>> {
  const { data } = await httpClient.get<AuthPagedResponse<UserProfile>>('/api/v1/users', {
    params: { page, size },
  })
  return data
}

export async function createUser(payload: CreateUserPayload): Promise<UserProfile> {
  const { data } = await httpClient.post<UserProfile>('/api/v1/users', payload)
  return data
}

export async function updateUserRoles(
  userId: string,
  payload: UpdateUserRolesPayload,
): Promise<UserProfile> {
  const { data } = await httpClient.put<UserProfile>(
    `/api/v1/users/${userId}/roles`,
    payload,
  )
  return data
}

export async function updateUserStatus(
  userId: string,
  payload: UpdateUserStatusPayload,
): Promise<UserProfile> {
  const { data } = await httpClient.patch<UserProfile>(
    `/api/v1/users/${userId}/status`,
    payload,
  )
  return data
}

export async function grantUserArea(
  userId: string,
  areaId: string,
): Promise<StudyAreaGrant> {
  const { data } = await httpClient.put<StudyAreaGrant>(
    `/api/v1/users/${userId}/areas/${areaId}`,
  )
  return data
}

export async function revokeUserArea(userId: string, areaId: string): Promise<void> {
  await httpClient.delete(`/api/v1/users/${userId}/areas/${areaId}`)
}
