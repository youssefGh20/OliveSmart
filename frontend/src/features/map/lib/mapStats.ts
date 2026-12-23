import { DETECTOR_LABELS } from '@/shared/constants/scientific'
import { PIXEL_NOMINAL_AREA_HA } from '@/shared/lib/format'
import type {
  AnalysisLayerKey,
  ObservationLayerKey,
} from '@/features/map/components/CanvasPixelLayer'
import type {
  AnalysisGeoJsonFeature,
  ObservationGeoJsonFeature,
} from '@/shared/types/domain'

export interface MapLegendCategory {
  key: string
  label: string
  color: string
  count: number
  percent: number | null
}

export type MapStatsScope = 'viewport' | 'partial' | 'full_area'

export interface MapLegendSummary {
  title: string
  totalCount: number
  categories: MapLegendCategory[]
  priorityCount: number | null
  nominalPriorityAreaHa: number | null
}

function pct(count: number, total: number): number | null {
  if (total <= 0) return null
  return (count / total) * 100
}

export function resolveMapStatsScope(params: {
  useViewportBbox: boolean
  isLoading: boolean
  isStreamingMore: boolean
  hasMorePages: boolean
}): { scope: MapStatsScope; label: string } {
  if (params.isLoading || params.isStreamingMore || params.hasMorePages) {
    return {
      scope: 'partial',
      label: params.useViewportBbox
        ? 'Emprise visible — chargement partiel'
        : 'Zone complète — chargement partiel',
    }
  }
  if (params.useViewportBbox) {
    return {
      scope: 'viewport',
      label: 'Statistiques sur l’emprise visible (viewport)',
    }
  }
  return {
    scope: 'full_area',
    label: 'Statistiques sur l’ensemble de la zone',
  }
}

/**
 * Computes actual mutually exclusive bin counts & percentages matching vegetationColor()
 * thresholds for Sentinel-2 observation layers.
 */
export function computeObservationLegendStats(
  features: ObservationGeoJsonFeature[],
  layer: ObservationLayerKey,
): MapLegendSummary {
  const total = features.length

  if (layer === 'validity') {
    let valid = 0
    let invalid = 0
    for (const f of features) {
      if (f.properties.valid) valid += 1
      else invalid += 1
    }
    return {
      title: 'Qualité des observations Sentinel-2',
      totalCount: total,
      priorityCount: null,
      nominalPriorityAreaHa: null,
      categories: [
        {
          key: 'valid',
          label: 'Observation valide',
          color: '#426B45',
          count: valid,
          percent: pct(valid, total),
        },
        {
          key: 'invalid',
          label: 'Observation invalide / masquée (nuages)',
          color: '#94A3B8',
          count: invalid,
          percent: pct(invalid, total),
        },
      ],
    }
  }

  if (layer === 'ndwi') {
    const counts = [0, 0, 0, 0, 0, 0]
    for (const f of features) {
      const p = f.properties
      const v = p.valid ? p.ndwi : null
      if (v === null || v === undefined || Number.isNaN(v)) counts[5] += 1
      else if (v < -0.2) counts[0] += 1
      else if (v < 0.0) counts[1] += 1
      else if (v < 0.15) counts[2] += 1
      else if (v < 0.3) counts[3] += 1
      else counts[4] += 1
    }
    const defs = [
      { key: 'b0', label: '< -0,20 (très sec)', color: '#B45309' },
      { key: 'b1', label: '-0,20 à 0,00', color: '#D97706' },
      { key: 'b2', label: '0,00 à 0,15', color: '#65A30D' },
      { key: 'b3', label: '0,15 à 0,30', color: '#0D9488' },
      { key: 'b4', label: '≥ 0,30 (humide)', color: '#0369A1' },
      { key: 'masked', label: 'Masqué / invalide (null)', color: '#94A3B8' },
    ]
    return {
      title: 'Indice hydrique NDWI (plages de valeurs)',
      totalCount: total,
      priorityCount: null,
      nominalPriorityAreaHa: null,
      categories: defs.map((d, idx) => ({
        ...d,
        count: counts[idx],
        percent: pct(counts[idx], total),
      })),
    }
  }

  if (layer === 'ndre') {
    const counts = [0, 0, 0, 0, 0, 0]
    for (const f of features) {
      const p = f.properties
      const v = p.valid ? p.ndre : null
      if (v === null || v === undefined || Number.isNaN(v)) counts[5] += 1
      else if (v < 0.1) counts[0] += 1
      else if (v < 0.2) counts[1] += 1
      else if (v < 0.3) counts[2] += 1
      else if (v < 0.42) counts[3] += 1
      else counts[4] += 1
    }
    const defs = [
      { key: 'b0', label: '< 0,10', color: '#DC2626' },
      { key: 'b1', label: '0,10 à 0,20', color: '#D97706' },
      { key: 'b2', label: '0,20 à 0,30', color: '#84A955' },
      { key: 'b3', label: '0,30 à 0,42', color: '#426B45' },
      { key: 'b4', label: '≥ 0,42', color: '#203D2B' },
      { key: 'masked', label: 'Masqué / invalide (null)', color: '#94A3B8' },
    ]
    return {
      title: 'Indice spectral NDRE (plages de valeurs)',
      totalCount: total,
      priorityCount: null,
      nominalPriorityAreaHa: null,
      categories: defs.map((d, idx) => ({
        ...d,
        count: counts[idx],
        percent: pct(counts[idx], total),
      })),
    }
  }

  // NDVI & SAVI share the exact thresholds from vegetationColor()
  const counts = [0, 0, 0, 0, 0, 0]
  for (const f of features) {
    const p = f.properties
    const v = p.valid ? p[layer] : null
    if (v === null || v === undefined || Number.isNaN(v)) counts[5] += 1
    else if (v < 0.15) counts[0] += 1
    else if (v < 0.28) counts[1] += 1
    else if (v < 0.42) counts[2] += 1
    else if (v < 0.58) counts[3] += 1
    else counts[4] += 1
  }
  const defs = [
    { key: 'b0', label: '< 0,15', color: '#DC2626' },
    { key: 'b1', label: '0,15 à 0,28', color: '#D97706' },
    { key: 'b2', label: '0,28 à 0,42', color: '#8BA86B' },
    { key: 'b3', label: '0,42 à 0,58', color: '#426B45' },
    { key: 'b4', label: '≥ 0,58', color: '#203D2B' },
    { key: 'masked', label: 'Masqué / invalide (null)', color: '#94A3B8' },
  ]
  return {
    title: `Indice spectral ${layer.toUpperCase()} (plages de valeurs)`,
    totalCount: total,
    priorityCount: null,
    nominalPriorityAreaHa: null,
    categories: defs.map((d, idx) => ({
      ...d,
      count: counts[idx],
      percent: pct(counts[idx], total),
    })),
  }
}

/**
 * Computes mutually exclusive analysis categories and nominal sustained-priority surface
 * (priority pixel count * 0.04 ha) strictly from actual returned map features.
 */
export function computeAnalysisLegendStats(
  features: AnalysisGeoJsonFeature[],
  layer: AnalysisLayerKey,
): MapLegendSummary {
  const total = features.length

  // Always compute actual sustained-priority count across loaded features
  let sustainedPriorityTotal = 0
  for (const f of features) {
    if (f.properties.evaluable && f.properties.priority === 'SUSTAINED_PRIORITY') {
      sustainedPriorityTotal += 1
    }
  }
  const nominalAreaHa = sustainedPriorityTotal * PIXEL_NOMINAL_AREA_HA

  if (layer === 'priority') {
    let noConsensus = 0
    let consensusOnly = 0
    let sustainedPriority = 0
    let abstention = 0

    for (const f of features) {
      const p = f.properties
      if (!p.evaluable) {
        abstention += 1
      } else if (p.priority === 'SUSTAINED_PRIORITY') {
        sustainedPriority += 1
      } else if ((p.consensus ?? 0) >= 3) {
        consensusOnly += 1
      } else {
        noConsensus += 1
      }
    }

    return {
      title: 'Catégories d’analyse V5 (mutuellement exclusives)',
      totalCount: total,
      priorityCount: sustainedPriority,
      nominalPriorityAreaHa: nominalAreaHa,
      categories: [
        {
          key: 'no_consensus',
          label: 'Sans consensus d’anomalie',
          color: '#426B45',
          count: noConsensus,
          percent: pct(noConsensus, total),
        },
        {
          key: 'consensus_only',
          label: 'Consensus sans priorité soutenue',
          color: '#D97706',
          count: consensusOnly,
          percent: pct(consensusOnly, total),
        },
        {
          key: 'sustained_priority',
          label: 'Priorité soutenue',
          color: '#DC2626',
          count: sustainedPriority,
          percent: pct(sustainedPriority, total),
        },
        {
          key: 'abstention',
          label: 'Abstention',
          color: '#94A3B8',
          count: abstention,
          percent: pct(abstention, total),
        },
      ],
    }
  }

  if (layer === 'consensus') {
    let v0 = 0
    let v12 = 0
    let v34 = 0
    let v56 = 0
    let abst = 0
    for (const f of features) {
      const p = f.properties
      if (!p.evaluable) {
        abst += 1
      } else {
        const votes = p.consensus ?? 0
        if (votes >= 5) v56 += 1
        else if (votes >= 3) v34 += 1
        else if (votes >= 1) v12 += 1
        else v0 += 1
      }
    }
    return {
      title: 'Votes de consensus (0 à 6 familles de détecteurs)',
      totalCount: total,
      priorityCount: sustainedPriorityTotal,
      nominalPriorityAreaHa: nominalAreaHa,
      categories: [
        { key: 'v0', label: '0 famille', color: '#426B45', count: v0, percent: pct(v0, total) },
        { key: 'v12', label: '1 – 2 familles', color: '#8BA86B', count: v12, percent: pct(v12, total) },
        {
          key: 'v34',
          label: '3 – 4 familles (consensus)',
          color: '#D97706',
          count: v34,
          percent: pct(v34, total),
        },
        { key: 'v56', label: '5 – 6 familles', color: '#DC2626', count: v56, percent: pct(v56, total) },
        { key: 'abst', label: 'Abstention', color: '#94A3B8', count: abst, percent: pct(abst, total) },
      ],
    }
  }

  if (layer === 'abstentions') {
    let abst = 0
    let evalCount = 0
    for (const f of features) {
      if (!f.properties.evaluable) abst += 1
      else evalCount += 1
    }
    return {
      title: 'Couverture d’évaluation (abstentions)',
      totalCount: total,
      priorityCount: sustainedPriorityTotal,
      nominalPriorityAreaHa: nominalAreaHa,
      categories: [
        {
          key: 'abst',
          label: 'Abstention (fenêtre non évaluable)',
          color: '#475569',
          count: abst,
          percent: pct(abst, total),
        },
        {
          key: 'eval',
          label: 'Position évaluable',
          color: '#CBDAC8',
          count: evalCount,
          percent: pct(evalCount, total),
        },
      ],
    }
  }

  // Individual detector layer
  const detId = layer.slice('detector:'.length)
  let flagged = 0
  let notFlagged = 0
  let unevaluated = 0
  for (const f of features) {
    const p = f.properties
    if (!p.evaluable) {
      unevaluated += 1
      continue
    }
    const entry = p.scores?.[detId]
    if (!entry || entry.flagged === null || entry.flagged === undefined) {
      unevaluated += 1
    } else if (entry.flagged) {
      flagged += 1
    } else {
      notFlagged += 1
    }
  }

  return {
    title: `Détecteur : ${DETECTOR_LABELS[detId] ?? detId}`,
    totalCount: total,
    priorityCount: sustainedPriorityTotal,
    nominalPriorityAreaHa: nominalAreaHa,
    categories: [
      {
        key: 'flagged',
        label: 'Signalé (score > seuil)',
        color: '#DC2626',
        count: flagged,
        percent: pct(flagged, total),
      },
      {
        key: 'not_flagged',
        label: 'Non signalé (score ≤ seuil)',
        color: '#426B45',
        count: notFlagged,
        percent: pct(notFlagged, total),
      },
      {
        key: 'abst',
        label: 'Abstention / non évalué',
        color: '#94A3B8',
        count: unevaluated,
        percent: pct(unevaluated, total),
      },
    ],
  }
}
