import * as React from 'react'
import { fetchObservationMapPage } from '@/features/observations/api/observationsApi'
import { fetchAnalysisMapPage } from '@/features/analyses/api/analysesApi'
import { ApiError, normalizeApiError } from '@/shared/api/errors'
import type {
  AnalysisGeoJsonFeature,
  ObservationGeoJsonFeature,
} from '@/shared/types/domain'

export type MapMode = 'observations' | 'analysis'

export interface ProgressiveMapState {
  observationFeatures: ObservationGeoJsonFeature[]
  analysisFeatures: AnalysisGeoJsonFeature[]
  weekStart: string | null
  loadedPages: number
  isLoading: boolean
  isStreamingMore: boolean
  hasMorePages: boolean
  isComplete: boolean
  error: ApiError | null
  reload: () => void
}

const MAX_PROGRESSIVE_PAGES = 10

export function useProgressiveMapLoader(params: {
  mode: MapMode
  datasetVersion: string
  analysisId: string
  year: number
  week: number
  bbox: string | null
  enabled: boolean
}): ProgressiveMapState {
  const { mode, datasetVersion, analysisId, year, week, bbox, enabled } = params

  const [observationFeatures, setObservationFeatures] = React.useState<
    ObservationGeoJsonFeature[]
  >([])
  const [analysisFeatures, setAnalysisFeatures] = React.useState<
    AnalysisGeoJsonFeature[]
  >([])
  const [weekStart, setWeekStart] = React.useState<string | null>(null)
  const [loadedPages, setLoadedPages] = React.useState(0)
  const [isLoading, setIsLoading] = React.useState(false)
  const [isStreamingMore, setIsStreamingMore] = React.useState(false)
  const [hasMorePages, setHasMorePages] = React.useState(false)
  const [error, setError] = React.useState<ApiError | null>(null)
  const [reloadNonce, setReloadNonce] = React.useState(0)

  const reload = React.useCallback(() => {
    setReloadNonce((n) => n + 1)
  }, [])

  React.useEffect(() => {
    const canFetch =
      enabled &&
      (mode === 'observations' ? Boolean(datasetVersion) : Boolean(analysisId))

    if (!canFetch) {
      setObservationFeatures([])
      setAnalysisFeatures([])
      setWeekStart(null)
      setLoadedPages(0)
      setIsLoading(false)
      setIsStreamingMore(false)
      setHasMorePages(false)
      setError(null)
      return
    }

    const controller = new AbortController()
    let cancelled = false

    async function run() {
      setIsLoading(true)
      setIsStreamingMore(false)
      setHasMorePages(false)
      setError(null)
      setLoadedPages(0)
      setObservationFeatures([])
      setAnalysisFeatures([])

      let cursor: string | null = null
      let pageIdx = 0

      try {
        while (pageIdx < MAX_PROGRESSIVE_PAGES) {
          if (cancelled) return

          if (mode === 'observations') {
            const page = await fetchObservationMapPage({
              datasetVersion,
              year,
              week,
              bbox: bbox ?? undefined,
              cursor,
              limit: 2000,
              signal: controller.signal,
            })
            if (cancelled) return

            if (pageIdx === 0) {
              setWeekStart(page.weekStart)
              setObservationFeatures(page.features)
              setIsLoading(false)
            } else {
              setObservationFeatures((prev) => [...prev, ...page.features])
            }
            pageIdx += 1
            setLoadedPages(pageIdx)
            cursor = page.nextCursor
          } else {
            const page = await fetchAnalysisMapPage({
              analysisId,
              year,
              week,
              bbox: bbox ?? undefined,
              cursor,
              limit: 2000,
              signal: controller.signal,
            })
            if (cancelled) return

            if (pageIdx === 0) {
              setWeekStart(page.weekStart)
              setAnalysisFeatures(page.features)
              setIsLoading(false)
            } else {
              setAnalysisFeatures((prev) => [...prev, ...page.features])
            }
            pageIdx += 1
            setLoadedPages(pageIdx)
            cursor = page.nextCursor
          }

          if (!cursor) {
            setHasMorePages(false)
            break
          }
          setHasMorePages(true)
          setIsStreamingMore(true)
        }
      } catch (err) {
        if (cancelled) return
        const normalized = normalizeApiError(err)
        if (!normalized.isCanceled) {
          setError(normalized)
        }
      } finally {
        if (!cancelled) {
          setIsLoading(false)
          setIsStreamingMore(false)
        }
      }
    }

    void run()

    return () => {
      cancelled = true
      controller.abort()
    }
  }, [mode, datasetVersion, analysisId, year, week, bbox, enabled, reloadNonce])

  const isComplete = !isLoading && !isStreamingMore && !hasMorePages && loadedPages > 0

  return {
    observationFeatures,
    analysisFeatures,
    weekStart,
    loadedPages,
    isLoading,
    isStreamingMore,
    hasMorePages,
    isComplete,
    error,
    reload,
  }
}
