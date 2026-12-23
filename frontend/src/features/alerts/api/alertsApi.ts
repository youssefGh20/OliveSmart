import {
  downloadAuthenticatedCsv,
  httpClient,
} from '@/shared/api/httpClient'
import type {
  AlertDetail,
  AlertPageResponse,
  AlertStats,
  AlertStatus,
  ReviewAlertPayload,
} from '@/shared/types/domain'

export interface AlertFilterParams {
  areaId: string
  runId?: string
  status?: AlertStatus | ''
  from?: string
  to?: string
  cursor?: string | null
  limit?: number
}

export interface AlertStatsParams {
  areaId: string
  runId?: string
  from?: string
  to?: string
}

export async function listAlerts(
  params: AlertFilterParams,
): Promise<AlertPageResponse> {
  const { data } = await httpClient.get<AlertPageResponse>('/api/v1/alerts', {
    params: {
      areaId: params.areaId,
      runId: params.runId || undefined,
      status: params.status || undefined,
      from: params.from || undefined,
      to: params.to || undefined,
      cursor: params.cursor || undefined,
      limit: params.limit ?? 50,
    },
  })
  return data
}

export async function fetchAlertStats(
  params: AlertStatsParams,
): Promise<AlertStats> {
  const { data } = await httpClient.get<AlertStats>('/api/v1/alerts/stats', {
    params: {
      areaId: params.areaId,
      runId: params.runId || undefined,
      from: params.from || undefined,
      to: params.to || undefined,
    },
  })
  return data
}

export async function fetchAlertDetail(alertId: string): Promise<AlertDetail> {
  const { data } = await httpClient.get<AlertDetail>(`/api/v1/alerts/${alertId}`)
  return data
}

export async function reviewAlert(
  alertId: string,
  payload: ReviewAlertPayload,
): Promise<AlertDetail> {
  const { data } = await httpClient.patch<AlertDetail>(
    `/api/v1/alerts/${alertId}/review`,
    payload,
  )
  return data
}

export async function exportAlertsCsv(
  params: Omit<AlertFilterParams, 'cursor' | 'limit'>,
): Promise<void> {
  await downloadAuthenticatedCsv(
    '/api/v1/alerts/export',
    {
      areaId: params.areaId,
      runId: params.runId || undefined,
      status: params.status || undefined,
      from: params.from || undefined,
      to: params.to || undefined,
    },
    `alerts-${params.areaId}.csv`,
  )
}
