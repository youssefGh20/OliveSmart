import { httpClient } from '@/shared/api/httpClient'
import type {
  ObservationGeoJsonPage,
  PixelObservationPoint,
  PixelSeriesPage,
} from '@/shared/types/domain'

export interface ObservationMapQuery {
  datasetVersion: string
  year: number
  week: number
  bbox?: string
  cursor?: string | null
  limit?: number
  signal?: AbortSignal
}

export async function fetchObservationMapPage(
  params: ObservationMapQuery,
): Promise<ObservationGeoJsonPage> {
  const { data } = await httpClient.get<ObservationGeoJsonPage>(
    '/api/v1/observations/map',
    {
      params: {
        datasetVersion: params.datasetVersion,
        year: params.year,
        week: params.week,
        bbox: params.bbox || undefined,
        cursor: params.cursor || undefined,
        limit: params.limit ?? 2000,
      },
      signal: params.signal,
    },
  )
  return data
}

export async function fetchPixelSeriesPage(params: {
  pixelId: string
  datasetVersion: string
  fromYear: number
  toYear: number
  cursor?: number
  limit?: number
  signal?: AbortSignal
}): Promise<PixelSeriesPage> {
  const { data } = await httpClient.get<PixelSeriesPage>(
    `/api/v1/pixels/${params.pixelId}/series`,
    {
      params: {
        datasetVersion: params.datasetVersion,
        fromYear: params.fromYear,
        toYear: params.toYear,
        cursor: params.cursor ?? 0,
        limit: params.limit ?? 200,
      },
      signal: params.signal,
    },
  )
  return data
}

export async function fetchFullPixelSeries(params: {
  pixelId: string
  datasetVersion: string
  fromYear: number
  toYear: number
  signal?: AbortSignal
}): Promise<PixelObservationPoint[]> {
  const collected: PixelObservationPoint[] = []
  let cursor: number | null = 0
  let safetyPages = 0

  while (cursor !== null && safetyPages < 10) {
    const page = await fetchPixelSeriesPage({
      ...params,
      cursor,
      limit: 200,
    })
    collected.push(...page.items)
    cursor = page.nextCursor
    safetyPages += 1
  }

  return collected
}
