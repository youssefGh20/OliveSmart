export const PIXEL_NOMINAL_AREA_HA = 0.04 // 20 m × 20 m = 400 m² = 0,04 ha

const frNumber = new Intl.NumberFormat('fr-FR')
const frDecimal2 = new Intl.NumberFormat('fr-FR', {
  minimumFractionDigits: 2,
  maximumFractionDigits: 2,
})
const frDecimal4 = new Intl.NumberFormat('fr-FR', {
  minimumFractionDigits: 4,
  maximumFractionDigits: 4,
})
const frDate = new Intl.DateTimeFormat('fr-FR', {
  year: 'numeric',
  month: '2-digit',
  day: '2-digit',
})
const frDateTime = new Intl.DateTimeFormat('fr-FR', {
  year: 'numeric',
  month: '2-digit',
  day: '2-digit',
  hour: '2-digit',
  minute: '2-digit',
})

export function formatInt(value: number | null | undefined): string {
  if (value === null || value === undefined || Number.isNaN(value)) return '—'
  return frNumber.format(Math.round(value))
}

export function formatDecimal(
  value: number | null | undefined,
  decimals: 2 | 4 = 2,
): string {
  if (value === null || value === undefined || Number.isNaN(value)) return '—'
  return decimals === 4 ? frDecimal4.format(value) : frDecimal2.format(value)
}

export function formatPercent(value: number | null | undefined): string {
  if (value === null || value === undefined || Number.isNaN(value)) return '—'
  return `${frDecimal2.format(value)} %`
}

export function formatRateAsPercent(fraction: number | null | undefined): string {
  if (fraction === null || fraction === undefined || Number.isNaN(fraction)) return '—'
  return `${frDecimal2.format(fraction * 100)} %`
}

export function formatDate(isoDate: string | null | undefined): string {
  if (!isoDate) return '—'
  const parsed = new Date(isoDate.length === 10 ? `${isoDate}T00:00:00Z` : isoDate)
  if (Number.isNaN(parsed.getTime())) return isoDate
  return frDate.format(parsed)
}

export function formatDateTime(isoInstant: string | null | undefined): string {
  if (!isoInstant) return '—'
  const parsed = new Date(isoInstant)
  if (Number.isNaN(parsed.getTime())) return isoInstant
  return frDateTime.format(parsed)
}

const frCoord = new Intl.NumberFormat('fr-FR', {
  minimumFractionDigits: 5,
  maximumFractionDigits: 5,
})

export function formatCoordinate(value: number | null | undefined): string {
  if (value === null || value === undefined || Number.isNaN(value)) return '—'
  return value.toFixed(5)
}

/**
 * Formats WGS84 latitude as positive magnitude + cardinal direction (N / S).
 */
export function formatLatitude(lat: number | null | undefined): string {
  if (lat === null || lat === undefined || Number.isNaN(lat)) return '—'
  const dir = lat >= 0 ? 'N' : 'S'
  return `${frCoord.format(Math.abs(lat))}° ${dir}`
}

/**
 * Formats WGS84 longitude as positive magnitude + French cardinal direction (E / O).
 * Negative longitudes (west of Greenwich, e.g. Meknès ≈ -5.35) display as "5,35000° O".
 */
export function formatLongitude(lon: number | null | undefined): string {
  if (lon === null || lon === undefined || Number.isNaN(lon)) return '—'
  const dir = lon >= 0 ? 'E' : 'O'
  return `${frCoord.format(Math.abs(lon))}° ${dir}`
}

export function formatCoordinatesLatLon(
  lat: number | null | undefined,
  lon: number | null | undefined,
): string {
  if (
    lat === null ||
    lat === undefined ||
    Number.isNaN(lat) ||
    lon === null ||
    lon === undefined ||
    Number.isNaN(lon)
  ) {
    return '—'
  }
  return `${formatLatitude(lat)}, ${formatLongitude(lon)}`
}

export function formatHectares(pixelCount: number | null | undefined): string {
  if (pixelCount === null || pixelCount === undefined || Number.isNaN(pixelCount)) {
    return '—'
  }
  return `${frDecimal2.format(pixelCount * PIXEL_NOMINAL_AREA_HA)} ha`
}

export function shortId(id: string | null | undefined): string {
  if (!id) return '—'
  return id.length > 8 ? `${id.slice(0, 8)}…` : id
}

/**
 * Computes the non-ISO OliveSmart week start date:
 * January 1 + 7 * (week - 1), for weeks 1 through 52.
 */
export function computeOliveWeekStart(year: number, week: number): string {
  const safeWeek = Math.max(1, Math.min(52, Math.trunc(week)))
  const base = new Date(Date.UTC(year, 0, 1))
  base.setUTCDate(1 + 7 * (safeWeek - 1))
  return base.toISOString().slice(0, 10)
}
