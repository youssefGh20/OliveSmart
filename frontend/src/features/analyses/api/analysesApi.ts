import {
  downloadAuthenticatedCsv,
  httpClient,
} from '@/shared/api/httpClient'
import type {
  AnalysisGeoJsonPage,
  AnalysisMetric,
  AnalysisPagedResponse,
  AnalysisRun,
  CreateAnalysisPayload,
  ModelManifest,
  PixelTimelineResponse,
} from '@/shared/types/domain'

export async function listModels(): Promise<ModelManifest[]> {
  const { data } = await httpClient.get<ModelManifest[]>('/api/v1/models')
  return data
}

export async function listAnalyses(
  areaId?: string,
  page = 0,
  size = 20,
): Promise<AnalysisPagedResponse<AnalysisRun>> {
  const { data } = await httpClient.get<AnalysisPagedResponse<AnalysisRun>>(
    '/api/v1/analyses',
    {
      params: {
        areaId: areaId || undefined,
        page,
        size,
      },
    },
  )
  return data
}

export async function fetchAnalysis(id: string): Promise<AnalysisRun> {
  const { data } = await httpClient.get<AnalysisRun>(`/api/v1/analyses/${id}`)
  return data
}

export async function createAnalysis(
  payload: CreateAnalysisPayload,
  idempotencyKey: string,
): Promise<AnalysisRun> {
  const { data } = await httpClient.post<AnalysisRun>('/api/v1/analyses', payload, {
    headers: {
      'Idempotency-Key': idempotencyKey,
    },
  })
  return data
}

export async function fetchAnalysisMapPage(params: {
  analysisId: string
  year: number
  week: number
  bbox?: string
  cursor?: string | null
  limit?: number
  signal?: AbortSignal
}): Promise<AnalysisGeoJsonPage> {
  const { data } = await httpClient.get<AnalysisGeoJsonPage>(
    `/api/v1/analyses/${params.analysisId}/map`,
    {
      params: {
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

export async function fetchPixelTimeline(
  analysisId: string,
  pixelId: string,
): Promise<PixelTimelineResponse> {
  const { data } = await httpClient.get<PixelTimelineResponse>(
    `/api/v1/analyses/${analysisId}/pixels/${pixelId}`,
  )
  return data
}

export async function fetchAnalysisMetrics(
  analysisId: string,
): Promise<AnalysisMetric[]> {
  const { data } = await httpClient.get<AnalysisMetric[]>(
    `/api/v1/analyses/${analysisId}/metrics`,
  )
  return data
}

export async function exportAnalysisCsv(analysisId: string): Promise<void> {
  await downloadAuthenticatedCsv(
    `/api/v1/analyses/${analysisId}/export`,
    {},
    `analysis-${analysisId}.csv`,
  )
}
