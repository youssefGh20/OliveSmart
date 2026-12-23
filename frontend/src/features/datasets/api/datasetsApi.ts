import { httpClient } from '@/shared/api/httpClient'
import type {
  DatasetStatistics,
  DatasetSummary,
  ImportStatus,
  WeatherImportResult,
} from '@/shared/types/domain'

export async function listDatasets(areaId?: string): Promise<DatasetSummary[]> {
  const { data } = await httpClient.get<DatasetSummary[]>('/api/v1/datasets', {
    params: areaId ? { areaId } : undefined,
  })
  return data
}

export async function fetchDatasetStatistics(
  datasetId: string,
): Promise<DatasetStatistics> {
  const { data } = await httpClient.get<DatasetStatistics>(
    `/api/v1/datasets/${datasetId}/stats`,
  )
  return data
}

export async function submitObservationImport(
  areaId: string,
  file: File,
  onProgress?: (percent: number) => void,
): Promise<ImportStatus> {
  const formData = new FormData()
  formData.append('file', file)
  formData.append('areaId', areaId)

  const { data } = await httpClient.post<ImportStatus>('/api/v1/imports', formData, {
    timeout: 300_000,
    headers: {
      'Content-Type': 'multipart/form-data',
    },
    onUploadProgress: (event) => {
      if (onProgress && event.total && event.total > 0) {
        onProgress(Math.round((event.loaded * 100) / event.total))
      }
    },
  })
  return data
}

export async function fetchImportStatus(importId: string): Promise<ImportStatus> {
  const { data } = await httpClient.get<ImportStatus>(`/api/v1/imports/${importId}`)
  return data
}

export async function submitWeatherImport(
  baseDatasetId: string,
  file: File,
  defaultSource: string | undefined,
  onProgress?: (percent: number) => void,
): Promise<WeatherImportResult> {
  const formData = new FormData()
  formData.append('file', file)
  if (defaultSource && defaultSource.trim().length > 0) {
    formData.append('defaultSource', defaultSource.trim())
  }

  const { data } = await httpClient.post<WeatherImportResult>(
    `/api/v1/datasets/${baseDatasetId}/weather-imports`,
    formData,
    {
      timeout: 300_000,
      headers: {
        'Content-Type': 'multipart/form-data',
      },
      onUploadProgress: (event) => {
        if (onProgress && event.total && event.total > 0) {
          onProgress(Math.round((event.loaded * 100) / event.total))
        }
      },
    },
  )
  return data
}
