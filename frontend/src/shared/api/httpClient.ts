import axios, { type InternalAxiosRequestConfig } from 'axios'
import { env } from '@/shared/lib/env'
import { ApiError, normalizeApiError } from '@/shared/api/errors'

type AccessTokenProvider = () => string | null
type UnauthorizedHandler = () => void

let tokenProvider: AccessTokenProvider = () => null
let onUnauthorizedHandler: UnauthorizedHandler | null = null

export function registerAuthInterceptors(
  getAccessToken: AccessTokenProvider,
  onUnauthorized: UnauthorizedHandler,
): void {
  tokenProvider = getAccessToken
  onUnauthorizedHandler = onUnauthorized
}

function generateCorrelationId(): string {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
    return crypto.randomUUID()
  }
  return `web-${Date.now()}-${Math.random().toString(16).slice(2, 10)}`
}

export const httpClient = axios.create({
  baseURL: env.apiBaseUrl,
  timeout: 30_000,
  headers: {
    Accept: 'application/json',
  },
})

httpClient.interceptors.request.use((config: InternalAxiosRequestConfig) => {
  const token = tokenProvider()
  if (token) {
    config.headers.set('Authorization', `Bearer ${token}`)
  }
  if (!config.headers.has('X-Correlation-Id')) {
    config.headers.set('X-Correlation-Id', generateCorrelationId())
  }
  return config
})

httpClient.interceptors.response.use(
  (response) => response,
  (error: unknown) => {
    const normalized = normalizeApiError(error)
    if (normalized.status === 401 && onUnauthorizedHandler) {
      onUnauthorizedHandler()
    }
    return Promise.reject(normalized)
  },
)

/**
 * TanStack Query retry policy:
 * - Never retry canceled requests or client errors (400, 401, 403, 404, 409, 413, 422).
 * - Retry only transient read errors (network, 429, 503, 504) at most twice.
 */
export function shouldRetryReadQuery(failureCount: number, error: unknown): boolean {
  if (failureCount >= 2) return false
  const apiError = error instanceof ApiError ? error : normalizeApiError(error)
  if (apiError.isCanceled) return false
  return (
    apiError.isNetworkError ||
    apiError.status === 429 ||
    apiError.status === 503 ||
    apiError.status === 504
  )
}

export function retryDelayForReadQuery(attemptIndex: number, error: unknown): number {
  const apiError = error instanceof ApiError ? error : normalizeApiError(error)
  if (apiError.status === 429 && apiError.retryAfterSeconds) {
    return apiError.retryAfterSeconds * 1000
  }
  return Math.min(1000 * 2 ** attemptIndex, 8000)
}

export async function downloadAuthenticatedCsv(
  url: string,
  params: Record<string, string | number | undefined>,
  fallbackFilename: string,
): Promise<void> {
  const response = await httpClient.get<Blob>(url, {
    params,
    responseType: 'blob',
    timeout: 180_000,
    headers: {
      Accept: 'text/csv',
    },
  })

  const disposition = response.headers['content-disposition'] as string | undefined
  let filename = fallbackFilename
  if (disposition) {
    const match = /filename="?([^";]+)"?/i.exec(disposition)
    if (match?.[1]) {
      filename = match[1]
    }
  }

  const blobUrl = URL.createObjectURL(response.data)
  try {
    const anchor = document.createElement('a')
    anchor.href = blobUrl
    anchor.download = filename
    document.body.appendChild(anchor)
    anchor.click()
    document.body.removeChild(anchor)
  } finally {
    URL.revokeObjectURL(blobUrl)
  }
}
