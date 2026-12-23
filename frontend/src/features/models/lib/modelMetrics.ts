import {
  DETECTOR_LABELS,
  PREDICTOR_LABELS,
  getDetectorLabel,
  getDetectorShortLabel,
  getPredictorLabel,
  getPredictorShortLabel,
} from '@/shared/constants/scientific'
import type { AnalysisMetric } from '@/shared/types/domain'

export interface PredictionMetricRow {
  modelId: string
  label: string
  shortLabel: string
  mae: number | null
  rmse: number | null
  sampleCount: number
}

export interface DetectionMetricRow {
  modelId: string
  label: string
  shortLabel: string
  alertRate: number | null
  alertRatePercent: number | null
  sampleCount: number
  split: string
  period: string
}

const SPLIT_ORDER: Record<string, number> = {
  heldout: 0,
  held_out: 0,
  fit_region: 1,
  all: 2,
}

const DETECTOR_ORDER = Object.keys(DETECTOR_LABELS)
const PREDICTOR_ORDER = Object.keys(PREDICTOR_LABELS)

export function normalizeSplit(split: string): string {
  return split.trim().toLowerCase()
}

export function getSortedSplits(metrics: AnalysisMetric[]): string[] {
  const unique = Array.from(new Set(metrics.map((m) => m.split).filter(Boolean)))
  return unique.sort((a, b) => {
    const oa = SPLIT_ORDER[normalizeSplit(a)] ?? 99
    const ob = SPLIT_ORDER[normalizeSplit(b)] ?? 99
    return oa !== ob ? oa - ob : a.localeCompare(b)
  })
}

export function getSortedPeriods(metrics: AnalysisMetric[]): string[] {
  return Array.from(new Set(metrics.map((m) => m.period).filter(Boolean))).sort()
}

export function resolveDefaultSplit(splits: string[]): string {
  if (splits.length === 0) return ''
  return (
    splits.find((s) => normalizeSplit(s) === 'heldout') ??
    splits.find((s) => normalizeSplit(s) === 'held_out') ??
    splits.find((s) => normalizeSplit(s) === 'all') ??
    splits[0]
  )
}

/**
 * Filters analysis metrics strictly to ONE spatial partition and ONE period.
 * Never returns a mixed multi-partition collection when a partition or period is missing.
 */
export function filterMetricsForSelection(
  metrics: AnalysisMetric[],
  selection: { split: string; period: string },
): AnalysisMetric[] {
  if (!selection.split || !selection.period) {
    return []
  }
  const targetSplit = normalizeSplit(selection.split)
  return metrics.filter(
    (m) => normalizeSplit(m.split) === targetSplit && m.period === selection.period,
  )
}

/**
 * Extracts strictly NDVI prediction error rows (MAE & RMSE) from a single-partition,
 * single-period filtered metric set.
 */
export function buildPredictionRows(
  filteredMetrics: AnalysisMetric[],
): PredictionMetricRow[] {
  const byModel = new Map<string, PredictionMetricRow>()

  for (const m of filteredMetrics) {
    const metricType = m.metricName.trim().toLowerCase()
    if (metricType !== 'mae' && metricType !== 'rmse') continue

    const existing = byModel.get(m.modelId) ?? {
      modelId: m.modelId,
      label: getPredictorLabel(m.modelId),
      shortLabel: getPredictorShortLabel(m.modelId),
      mae: null,
      rmse: null,
      sampleCount: m.sampleCount,
    }
    if (metricType === 'mae') existing.mae = m.value
    if (metricType === 'rmse') existing.rmse = m.value
    existing.sampleCount = Math.max(existing.sampleCount, m.sampleCount)
    byModel.set(m.modelId, existing)
  }

  return Array.from(byModel.values()).sort((a, b) => {
    const ia = PREDICTOR_ORDER.indexOf(a.modelId)
    const ib = PREDICTOR_ORDER.indexOf(b.modelId)
    return (ia === -1 ? 99 : ia) - (ib === -1 ? 99 : ib)
  })
}

/**
 * Extracts strictly anomaly detection alert-rate rows from a single-partition,
 * single-period filtered metric set.
 * - Excludes 'persistence' (strictly a prediction baseline, never an anomaly detector).
 * - Deduplicates to at most ONE alert-rate row per detector.
 */
export function buildDetectionRows(
  filteredMetrics: AnalysisMetric[],
): DetectionMetricRow[] {
  const byDetector = new Map<string, DetectionMetricRow>()

  for (const m of filteredMetrics) {
    const metricType = m.metricName.trim().toLowerCase()
    if (metricType !== 'alert_rate') continue
    if (m.modelId === 'persistence') continue
    if (byDetector.has(m.modelId)) continue

    byDetector.set(m.modelId, {
      modelId: m.modelId,
      label: getDetectorLabel(m.modelId),
      shortLabel: getDetectorShortLabel(m.modelId),
      alertRate: m.value,
      alertRatePercent:
        m.value !== null && !Number.isNaN(m.value)
          ? Number((m.value * 100).toFixed(2))
          : null,
      sampleCount: m.sampleCount,
      split: m.split,
      period: m.period,
    })
  }

  return Array.from(byDetector.values()).sort((a, b) => {
    const ia = DETECTOR_ORDER.indexOf(a.modelId)
    const ib = DETECTOR_ORDER.indexOf(b.modelId)
    return (ia === -1 ? 99 : ia) - (ib === -1 ? 99 : ib)
  })
}
