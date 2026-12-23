import { describe, expect, it, vi } from 'vitest'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import {
  buildDetectionRows,
  buildPredictionRows,
  filterMetricsForSelection,
  getSortedSplits,
  resolveDefaultSplit,
} from '@/features/models/lib/modelMetrics'
import {
  computeAnalysisLegendStats,
  computeObservationLegendStats,
  resolveMapStatsScope,
} from '@/features/map/lib/mapStats'
import { buildDatasetPresentation } from '@/features/datasets/lib/datasetPresentation'
import { PixelDetailPanel } from '@/features/map/components/PixelDetailPanel'
import { MapLegend } from '@/shared/components/MapLegend'
import { getSplitLabel } from '@/shared/constants/scientific'
import {
  formatCoordinatesLatLon,
  formatHectares,
  formatInt,
  formatLatitude,
  formatLongitude,
} from '@/shared/lib/format'
import { fetchAlertStats, listAlerts } from '@/features/alerts/api/alertsApi'
import { httpClient } from '@/shared/api/httpClient'
import type {
  AnalysisGeoJsonFeature,
  AnalysisMetric,
  DatasetStatistics,
  DatasetSummary,
  ObservationGeoJsonFeature,
} from '@/shared/types/domain'

describe('Phase 9.1 — Model Comparison Filtering & Labels', () => {
  const sampleMetrics: AnalysisMetric[] = [
    // heldout partition
    { metricName: 'mae', modelId: 'persistence', period: '2024-W06..W52', split: 'heldout', value: 0.0412, sampleCount: 120000 },
    { metricName: 'rmse', modelId: 'persistence', period: '2024-W06..W52', split: 'heldout', value: 0.0589, sampleCount: 120000 },
    { metricName: 'mae', modelId: 'xgboost_with_weather', period: '2024-W06..W52', split: 'heldout', value: 0.0315, sampleCount: 120000 },
    { metricName: 'rmse', modelId: 'xgboost_with_weather', period: '2024-W06..W52', split: 'heldout', value: 0.0442, sampleCount: 120000 },
    { metricName: 'alert_rate', modelId: 'seasonal_zscore', period: '2024-W06..W52', split: 'heldout', value: 0.082, sampleCount: 120000 },
    { metricName: 'alert_rate', modelId: 'isolation_forest', period: '2024-W06..W52', split: 'heldout', value: 0.051, sampleCount: 120000 },
    // Duplicate entry guard in same split
    { metricName: 'alert_rate', modelId: 'isolation_forest', period: '2024-W06..W52', split: 'heldout', value: 0.051, sampleCount: 120000 },
    // Persistence guard (must never appear in anomaly detection table)
    { metricName: 'alert_rate', modelId: 'persistence', period: '2024-W06..W52', split: 'heldout', value: 0.1, sampleCount: 120000 },
    // Other partitions that MUST NOT leak when heldout is selected
    { metricName: 'alert_rate', modelId: 'seasonal_zscore', period: '2024-W06..W52', split: 'fit_region', value: 0.049, sampleCount: 250000 },
    { metricName: 'alert_rate', modelId: 'seasonal_zscore', period: '2024-W06..W52', split: 'all', value: 0.061, sampleCount: 420475 },
    { metricName: 'mae', modelId: 'xgboost_with_weather', period: '2024-W06..W52', split: 'all', value: 0.0291, sampleCount: 420475 },
  ]

  it('translates spatial partition names accurately into French', () => {
    expect(getSplitLabel('heldout')).toBe('Réserve spatiale')
    expect(getSplitLabel('fit_region')).toBe('Zone d’ajustement')
    expect(getSplitLabel('all')).toBe('Ensemble des pixels')
  })

  it('filters strictly to one spatial partition and deduplicates detector alert rates', () => {
    const splits = getSortedSplits(sampleMetrics)
    expect(splits).toEqual(['heldout', 'fit_region', 'all'])
    expect(resolveDefaultSplit(splits)).toBe('heldout')

    const filtered = filterMetricsForSelection(sampleMetrics, {
      split: 'heldout',
      period: '2024-W06..W52',
    })

    // Only heldout records are retained
    expect(filtered.every((m) => m.split === 'heldout')).toBe(true)

    const predRows = buildPredictionRows(filtered)
    expect(predRows).toHaveLength(2)
    expect(predRows.find((r) => r.modelId === 'xgboost_with_weather')?.mae).toBe(0.0315)

    const detRows = buildDetectionRows(filtered)
    // Strictly 1 row per detector, excluding persistence, with heldout values only
    expect(detRows).toHaveLength(2)
    expect(detRows.map((r) => r.modelId)).toEqual(['seasonal_zscore', 'isolation_forest'])
    expect(detRows[0].alertRate).toBe(0.082)
    expect(detRows.some((r) => r.modelId === 'persistence')).toBe(false)
  })
})

describe('Phase 9.1 — Geographic Map Legend, Categories & Nominal Surface', () => {
  const analysisFeatures: AnalysisGeoJsonFeature[] = [
    {
      type: 'Feature',
      id: 'p1',
      geometry: { type: 'Point', coordinates: [-5.35, 33.84] },
      properties: {
        pixelId: 'p1',
        evaluable: true,
        abstentionReason: null,
        consensus: 0,
        priority: 'NONE',
        scores: {},
        predictions: {},
      },
    },
    {
      type: 'Feature',
      id: 'p2',
      geometry: { type: 'Point', coordinates: [-5.34, 33.85] },
      properties: {
        pixelId: 'p2',
        evaluable: true,
        abstentionReason: null,
        consensus: 4,
        priority: 'CONSENSUS',
        scores: {},
        predictions: {},
      },
    },
    {
      type: 'Feature',
      id: 'p3',
      geometry: { type: 'Point', coordinates: [-5.33, 33.86] },
      properties: {
        pixelId: 'p3',
        evaluable: true,
        abstentionReason: null,
        consensus: 5,
        priority: 'SUSTAINED_PRIORITY',
        scores: {},
        predictions: {},
      },
    },
    {
      type: 'Feature',
      id: 'p4',
      geometry: { type: 'Point', coordinates: [-5.32, 33.87] },
      properties: {
        pixelId: 'p4',
        evaluable: false,
        abstentionReason: 'INVALID_TARGET_WEEK',
        consensus: null,
        priority: null,
        scores: {},
        predictions: {},
      },
    },
  ]

  it('computes mutually exclusive analysis categories and nominal sustained-priority hectares', () => {
    const summary = computeAnalysisLegendStats(analysisFeatures, 'priority')
    expect(summary.totalCount).toBe(4)
    expect(summary.categories.map((c) => c.label)).toEqual([
      'Sans consensus d’anomalie',
      'Consensus sans priorité soutenue',
      'Priorité soutenue',
      'Abstention',
    ])
    expect(summary.categories.map((c) => c.count)).toEqual([1, 1, 1, 1])
    expect(summary.categories.reduce((acc, c) => acc + c.count, 0)).toBe(4)
    expect(summary.priorityCount).toBe(1)
    expect(summary.nominalPriorityAreaHa).toBeCloseTo(0.04, 6)
    expect(formatHectares(2926)).toBe('117,04 ha')
  })

  it('computes spectral index ranges and masks null/invalid observations accurately', () => {
    const obsFeatures: ObservationGeoJsonFeature[] = [
      {
        type: 'Feature',
        id: 'o1',
        geometry: { type: 'Point', coordinates: [-5.35, 33.84] },
        properties: {
          pixelId: 'o1',
          sourcePixelId: '100',
          sceneDate: '2024-04-16',
          ndvi: 0.51,
          ndre: 0.25,
          ndwi: 0.05,
          savi: 0.4,
          valid: true,
        },
      },
      {
        type: 'Feature',
        id: 'o2',
        geometry: { type: 'Point', coordinates: [-5.34, 33.85] },
        properties: {
          pixelId: 'o2',
          sourcePixelId: '101',
          sceneDate: '2024-04-16',
          ndvi: null,
          ndre: null,
          ndwi: null,
          savi: null,
          valid: false,
        },
      },
    ]

    const summary = computeObservationLegendStats(obsFeatures, 'ndvi')
    expect(summary.categories.find((c) => c.label === '0,42 à 0,58')?.count).toBe(1)
    expect(summary.categories.find((c) => c.label === 'Masqué / invalide (null)')?.count).toBe(1)
  })

  it('distinguishes viewport, partial, and full-area scopes in MapLegend', () => {
    const vp = resolveMapStatsScope({
      useViewportBbox: true,
      isLoading: false,
      isStreamingMore: false,
      hasMorePages: false,
    })
    expect(vp.scope).toBe('viewport')

    const partial = resolveMapStatsScope({
      useViewportBbox: false,
      isLoading: false,
      isStreamingMore: true,
      hasMorePages: true,
    })
    expect(partial.scope).toBe('partial')

    const full = resolveMapStatsScope({
      useViewportBbox: false,
      isLoading: false,
      isStreamingMore: false,
      hasMorePages: false,
    })
    expect(full.scope).toBe('full_area')

    render(
      <MapLegend
        title="Catégories d’analyse V5"
        items={[{ label: 'Priorité soutenue', color: '#DC2626', count: 2926, percent: 26.19 }]}
        scopeLabel={full.label}
        totalCount={11173}
        priorityCount={2926}
        nominalPriorityAreaHa={2926 * 0.04}
      />,
    )
    expect(screen.getByText(/117,04 ha/)).toBeInTheDocument()
    expect(screen.getByText(/Statistiques sur l’ensemble de la zone/)).toBeInTheDocument()
  })
})

describe('Phase 9.1 — Coordinates, Pixel Drawer Tabs & Detector Columns', () => {
  it('formats negative longitudes as positive magnitude with O (Ouest)', () => {
    expect(formatLatitude(33.84)).toBe('33,84000° N')
    expect(formatLatitude(-12.5)).toBe('12,50000° S')
    expect(formatLongitude(-5.35)).toBe('5,35000° O')
    expect(formatLongitude(2.3522)).toBe('2,35220° E')
    expect(formatCoordinatesLatLon(33.84, -5.35)).toBe('33,84000° N, 5,35000° O')
  })

  it('renders tabbed PixelDetailPanel with explicit Score/Seuil/Résultat and Non signalé', async () => {
    const user = userEvent.setup()
    const qc = new QueryClient({
      defaultOptions: { queries: { retry: false } },
    })

    render(
      <QueryClientProvider client={qc}>
        <PixelDetailPanel
          pixel={{
            pixelId: '11111111-1111-4111-8111-111111111111',
            sourcePixelId: 'PX_42',
            longitude: -5.35,
            latitude: 33.84,
            analysisFeature: {
              type: 'Feature',
              id: '11111111-1111-4111-8111-111111111111',
              geometry: { type: 'Point', coordinates: [-5.35, 33.84] },
              properties: {
                pixelId: '11111111-1111-4111-8111-111111111111',
                evaluable: true,
                abstentionReason: null,
                consensus: 1,
                priority: 'NONE',
                scores: {
                  seasonal_zscore: {
                    modelId: 'seasonal_zscore',
                    score: 1.25,
                    threshold: 2.5,
                    flagged: false,
                  },
                  isolation_forest: {
                    modelId: 'isolation_forest',
                    score: 0.72,
                    threshold: 0.65,
                    flagged: true,
                  },
                },
                predictions: {
                  persistence: {
                    predictorId: 'persistence',
                    ndviPredicted: 0.44,
                    ndviObserved: 0.42,
                  },
                },
              },
            },
          }}
          datasetVersion=""
          fromYear={2020}
          toYear={2024}
          analysisId=""
          year={2024}
          week={16}
          weekStart="2024-04-15"
          defaultTab="detection"
          onClose={() => {}}
        />
      </QueryClientProvider>,
    )

    // Coordinates use O (Ouest) without negative sign
    expect(screen.getByText('33,84000° N, 5,35000° O')).toBeInTheDocument()

    // Tabs exist
    expect(screen.getByRole('tab', { name: 'Indices spectraux' })).toBeInTheDocument()
    expect(screen.getByRole('tab', { name: 'Détection et prédiction' })).toBeInTheDocument()
    expect(screen.getByRole('tab', { name: 'Historique' })).toBeInTheDocument()

    // Explicit detector columns and "Non signalé" (never "Normal")
    expect(screen.getByText('Score')).toBeInTheDocument()
    expect(screen.getByText('Seuil')).toBeInTheDocument()
    expect(screen.getByText('Résultat')).toBeInTheDocument()
    expect(screen.getByText('Non signalé')).toBeInTheDocument()
    expect(screen.getByText('Signalé')).toBeInTheDocument()
    expect(screen.queryByText('Normal')).not.toBeInTheDocument()

    // Switch to Indices spectraux tab
    await user.click(screen.getByRole('tab', { name: 'Indices spectraux' }))
    expect(screen.getByText('Indices spectraux Sentinel-2')).toBeInTheDocument()
  })
})

describe('Phase 9.1 — Dataset Presentation & Alert Stats Contract', () => {
  const baseDataset: DatasetSummary = {
    id: '1fbe60a3-1301-45be-8da6-b7ada8743f0b',
    areaId: '00000000-0000-4000-8000-000000000001',
    status: 'READY',
    rows: 2904979,
    validRows: 2128814,
    pixels: 11173,
    fromYear: 2020,
    toYear: 2024,
    sha256: 'deadbeef12345678',
  }

  const baseStats: DatasetStatistics = {
    datasetVersion: baseDataset.id,
    areaId: baseDataset.areaId,
    status: 'READY',
    fromYear: 2020,
    toYear: 2024,
    pixels: 11173,
    expectedObservations: 2904980,
    observations: 2904979,
    validObservations: 2128814,
    invalidObservations: 776165,
    missingObservations: 1,
    validRatePercent: 73.28,
    coverageRatePercent: 100,
    acquisitionLogRows: 265,
    weatherDays: 1949,
    yearly: [],
  }

  it('distinguishes weather-enriched vs satellite-only datasets and formats French numbers', () => {
    const weatherPres = buildDatasetPresentation(baseDataset, baseStats)
    expect(weatherPres.kind).toBe('weather_enriched')
    expect(weatherPres.title).toBe('Sentinel-2 + Météo (2020–2024)')
    expect(weatherPres.selectorLabel).toContain(formatInt(11173))
    expect(weatherPres.selectorLabel).toContain(formatInt(1949))

    const satOnlyPres = buildDatasetPresentation(baseDataset, { ...baseStats, weatherDays: 0 })
    expect(satOnlyPres.kind).toBe('satellite_only')
    expect(satOnlyPres.title).toBe('Sentinel-2 seul (2020–2024)')
  })

  it('does not guess test-dataset label solely from small pixel counts without explicit metadata', () => {
    const smallDataset: DatasetSummary = { ...baseDataset, pixels: 12, rows: 624 }
    const withoutTestMeta = buildDatasetPresentation(smallDataset, { ...baseStats, pixels: 12, weatherDays: 0 })
    expect(withoutTestMeta.isExplicitTestDataset).toBe(false)
    expect(withoutTestMeta.title).not.toMatch(/test/i)

    const withTestMeta = buildDatasetPresentation(
      smallDataset,
      { ...baseStats, pixels: 12, weatherDays: 0 },
      'fixture_weather_test.csv',
    )
    expect(withTestMeta.isExplicitTestDataset).toBe(true)
    expect(withTestMeta.title).toContain('Jeu de test')
  })

  it('calls GET /api/v1/alerts/stats and forwards runId on listAlerts', async () => {
    const spy = vi.spyOn(httpClient, 'get').mockResolvedValueOnce({
      data: {
        areaId: 'area-1',
        runId: 'run-1',
        from: null,
        to: null,
        total: 17820,
        open: 17820,
        confirmed: 0,
        rejected: 0,
        indeterminate: 0,
      },
    })

    const stats = await fetchAlertStats({ areaId: 'area-1', runId: 'run-1' })
    expect(stats.open).toBe(17820)
    expect(spy).toHaveBeenCalledWith('/api/v1/alerts/stats', {
      params: { areaId: 'area-1', runId: 'run-1', from: undefined, to: undefined },
    })

    spy.mockResolvedValueOnce({ data: { items: [], count: 0, nextCursor: null } })
    await listAlerts({ areaId: 'area-1', runId: 'run-1', status: 'OPEN' })
    expect(spy).toHaveBeenLastCalledWith('/api/v1/alerts', {
      params: {
        areaId: 'area-1',
        runId: 'run-1',
        status: 'OPEN',
        from: undefined,
        to: undefined,
        cursor: undefined,
        limit: 50,
      },
    })

    spy.mockRestore()
  })
})
