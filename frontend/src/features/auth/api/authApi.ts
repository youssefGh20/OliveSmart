import { httpClient } from '@/shared/api/httpClient'
import type { UserProfile } from '@/shared/types/domain'

export async function fetchCurrentUser(): Promise<UserProfile> {
  const { data } = await httpClient.get<UserProfile>('/api/v1/me')
  return data
}
