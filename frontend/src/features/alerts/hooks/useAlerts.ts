import { useQuery } from '@tanstack/react-query'
import {
  fetchAlertDetail,
  fetchAlertStats,
  listAlerts,
  type AlertFilterParams,
  type AlertStatsParams,
} from '@/features/alerts/api/alertsApi'

export function useAlertsPage(params: AlertFilterParams) {
  return useQuery({
    queryKey: [
      'alerts',
      params.areaId,
      params.runId ?? '',
      params.status ?? '',
      params.from ?? '',
      params.to ?? '',
      params.cursor ?? '',
      params.limit ?? 50,
    ],
    queryFn: () => listAlerts(params),
    enabled: Boolean(params.areaId),
    staleTime: 15_000,
  })
}

export function useAlertStats(params: AlertStatsParams, enabled = true) {
  return useQuery({
    queryKey: [
      'alert-stats',
      params.areaId,
      params.runId ?? '',
      params.from ?? '',
      params.to ?? '',
    ],
    queryFn: () => fetchAlertStats(params),
    enabled: Boolean(params.areaId) && enabled,
    staleTime: 15_000,
  })
}

export function useAlertDetail(alertId: string | null) {
  return useQuery({
    queryKey: ['alert-detail', alertId],
    queryFn: () => fetchAlertDetail(alertId as string),
    enabled: Boolean(alertId),
  })
}
