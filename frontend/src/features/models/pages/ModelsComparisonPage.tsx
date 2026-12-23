import * as React from 'react'
import {
  Bar,
  BarChart,
  CartesianGrid,
  Legend,
  ResponsiveContainer,
  Tooltip,
  XAxis,
  YAxis,
} from 'recharts'
import { Info } from 'lucide-react'
import { useWorkspace } from '@/app/providers/WorkspaceContext'
import {
  useAnalyses,
  useAnalysisMetrics,
  useModels,
} from '@/features/analyses/hooks/useAnalyses'
import {
  buildDetectionRows,
  buildPredictionRows,
  filterMetricsForSelection,
  getSortedPeriods,
  getSortedSplits,
  resolveDefaultSplit,
  type DetectionMetricRow,
  type PredictionMetricRow,
} from '@/features/models/lib/modelMetrics'
import { AnalysisSelector } from '@/shared/components/Selectors'
import { DataTable, type ColumnDef } from '@/shared/components/DataTable'
import {
  EmptyState,
  ErrorState,
  LoadingSkeleton,
  PageHeader,
} from '@/shared/components/Feedback'
import { Badge } from '@/shared/components/StatusBadge'
import {
  Card,
  CardContent,
  CardDescription,
  CardHeader,
  CardTitle,
} from '@/shared/components/ui/Card'
import { Select } from '@/shared/components/ui/FormControls'
import {
  getDetectorLabel,
  getPredictorLabel,
  getSplitLabel,
} from '@/shared/constants/scientific'
import {
  formatDecimal,
  formatInt,
  formatRateAsPercent,
  shortId,
} from '@/shared/lib/format'

function PredictionTooltip({
  active,
  payload,
}: {
  active?: boolean
  payload?: Array<{
    name?: string
    value?: number | null
    color?: string
    payload?: PredictionMetricRow
  }>
}) {
  if (!active || !payload || payload.length === 0) return null
  const row = payload[0]?.payload
  return (
    <div className="rounded-lg border border-[#E2E7DE] bg-white px-3 py-2 text-xs shadow-sm">
      <div className="font-semibold text-[#203D2B]">{row?.label ?? '—'}</div>
      <div className="mt-1 space-y-0.5 tabular-nums text-[#1C261F]">
        {payload.map((entry) => (
          <div key={entry.name} className="flex items-center justify-between gap-4">
            <span className="text-[#526156]">{entry.name} :</span>
            <span className="font-mono font-medium">
              {typeof entry.value === 'number' ? formatDecimal(entry.value, 4) : 'Indisponible'}
            </span>
          </div>
        ))}
        {row ? (
          <div className="mt-1 border-t border-[#E2E7DE] pt-1 text-[11px] text-[#526156]">
            Échantillons : {formatInt(row.sampleCount)}
          </div>
        ) : null}
      </div>
    </div>
  )
}

function DetectionTooltip({
  active,
  payload,
}: {
  active?: boolean
  payload?: Array<{
    value?: number | null
    payload?: DetectionMetricRow
  }>
}) {
  if (!active || !payload || payload.length === 0) return null
  const row = payload[0]?.payload
  return (
    <div className="rounded-lg border border-[#E2E7DE] bg-white px-3 py-2 text-xs shadow-sm">
      <div className="font-semibold text-[#203D2B]">{row?.label ?? '—'}</div>
      <div className="mt-1 space-y-0.5 tabular-nums text-[#1C261F]">
        <div className="flex items-center justify-between gap-4">
          <span className="text-[#526156]">Taux d’alerte :</span>
          <span className="font-mono font-medium">
            {row ? formatRateAsPercent(row.alertRate) : 'Indisponible'}
          </span>
        </div>
        {row ? (
          <div className="text-[11px] text-[#526156]">
            Positions évaluées : {formatInt(row.sampleCount)}
          </div>
        ) : null}
      </div>
    </div>
  )
}

export function ModelsComparisonPage() {
  const { selectedAreaId } = useWorkspace()
  const modelsQuery = useModels()
  const analysesQuery = useAnalyses(selectedAreaId, 0, 20)

  const completedRuns = React.useMemo(
    () => (analysesQuery.data?.content ?? []).filter((r) => r.status === 'COMPLETED'),
    [analysesQuery.data],
  )

  const [selectedRunId, setSelectedRunId] = React.useState('')
  const [selectedSplit, setSelectedSplit] = React.useState('')
  const [selectedPeriod, setSelectedPeriod] = React.useState('')

  React.useEffect(() => {
    if (completedRuns.length === 0) {
      setSelectedRunId('')
      return
    }
    if (!completedRuns.some((r) => r.id === selectedRunId)) {
      setSelectedRunId(completedRuns[0].id)
    }
  }, [completedRuns, selectedRunId])

  const metricsQuery = useAnalysisMetrics(selectedRunId, Boolean(selectedRunId))
  const allMetrics = metricsQuery.data ?? []

  const availableSplits = React.useMemo(() => getSortedSplits(allMetrics), [allMetrics])
  const availablePeriods = React.useMemo(() => getSortedPeriods(allMetrics), [allMetrics])

  // Compute effective split & period synchronously so charts and tables NEVER render
  // unfiltered multi-partition rows during state transitions or run switches.
  const activeSplit = availableSplits.includes(selectedSplit)
    ? selectedSplit
    : resolveDefaultSplit(availableSplits)
  const activePeriod = availablePeriods.includes(selectedPeriod)
    ? selectedPeriod
    : (availablePeriods[0] ?? '')

  React.useEffect(() => {
    if (activeSplit && activeSplit !== selectedSplit) {
      setSelectedSplit(activeSplit)
    }
  }, [activeSplit, selectedSplit])

  React.useEffect(() => {
    if (activePeriod && activePeriod !== selectedPeriod) {
      setSelectedPeriod(activePeriod)
    }
  }, [activePeriod, selectedPeriod])

  // Single filtered metric collection shared by both charts and tables.
  const filteredMetrics = React.useMemo(
    () => filterMetricsForSelection(allMetrics, { split: activeSplit, period: activePeriod }),
    [allMetrics, activeSplit, activePeriod],
  )

  const predictionRows = React.useMemo(
    () => buildPredictionRows(filteredMetrics),
    [filteredMetrics],
  )

  const detectionRows = React.useMemo(
    () => buildDetectionRows(filteredMetrics),
    [filteredMetrics],
  )

  if (!selectedAreaId) {
    return (
      <EmptyState
        title="Aucune zone d’étude autorisée"
        description="Les comparaisons de modèles nécessitent un accès à une zone d’étude disposant d’analyses terminées."
      />
    )
  }

  const predColumns: ColumnDef<PredictionMetricRow>[] = [
    { key: 'label', header: 'Modèle de prédiction NDVI', render: (r) => r.label },
    {
      key: 'mae',
      header: 'MAE (plus bas = meilleur)',
      align: 'right',
      render: (r) => formatDecimal(r.mae, 4),
    },
    {
      key: 'rmse',
      header: 'RMSE (plus bas = meilleur)',
      align: 'right',
      render: (r) => formatDecimal(r.rmse, 4),
    },
    {
      key: 'samples',
      header: 'Échantillons',
      align: 'right',
      render: (r) => formatInt(r.sampleCount),
    },
  ]

  const detColumns: ColumnDef<DetectionMetricRow>[] = [
    { key: 'label', header: 'Détecteur d’anomalies', render: (r) => r.label },
    {
      key: 'rate',
      header: 'Taux d’alerte',
      align: 'right',
      render: (r) => formatRateAsPercent(r.alertRate),
    },
    {
      key: 'samples',
      header: 'Positions évaluées',
      align: 'right',
      render: (r) => formatInt(r.sampleCount),
    },
  ]

  const activeSplitLabel = getSplitLabel(activeSplit)

  return (
    <div className="space-y-6">
      <PageHeader
        title="Comparaison scientifique des modèles"
        description="Métriques réelles issues des exécutions terminées. Les erreurs de prédiction NDVI et les taux d’alerte de détection sont strictement séparés."
      />

      {/* Registered model manifests */}
      {modelsQuery.data && modelsQuery.data.length > 0 ? (
        <div className="grid gap-4 md:grid-cols-2">
          {modelsQuery.data.map((manifest) => (
            <Card key={manifest.modelVersion}>
              <CardHeader>
                <div>
                  <CardTitle>Modèle {manifest.modelVersion}</CardTitle>
                  <CardDescription>{manifest.description}</CardDescription>
                </div>
                <Badge tone="olive">
                  {manifest.requiresWeather ? 'Météo requise' : 'Sans météo'}
                </Badge>
              </CardHeader>
              <CardContent className="space-y-2 text-xs text-[#526156]">
                <div>
                  Historique minimal :{' '}
                  <strong className="text-[#1C261F]">{manifest.minHistoryYears} ans</strong> ·
                  Empreinte :{' '}
                  <span className="font-mono" title={manifest.manifestChecksum}>
                    {shortId(manifest.manifestChecksum)}
                  </span>
                </div>
                <div>
                  Détecteurs ({manifest.detectorIds.length}) :{' '}
                  {manifest.detectorIds.map(getDetectorLabel).join(', ')}
                </div>
                <div>
                  Prédicteurs NDVI ({manifest.predictorIds.length}) :{' '}
                  {manifest.predictorIds.map(getPredictorLabel).join(', ')}
                </div>
              </CardContent>
            </Card>
          ))}
        </div>
      ) : modelsQuery.error ? (
        <ErrorState
          error={modelsQuery.error}
          title="Manifestes de modèles indisponibles"
          onRetry={() => void modelsQuery.refetch()}
        />
      ) : null}

      {/* Run + Split + Period selectors */}
      <div className="grid gap-4 rounded-xl border border-[#E2E7DE] bg-white p-4 md:grid-cols-3">
        <div className="space-y-1">
          <label htmlFor="cmp-run" className="text-xs font-medium text-[#203D2B]">
            Analyse terminée
          </label>
          <AnalysisSelector
            id="cmp-run"
            runs={completedRuns}
            value={selectedRunId}
            onChange={setSelectedRunId}
            onlyCompleted
          />
        </div>
        <div className="space-y-1">
          <label htmlFor="cmp-split" className="text-xs font-medium text-[#203D2B]">
            Partition spatiale
          </label>
          <Select
            id="cmp-split"
            value={activeSplit}
            disabled={availableSplits.length === 0}
            onChange={(e) => setSelectedSplit(e.target.value)}
          >
            {availableSplits.map((s) => (
              <option key={s} value={s}>
                {getSplitLabel(s)}
              </option>
            ))}
          </Select>
        </div>
        <div className="space-y-1">
          <label htmlFor="cmp-period" className="text-xs font-medium text-[#203D2B]">
            Période évaluée
          </label>
          <Select
            id="cmp-period"
            value={activePeriod}
            disabled={availablePeriods.length === 0}
            onChange={(e) => setSelectedPeriod(e.target.value)}
          >
            {availablePeriods.map((p) => (
              <option key={p} value={p}>
                {p}
              </option>
            ))}
          </Select>
        </div>
      </div>

      {/* Scientific disclaimer */}
      <div className="flex items-start gap-3 rounded-xl border border-[#CBDAC8] bg-[#F4F7F3] px-4 py-3 text-xs text-[#203D2B]">
        <Info className="mt-0.5 h-4 w-4 shrink-0 text-[#426B45]" />
        <p className="leading-relaxed">
          <strong>Précision méthodologique :</strong> la persistance est strictement une
          référence de prédiction NDVI et n’est jamais évaluée comme détecteur d’anomalies. Les
          taux d’alerte mesurent la proportion de positions signalées, et non une exactitude
          supervisée. Sans vérité terrain labellisée, aucune précision, rappel ou score F1 n’est
          calculé.
        </p>
      </div>

      {completedRuns.length === 0 ? (
        <EmptyState
          title="Aucune analyse terminée"
          description="Les métriques de comparaison apparaîtront dès qu’une analyse sera au statut Terminée."
        />
      ) : metricsQuery.isLoading ? (
        <LoadingSkeleton rows={5} />
      ) : metricsQuery.error ? (
        <ErrorState
          error={metricsQuery.error}
          onRetry={() => void metricsQuery.refetch()}
        />
      ) : (
        <div className="grid gap-6 xl:grid-cols-2">
          {/* Prediction metrics (MAE & RMSE) */}
          <Card>
            <CardHeader>
              <div>
                <CardTitle>Prédiction NDVI — MAE et RMSE</CardTitle>
                <CardDescription>
                  Erreurs de prédiction sur <strong>{activeSplitLabel}</strong> (
                  {activePeriod || '—'}).
                </CardDescription>
              </div>
              <Badge tone="olive">{activeSplitLabel}</Badge>
            </CardHeader>
            <CardContent className="space-y-5">
              {predictionRows.length === 0 ? (
                <p className="text-sm text-[#526156]">
                  Aucune métrique de prédiction exposée pour cette partition et cette période.
                </p>
              ) : (
                <>
                  <div className="h-72 w-full">
                    <ResponsiveContainer width="100%" height="100%">
                      <BarChart
                        data={predictionRows}
                        margin={{ top: 8, right: 16, left: 4, bottom: 16 }}
                      >
                        <CartesianGrid strokeDasharray="3 3" stroke="#E2E7DE" />
                        <XAxis
                          dataKey="shortLabel"
                          tick={{ fontSize: 11, fill: '#526156' }}
                          interval={0}
                          tickMargin={8}
                        />
                        <YAxis
                          tick={{ fontSize: 11, fill: '#526156' }}
                          width={46}
                        />
                        <Tooltip content={<PredictionTooltip />} />
                        <Legend
                          verticalAlign="top"
                          align="right"
                          wrapperStyle={{ fontSize: '12px', paddingBottom: '10px' }}
                        />
                        <Bar dataKey="mae" name="MAE" fill="#426B45" radius={[4, 4, 0, 0]} />
                        <Bar dataKey="rmse" name="RMSE" fill="#203D2B" radius={[4, 4, 0, 0]} />
                      </BarChart>
                    </ResponsiveContainer>
                  </div>
                  <DataTable
                    columns={predColumns}
                    rows={predictionRows}
                    getRowKey={(r) => r.modelId}
                  />
                </>
              )}
            </CardContent>
          </Card>

          {/* Detection alert rates (7 anomaly detectors) */}
          <Card>
            <CardHeader>
              <div>
                <CardTitle>Détection d’anomalies — Taux d’alerte</CardTitle>
                <CardDescription>
                  Proportion de positions signalées (1 ligne par détecteur) sur{' '}
                  <strong>{activeSplitLabel}</strong> ({activePeriod || '—'}).
                </CardDescription>
              </div>
              <Badge tone="amber">{activeSplitLabel}</Badge>
            </CardHeader>
            <CardContent className="space-y-5">
              {detectionRows.length === 0 ? (
                <p className="text-sm text-[#526156]">
                  Aucune métrique de taux d’alerte exposée pour cette partition et cette période.
                </p>
              ) : (
                <>
                  <div className="h-72 w-full">
                    <ResponsiveContainer width="100%" height="100%">
                      <BarChart
                        data={detectionRows}
                        layout="vertical"
                        margin={{ top: 8, right: 24, left: 8, bottom: 8 }}
                      >
                        <CartesianGrid strokeDasharray="3 3" stroke="#E2E7DE" />
                        <XAxis
                          type="number"
                          unit=" %"
                          tick={{ fontSize: 11, fill: '#526156' }}
                        />
                        <YAxis
                          type="category"
                          dataKey="shortLabel"
                          width={118}
                          tick={{ fontSize: 11, fill: '#526156' }}
                          interval={0}
                        />
                        <Tooltip content={<DetectionTooltip />} />
                        <Legend
                          verticalAlign="top"
                          align="right"
                          wrapperStyle={{ fontSize: '12px', paddingBottom: '8px' }}
                        />
                        <Bar
                          dataKey="alertRatePercent"
                          name="Taux d’alerte (%)"
                          fill="#D97706"
                          radius={[0, 4, 4, 0]}
                        />
                      </BarChart>
                    </ResponsiveContainer>
                  </div>
                  <DataTable
                    columns={detColumns}
                    rows={detectionRows}
                    getRowKey={(r) => r.modelId}
                  />
                </>
              )}
            </CardContent>
          </Card>
        </div>
      )}
    </div>
  )
}
