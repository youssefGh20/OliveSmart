import { describe, expect, it } from 'vitest'
import { AxiosError, AxiosHeaders } from 'axios'
import { normalizeApiError } from '@/shared/api/errors'
import {
  retryDelayForReadQuery,
  shouldRetryReadQuery,
} from '@/shared/api/httpClient'

function makeAxiosStatusError(
  status: number,
  data: unknown = {},
  headers: Record<string, string> = {},
): AxiosError {
  return new AxiosError(
    `Request failed with status code ${status}`,
    'ERR_BAD_REQUEST',
    { headers: new AxiosHeaders() },
    undefined,
    {
      status,
      statusText: 'Error',
      headers,
      config: { headers: new AxiosHeaders() },
      data,
    },
  )
}

describe('API Error Handling & Retry Policy', () => {
  it('maps HTTP 400/401/403/404/409/413/422/429/503 to actionable French messages', () => {
    expect(normalizeApiError(makeAxiosStatusError(400)).message).toMatch(/invalide/i)
    expect(normalizeApiError(makeAxiosStatusError(401)).message).toMatch(/session a expiré/i)
    expect(normalizeApiError(makeAxiosStatusError(403)).message).toMatch(/Accès refusé/i)
    expect(normalizeApiError(makeAxiosStatusError(404)).message).toMatch(/introuvable/i)
    expect(normalizeApiError(makeAxiosStatusError(409)).message).toMatch(/Conflit/i)
    expect(normalizeApiError(makeAxiosStatusError(413)).message).toMatch(/250 Mo/i)
    expect(normalizeApiError(makeAxiosStatusError(422)).message).toMatch(/Validation métier/i)

    const rateLimited = normalizeApiError(
      makeAxiosStatusError(429, {}, { 'retry-after': '5' }),
    )
    expect(rateLimited.retryAfterSeconds).toBe(5)
    expect(rateLimited.message).toMatch(/5 seconde/i)

    expect(normalizeApiError(makeAxiosStatusError(503)).message).toMatch(/temporairement indisponible/i)
  })

  it('retries only transient read failures and respects Retry-After', () => {
    for (const nonRetryStatus of [400, 401, 403, 404, 409, 413, 422]) {
      const err = normalizeApiError(makeAxiosStatusError(nonRetryStatus))
      expect(shouldRetryReadQuery(0, err)).toBe(false)
    }

    const err429 = normalizeApiError(
      makeAxiosStatusError(429, {}, { 'retry-after': '4' }),
    )
    expect(shouldRetryReadQuery(0, err429)).toBe(true)
    expect(shouldRetryReadQuery(2, err429)).toBe(false)
    expect(retryDelayForReadQuery(0, err429)).toBe(4000)

    const err503 = normalizeApiError(makeAxiosStatusError(503))
    expect(shouldRetryReadQuery(0, err503)).toBe(true)
    expect(shouldRetryReadQuery(2, err503)).toBe(false)
  })
})
