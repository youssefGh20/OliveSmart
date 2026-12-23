import { useQuery } from '@tanstack/react-query'
import {
  fetchAnalysis,
  fetchAnalysisMetrics,
  listAnalyses,
  listModels,
} from '@/features/analyses/api/analysesApi'

export function useModels() {
  return useQuery({
    queryKey: ['models'],
    queryFn: listModels,
    staleTime: 60_000,
  })
}

export function useAnalyses(areaId: string, page = 0, size = 20) {
  return useQuery({
    queryKey: ['analyses', areaId, page, size],
    queryFn: () => listAnalyses(areaId, page, size),
    enabled: Boolean(areaId),
    refetchInterval: (query) => {
      const items = query.state.data?.content ?? []
      const hasInFlight = items.some(
        (r) => r.status === 'QUEUED' || r.status === 'RUNNING',
      )
      return hasInFlight ? 5000 : false
    },
  })
}

export function useAnalysisDetail(runId: string | null) {
  return useQuery({
    queryKey: ['analysis-detail', runId],
    queryFn: () => fetchAnalysis(runId as string),
    enabled: Boolean(runId),
    refetchInterval: (query) => {
      const status = query.state.data?.status
      return status === 'QUEUED' || status === 'RUNNING' ? 5000 : false
    },
  })
}

export function useAnalysisMetrics(runId: string, enabled = true) {
  return useQuery({
    queryKey: ['analysis-metrics', runId],
    queryFn: () => fetchAnalysisMetrics(runId),
    enabled: Boolean(runId) && enabled,
    staleTime: 60_000,
  })
}
