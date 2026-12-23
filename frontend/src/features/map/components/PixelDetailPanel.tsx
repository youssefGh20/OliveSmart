import * as React from 'react'
import { useQuery } from '@tanstack/react-query'
import { X } from 'lucide-react'
import { fetchFullPixelSeries } from '@/features/observations/api/observationsApi'
import { fetchPixelTimeline } from '@/features/analyses/api/analysesApi'
import { ErrorState, LoadingSkeleton } from '@/shared/components/Feedback'
import { Badge } from '@/shared/components/StatusBadge'
import { TimeSeriesChart } from '@/shared/components/TimeSeriesChart'
import {
  ABSTENTION_REASON_LABELS,
  getDetectorLabel,
  getPredictorLabel,
} from '@/shared/constants/scientific'
import {
  formatCoordinatesLatLon,
  formatDate,
  formatDecimal,
  shortId,
} from '@/shared/lib/format'
import { cn } from '@/shared/lib/cn'
import type { SelectedMapPixel } from '@/features/map/components/CanvasPixelLayer'
import type { AnalysisRun } from '@/shared/types/domain'

type PixelTabKey = 'indices' | 'detection' | 'history'

const TABS: Array<{ key: PixelTabKey; label: string }> = [
  { key: 'indices', label: 'Indices spectraux' },
  { key: 'detection', label: 'Détection et prédiction' },
  { key: 'history', label: 'Historique' },
]

export function PixelDetailPanel({
  pixel,
  datasetVersion,
  fromYear,
  toYear,
  analysisId,
  analysisRun,
  year,
  week,
  weekStart,
  defaultTab = 'indices',
  onClose,
}: {
  pixel: SelectedMapPixel
  datasetVersion: string
  fromYear: number
  toYear: number
  analysisId: string
  analysisRun?: AnalysisRun | null
  year: number
  week: number
  weekStart: string | null
  defaultTab?: PixelTabKey
  onClose: () => void
}) {
  const [activeTab, setActiveTab] = React.useState<PixelTabKey>(defaultTab)
  const [showSecondaryIndices, setShowSecondaryIndices] = React.useState(false)

  // Reset to relevant default tab when user selects a different mode context
  React.useEffect(() => {
    setActiveTab(defaultTab)
  }, [defaultTab])

  const seriesQuery = useQuery({
    queryKey: ['pixel-series', pixel.pixelId, datasetVersion, fromYear, toYear],
    queryFn: ({ signal }) =>
      fetchFullPixelSeries({
        pixelId: pixel.pixelId,
        datasetVersion,
        fromYear,
        toYear,
        signal,
      }),
    enabled: Boolean(pixel.pixelId && datasetVersion),
    staleTime: 60_000,
  })

  const timelineQuery = useQuery({
    queryKey: ['analysis-pixel-timeline', analysisId, pixel.pixelId],
    queryFn: () => fetchPixelTimeline(analysisId, pixel.pixelId),
    enabled: Boolean(analysisId && pixel.pixelId),
    staleTime: 60_000,
  })

  const obsProps = pixel.observationFeature?.properties
  const anaProps = pixel.analysisFeature?.properties
  const matchingSeriesPoint = (seriesQuery.data ?? []).find(
    (pt) => pt.year === year && pt.week === week,
  )
  const matchingWeekPoint = timelineQuery.data?.points.find(
    (pt) => pt.year === year && pt.week === week,
  )

  const effectiveSceneDate = obsProps?.sceneDate ?? matchingSeriesPoint?.sceneDate ?? null
  const effectiveValid = obsProps?.valid ?? matchingSeriesPoint?.valid ?? null
  const effectiveIndices = {
    ndvi: obsProps ? obsProps.ndvi : (matchingSeriesPoint?.ndvi ?? null),
    ndre: obsProps ? obsProps.ndre : (matchingSeriesPoint?.ndre ?? null),
    ndwi: obsProps ? obsProps.ndwi : (matchingSeriesPoint?.ndwi ?? null),
    savi: obsProps ? obsProps.savi : (matchingSeriesPoint?.savi ?? null),
  }

  const effectiveEvaluable =
    matchingWeekPoint?.evaluable ?? anaProps?.evaluable ?? null
  const effectiveAbstentionReason =
    matchingWeekPoint?.abstentionReason ?? anaProps?.abstentionReason ?? null
  const effectiveConsensus =
    matchingWeekPoint?.consensus ?? anaProps?.consensus ?? null
  const effectivePriority =
    matchingWeekPoint?.priority ?? anaProps?.priority ?? null

  const predByWeekKey = new Map<string, number | null>()
  for (const pt of timelineQuery.data?.points ?? []) {
    const xgbWeather = pt.predictions.find((pr) => pr.predictorId === 'xgboost_with_weather')
    if (xgbWeather) {
      predByWeekKey.set(`${pt.year}-S${pt.week}`, xgbWeather.ndviPredicted)
    }
  }

  // Strictly preserve null values as gaps (never replace missing observations with 0).
  const chartData = (seriesQuery.data ?? []).map((item) => ({
    label: `${item.year}-S${String(item.week).padStart(2, '0')}`,
    ndvi: item.valid ? item.ndvi : null,
    ndre: item.valid ? item.ndre : null,
    ndwi: item.valid ? item.ndwi : null,
    savi: item.valid ? item.savi : null,
    ndviPredicted: predByWeekKey.get(`${item.year}-S${item.week}`) ?? null,
  }))

  const scoresList =
    matchingWeekPoint?.scores ??
    (anaProps?.scores ? Object.values(anaProps.scores) : [])
  const predictionsList =
    matchingWeekPoint?.predictions ??
    (anaProps?.predictions ? Object.values(anaProps.predictions) : [])

  const analysisRunLabel = analysisRun
    ? `${analysisRun.modelVersion} · ${shortId(analysisRun.id)}`
    : analysisId
      ? shortId(analysisId)
      : 'Aucune analyse sélectionnée'

  return (
    <aside
      aria-label="Détails du pixel sélectionné"
      className="flex h-full flex-col rounded-xl border border-[#E2E7DE] bg-white"
    >
      {/* Header with coordinates & explicit selection metadata */}
      <div className="border-b border-[#E2E7DE] px-4 py-3.5">
        <div className="flex items-start justify-between gap-3">
          <div className="min-w-0">
            <h2 className="text-sm font-semibold text-[#203D2B]" title={pixel.pixelId}>
              Pixel {shortId(pixel.pixelId)}
            </h2>
            <p className="mt-0.5 font-mono text-[11px] tabular-nums text-[#526156]">
              {formatCoordinatesLatLon(pixel.latitude, pixel.longitude)}
            </p>
            {pixel.sourcePixelId ? (
              <p className="font-mono text-[11px] text-[#526156]">
                ID source : {pixel.sourcePixelId}
              </p>
            ) : null}
          </div>
          <button
            type="button"
            onClick={onClose}
            aria-label="Fermer le panneau du pixel"
            className="rounded-md p-1 text-[#526156] hover:bg-[#F4F7F3]"
          >
            <X className="h-4 w-4" />
          </button>
        </div>

        {/* Context metadata: week, observation date, analysis run */}
        <div className="mt-2.5 grid grid-cols-2 gap-2 rounded-lg bg-[#F7F8F5] px-3 py-2 text-[11px]">
          <div>
            <span className="text-[#526156]">Semaine : </span>
            <span className="font-medium text-[#1C261F] tabular-nums">
              {year} S{String(week).padStart(2, '0')} ({formatDate(weekStart)})
            </span>
          </div>
          <div>
            <span className="text-[#526156]">Observation : </span>
            <span className="font-medium text-[#1C261F] tabular-nums">
              {effectiveSceneDate ? formatDate(effectiveSceneDate) : 'Indisponible'}
            </span>
          </div>
          <div className="col-span-2 flex flex-wrap items-center justify-between gap-1.5 border-t border-[#E2E7DE]/70 pt-1.5">
            <span>
              <span className="text-[#526156]">Analyse : </span>
              <span className="font-mono font-medium text-[#203D2B]">{analysisRunLabel}</span>
            </span>
            {effectiveEvaluable === false ? (
              <Badge tone="neutral">Abstention</Badge>
            ) : effectivePriority === 'SUSTAINED_PRIORITY' ? (
              <Badge tone="red">Priorité soutenue</Badge>
            ) : (effectiveConsensus ?? 0) >= 3 ? (
              <Badge tone="amber">Consensus ({effectiveConsensus}/6)</Badge>
            ) : effectiveValid === true ? (
              <Badge tone="olive">Observation valide</Badge>
            ) : effectiveValid === false ? (
              <Badge tone="neutral">Masquée / invalide</Badge>
            ) : null}
          </div>
        </div>
      </div>

      {/* Tab strip */}
      <div
        role="tablist"
        aria-label="Sections du détail pixel"
        className="grid grid-cols-3 border-b border-[#E2E7DE] bg-[#F7F8F5]/70 px-2 pt-1.5"
      >
        {TABS.map((tab) => {
          const selected = activeTab === tab.key
          return (
            <button
              key={tab.key}
              type="button"
              role="tab"
              aria-selected={selected}
              onClick={() => setActiveTab(tab.key)}
              className={cn(
                'truncate rounded-t-md border-b-2 px-2 py-2 text-[11px] font-semibold transition-colors',
                selected
                  ? 'border-[#426B45] bg-white text-[#203D2B]'
                  : 'border-transparent text-[#526156] hover:text-[#203D2B]',
              )}
            >
              {tab.label}
            </button>
          )
        })}
      </div>

      {/* Tab content */}
      <div role="tabpanel" className="flex-1 space-y-4 overflow-y-auto p-4 text-xs">
        {activeTab === 'indices' ? (
          <div className="space-y-4">
            <div className="flex items-center justify-between">
              <h3 className="font-semibold text-[#203D2B]">
                Indices spectraux Sentinel-2
              </h3>
              {effectiveValid === true ? (
                <Badge tone="olive">Valide</Badge>
              ) : effectiveValid === false ? (
                <Badge tone="neutral">Invalide / masquée</Badge>
              ) : null}
            </div>

            {!obsProps && seriesQuery.isLoading ? (
              <LoadingSkeleton rows={3} />
            ) : (
              <div className="grid grid-cols-2 gap-2.5">
                {(
                  [
                    ['NDVI', effectiveIndices.ndvi, 'Végétation globale'],
                    ['NDRE', effectiveIndices.ndre, 'Chlorophylle / red-edge'],
                    ['NDWI', effectiveIndices.ndwi, 'Contenu en eau'],
                    ['SAVI', effectiveIndices.savi, 'Ajusté au sol'],
                  ] as const
                ).map(([label, val, hint]) => (
                  <div
                    key={label}
                    className="rounded-lg border border-[#E2E7DE] bg-[#F7F8F5]/40 px-3 py-2.5"
                  >
                    <div className="flex items-baseline justify-between">
                      <span className="font-semibold text-[#203D2B]">{label}</span>
                      <span className="text-[10px] text-[#526156]">{hint}</span>
                    </div>
                    <div className="mt-1 font-mono text-sm font-semibold text-[#1C261F] tabular-nums">
                      {effectiveValid !== false && val !== null
                        ? formatDecimal(val, 4)
                        : 'Indisponible'}
                    </div>
                  </div>
                ))}
              </div>
            )}

            <p className="rounded-lg border border-[#E2E7DE] bg-[#F7F8F5] px-3 py-2 text-[11px] leading-relaxed text-[#526156]">
              Date de scène :{' '}
              <strong className="text-[#1C261F]">
                {effectiveSceneDate ? formatDate(effectiveSceneDate) : 'Aucune acquisition valide'}
              </strong>
              . Les observations masquées (nuages ou qualité insuffisante) restent à{' '}
              <em>Indisponible</em> et ne sont jamais remplacées par zéro.
            </p>
          </div>
        ) : null}

        {activeTab === 'detection' ? (
          <div className="space-y-4">
            {timelineQuery.isLoading && scoresList.length === 0 ? (
              <LoadingSkeleton rows={4} />
            ) : (
              <>
                {effectiveEvaluable === false ? (
                  <div className="rounded-lg border border-slate-200 bg-slate-50 p-3 text-slate-700">
                    <div className="font-semibold">Raison d’abstention</div>
                    <p className="mt-1">
                      {effectiveAbstentionReason
                        ? ABSTENTION_REASON_LABELS[effectiveAbstentionReason] ??
                          effectiveAbstentionReason
                        : 'Fenêtre non évaluable pour cette semaine.'}
                    </p>
                  </div>
                ) : null}

                {/* Detector outputs table with explicit Score / Seuil / Résultat columns */}
                <div>
                  <div className="mb-2 flex items-center justify-between">
                    <h3 className="font-semibold text-[#203D2B]">
                      Détecteurs d’anomalies ({scoresList.length})
                    </h3>
                    {effectiveConsensus !== null ? (
                      <span className="font-mono text-[11px] tabular-nums text-[#526156]">
                        Consensus : {effectiveConsensus}/6 familles
                      </span>
                    ) : null}
                  </div>
                  {scoresList.length === 0 ? (
                    <p className="rounded-lg border border-dashed border-[#CBDAC8] px-3 py-4 text-center text-[#526156]">
                      Aucun score de détecteur disponible pour cette semaine et cette analyse.
                    </p>
                  ) : (
                    <div className="overflow-x-auto rounded-lg border border-[#E2E7DE]">
                      <table className="w-full border-collapse text-left text-[11px]">
                        <thead>
                          <tr className="border-b border-[#E2E7DE] bg-[#F7F8F5] text-[#526156]">
                            <th scope="col" className="px-2.5 py-2 font-semibold">
                              Détecteur
                            </th>
                            <th scope="col" className="px-2 py-2 text-right font-semibold">
                              Score
                            </th>
                            <th scope="col" className="px-2 py-2 text-right font-semibold">
                              Seuil
                            </th>
                            <th scope="col" className="px-2.5 py-2 text-right font-semibold">
                              Résultat
                            </th>
                          </tr>
                        </thead>
                        <tbody className="divide-y divide-[#E2E7DE]">
                          {scoresList.map((s) => (
                            <tr key={s.modelId}>
                              <td className="px-2.5 py-2 font-medium text-[#1C261F]">
                                {getDetectorLabel(s.modelId)}
                              </td>
                              <td className="px-2 py-2 text-right font-mono tabular-nums text-[#1C261F]">
                                {formatDecimal(s.score, 4)}
                              </td>
                              <td className="px-2 py-2 text-right font-mono tabular-nums text-[#526156]">
                                {formatDecimal(s.threshold, 4)}
                              </td>
                              <td className="px-2.5 py-2 text-right">
                                {s.flagged === true ? (
                                  <Badge tone="red">Signalé</Badge>
                                ) : s.flagged === false ? (
                                  <Badge tone="neutral">Non signalé</Badge>
                                ) : (
                                  <Badge tone="neutral">Non évalué</Badge>
                                )}
                              </td>
                            </tr>
                          ))}
                        </tbody>
                      </table>
                    </div>
                  )}
                </div>

                {/* NDVI predictions kept strictly separate */}
                <div>
                  <h3 className="mb-2 font-semibold text-[#203D2B]">
                    Prédictions NDVI (modèles de prévision)
                  </h3>
                  {predictionsList.length === 0 ? (
                    <p className="rounded-lg border border-dashed border-[#CBDAC8] px-3 py-4 text-center text-[#526156]">
                      Aucune prédiction NDVI disponible pour cette semaine.
                    </p>
                  ) : (
                    <div className="overflow-x-auto rounded-lg border border-[#E2E7DE]">
                      <table className="w-full border-collapse text-left text-[11px]">
                        <thead>
                          <tr className="border-b border-[#E2E7DE] bg-[#F7F8F5] text-[#526156]">
                            <th scope="col" className="px-2.5 py-2 font-semibold">
                              Prédicteur
                            </th>
                            <th scope="col" className="px-2 py-2 text-right font-semibold">
                              Prédit
                            </th>
                            <th scope="col" className="px-2.5 py-2 text-right font-semibold">
                              Observé
                            </th>
                          </tr>
                        </thead>
                        <tbody className="divide-y divide-[#E2E7DE]">
                          {predictionsList.map((pr) => (
                            <tr key={pr.predictorId}>
                              <td className="px-2.5 py-2 font-medium text-[#1C261F]">
                                {getPredictorLabel(pr.predictorId)}
                              </td>
                              <td className="px-2 py-2 text-right font-mono tabular-nums text-[#1C261F]">
                                {formatDecimal(pr.ndviPredicted, 4)}
                              </td>
                              <td className="px-2.5 py-2 text-right font-mono tabular-nums text-[#526156]">
                                {formatDecimal(pr.ndviObserved, 4)}
                              </td>
                            </tr>
                          ))}
                        </tbody>
                      </table>
                    </div>
                  )}
                  <p className="mt-2 text-[11px] text-[#526156]">
                    La persistance sert uniquement de référence prédictive et n’intervient pas dans
                    les votes de détection d’anomalies.
                  </p>
                </div>
              </>
            )}
          </div>
        ) : null}

        {activeTab === 'history' ? (
          <div className="space-y-3">
            <div className="flex flex-wrap items-center justify-between gap-2">
              <h3 className="font-semibold text-[#203D2B]">
                Série temporelle ({fromYear}–{toYear})
              </h3>
              <label className="inline-flex cursor-pointer items-center gap-1.5 text-[11px] text-[#526156]">
                <input
                  type="checkbox"
                  checked={showSecondaryIndices}
                  onChange={(e) => setShowSecondaryIndices(e.target.checked)}
                  className="h-3.5 w-3.5 accent-[#426B45]"
                />
                <span>Afficher NDRE / NDWI / SAVI</span>
              </label>
            </div>

            {seriesQuery.isLoading ? (
              <LoadingSkeleton rows={4} />
            ) : seriesQuery.error ? (
              <ErrorState
                error={seriesQuery.error}
                title="Série temporelle indisponible"
                onRetry={() => void seriesQuery.refetch()}
              />
            ) : (
              <TimeSeriesChart
                data={chartData}
                showSecondaryIndices={showSecondaryIndices}
                showPrediction={predByWeekKey.size > 0}
                height={240}
              />
            )}

            <p className="text-[11px] text-[#526156]">
              Les semaines manquantes ou masquées apparaissent comme des interruptions explicites
              dans la courbe (jamais interpolées à zéro).
            </p>
          </div>
        ) : null}
      </div>
    </aside>
  )
}
