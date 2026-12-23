import * as React from 'react'
import { useQueries, useQuery } from '@tanstack/react-query'
import {
  fetchDatasetStatistics,
  fetchImportStatus,
  listDatasets,
} from '@/features/datasets/api/datasetsApi'
import type { DatasetStatistics, DatasetSummary } from '@/shared/types/domain'

export function useDatasets(areaId: string) {
  return useQuery({
    queryKey: ['datasets', areaId],
    queryFn: () => listDatasets(areaId),
    enabled: Boolean(areaId),
    staleTime: 30_000,
  })
}

export function useDatasetStatistics(datasetId: string, enabled = true) {
  return useQuery({
    queryKey: ['dataset-stats', datasetId],
    queryFn: () => fetchDatasetStatistics(datasetId),
    enabled: Boolean(datasetId) && enabled,
    staleTime: 60_000,
  })
}

/**
 * Fetches aggregated statistics (including weatherDays) in parallel for READY datasets
 * so dataset selectors and tables can clearly distinguish weather-enriched vs satellite-only
 * versions using real backend metadata.
 */
export function useDatasetStatsMap(
  datasets: DatasetSummary[],
): Record<string, DatasetStatistics> {
  const readyIds = React.useMemo(
    () => datasets.filter((d) => d.status === 'READY').map((d) => d.id),
    [datasets],
  )

  const queries = useQueries({
    queries: readyIds.map((id) => ({
      queryKey: ['dataset-stats', id],
      queryFn: () => fetchDatasetStatistics(id),
      staleTime: 60_000,
    })),
  })

  return React.useMemo(() => {
    const map: Record<string, DatasetStatistics> = {}
    readyIds.forEach((id, idx) => {
      const data = queries[idx]?.data
      if (data) {
        map[id] = data
      }
    })
    return map
  }, [readyIds, queries])
}

const TERMINAL_IMPORT_STATES = new Set(['READY', 'COMPLETED', 'SUCCEEDED', 'FAILED'])

export function useImportJobPolling(importId: string | null) {
  return useQuery({
    queryKey: ['import-job', importId],
    queryFn: () => fetchImportStatus(importId as string),
    enabled: Boolean(importId),
    refetchInterval: (query) => {
      const status = query.state.data?.status
      if (!status) return 3000
      return TERMINAL_IMPORT_STATES.has(status) ? false : 3000
    },
  })
}
