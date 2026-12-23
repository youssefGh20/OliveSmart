import { formatInt, shortId } from '@/shared/lib/format'
import type { DatasetStatistics, DatasetSummary } from '@/shared/types/domain'

export type DatasetKind = 'weather_enriched' | 'satellite_only' | 'unknown'

export interface DatasetPresentation {
  kind: DatasetKind
  kindLabel: string
  badgeTone: 'olive' | 'neutral' | 'amber'
  title: string
  subtitle: string
  selectorLabel: string
  isExplicitTestDataset: boolean
}

const EXPLICIT_TEST_PATTERN = /\b(test|fixture|sample|demo|mock)\b/i

export function formatDatasetPeriod(
  fromYear: number | null | undefined,
  toYear: number | null | undefined,
): string {
  if (fromYear && toYear) {
    return fromYear === toYear ? String(fromYear) : `${fromYear}–${toYear}`
  }
  if (fromYear) return `Depuis ${fromYear}`
  if (toYear) return `Jusqu’à ${toYear}`
  return 'Période non renseignée'
}

/**
 * Derives human-readable French dataset labels strictly from actual backend metadata
 * (period, pixel/observation counts, and weatherDays from /stats when available).
 *
 * Scientific & integrity rule: never labels a dataset as a "test dataset" solely from
 * an arbitrary pixel/row threshold unless explicit metadata (e.g. source/filename) supports it.
 */
export function buildDatasetPresentation(
  dataset: DatasetSummary,
  stats?: DatasetStatistics | null,
  explicitMetadataText?: string | null,
): DatasetPresentation {
  const period = formatDatasetPeriod(dataset.fromYear, dataset.toYear)
  const pixelsText = `${formatInt(dataset.pixels)} pixels`
  const isExplicitTestDataset = Boolean(
    explicitMetadataText && EXPLICIT_TEST_PATTERN.test(explicitMetadataText),
  )

  let kind: DatasetKind = 'unknown'
  let kindLabel = 'Sentinel-2'
  let badgeTone: 'olive' | 'neutral' | 'amber' = 'neutral'

  if (stats) {
    if (stats.weatherDays > 0) {
      kind = 'weather_enriched'
      kindLabel = 'Sentinel-2 + Météo'
      badgeTone = 'olive'
    } else {
      kind = 'satellite_only'
      kindLabel = 'Sentinel-2 seul'
      badgeTone = 'amber'
    }
  }

  const testPrefix = isExplicitTestDataset ? 'Jeu de test · ' : ''
  const title = `${testPrefix}${kindLabel} (${period})`

  const detailParts: string[] = [pixelsText, `${formatInt(dataset.rows)} obs.`]
  if (stats) {
    detailParts.push(
      stats.weatherDays > 0
        ? `${formatInt(stats.weatherDays)} j. météo`
        : 'sans météo',
    )
  }

  const subtitle = `${detailParts.join(' · ')} · Réf. ${shortId(dataset.id)}`

  const selectorParts = [title, pixelsText]
  if (stats && stats.weatherDays > 0) {
    selectorParts.push(`${formatInt(stats.weatherDays)} j. météo`)
  } else if (dataset.status !== 'READY') {
    selectorParts.push(dataset.status)
  }

  return {
    kind,
    kindLabel,
    badgeTone,
    title,
    subtitle,
    selectorLabel: selectorParts.join(' · '),
    isExplicitTestDataset,
  }
}
