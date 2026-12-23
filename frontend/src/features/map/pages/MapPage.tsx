import * as React from 'react'
import { MapContainer, TileLayer } from 'react-leaflet'
import { Loader2, Maximize2, RefreshCw } from 'lucide-react'
import { useWorkspace } from '@/app/providers/WorkspaceContext'
import {
  useDatasets,
  useDatasetStatsMap,
} from '@/features/datasets/hooks/useDatasets'
import { useAnalyses } from '@/features/analyses/hooks/useAnalyses'
import {
  useProgressiveMapLoader,
  type MapMode,
} from '@/features/map/hooks/useProgressiveMapLoader'
import {
  CanvasPixelLayer,
  type AnalysisLayerKey,
  type ObservationLayerKey,
  type SelectedMapPixel,
} from '@/features/map/components/CanvasPixelLayer'
import { PixelDetailPanel } from '@/features/map/components/PixelDetailPanel'
import {
  computeAnalysisLegendStats,
  computeObservationLegendStats,
  resolveMapStatsScope,
} from '@/features/map/lib/mapStats'
import {
  AnalysisSelector,
  DatasetSelector,
  YearWeekSelector,
} from '@/shared/components/Selectors'
import {
  EmptyState,
  ErrorState,
  PageHeader,
} from '@/shared/components/Feedback'
import { MapLegend } from '@/shared/components/MapLegend'
import { Button } from '@/shared/components/ui/Button'
import { Select } from '@/shared/components/ui/FormControls'
import { DETECTOR_LABELS } from '@/shared/constants/scientific'
import { formatDate, formatInt } from '@/shared/lib/format'

const DEFAULT_CENTER: [number, number] = [33.84, -5.35]

export function MapPage() {
  const { selectedAreaId, selectedArea } = useWorkspace()
  const datasetsQuery = useDatasets(selectedAreaId)
  const analysesQuery = useAnalyses(selectedAreaId, 0, 20)

  const readyDatasets = React.useMemo(
    () => (datasetsQuery.data ?? []).filter((d) => d.status === 'READY'),
    [datasetsQuery.data],
  )
  const datasetStatsMap = useDatasetStatsMap(readyDatasets)
  const completedRuns = React.useMemo(
    () => (analysesQuery.data?.content ?? []).filter((r) => r.status === 'COMPLETED'),
    [analysesQuery.data],
  )

  const [mode, setMode] = React.useState<MapMode>('observations')
  const [selectedDatasetId, setSelectedDatasetId] = React.useState('')
  const [selectedRunId, setSelectedRunId] = React.useState('')
  const [year, setYear] = React.useState(2024)
  const [week, setWeek] = React.useState(16)
  const [obsLayer, setObsLayer] = React.useState<ObservationLayerKey>('ndvi')
  const [anaLayer, setAnaLayer] = React.useState<AnalysisLayerKey>('priority')
  const [useViewportBbox, setUseViewportBbox] = React.useState(false)
  const [viewportBbox, setViewportBbox] = React.useState<string | null>(null)
  const [selectedPixel, setSelectedPixel] = React.useState<SelectedMapPixel | null>(null)
  const [fitRequestNonce, setFitRequestNonce] = React.useState(0)

  React.useEffect(() => {
    if (readyDatasets.length === 0) {
      setSelectedDatasetId('')
      return
    }
    if (!readyDatasets.some((d) => d.id === selectedDatasetId)) {
      setSelectedDatasetId(readyDatasets[0].id)
    }
  }, [readyDatasets, selectedDatasetId])

  React.useEffect(() => {
    if (completedRuns.length === 0) {
      setSelectedRunId('')
      return
    }
    if (!completedRuns.some((r) => r.id === selectedRunId)) {
      setSelectedRunId(completedRuns[0].id)
    }
  }, [completedRuns, selectedRunId])

  const activeDataset = readyDatasets.find((d) => d.id === selectedDatasetId) ?? null
  const activeRun = completedRuns.find((r) => r.id === selectedRunId) ?? null

  const availableYears = React.useMemo(() => {
    if (mode === 'analysis' && activeRun) {
      const list: number[] = []
      for (let y = activeRun.fromYear; y <= activeRun.toYear; y++) list.push(y)
      return list
    }
    if (activeDataset?.fromYear && activeDataset?.toYear) {
      const list: number[] = []
      for (let y = activeDataset.fromYear; y <= activeDataset.toYear; y++) list.push(y)
      return list
    }
    return [2024]
  }, [mode, activeRun, activeDataset])

  const minWeek =
    mode === 'analysis' && activeRun && year === activeRun.fromYear ? activeRun.fromWeek : 1
  const maxWeek =
    mode === 'analysis' && activeRun && year === activeRun.toYear ? activeRun.toWeek : 52

  React.useEffect(() => {
    if (availableYears.length > 0 && !availableYears.includes(year)) {
      setYear(availableYears[availableYears.length - 1])
    }
  }, [availableYears, year])

  React.useEffect(() => {
    if (week < minWeek) setWeek(minWeek)
    else if (week > maxWeek) setWeek(maxWeek)
  }, [week, minWeek, maxWeek])

  const loader = useProgressiveMapLoader({
    mode,
    datasetVersion: selectedDatasetId,
    analysisId: selectedRunId,
    year,
    week,
    bbox: useViewportBbox ? viewportBbox : null,
    enabled: Boolean(selectedAreaId),
  })

  const featureCount =
    mode === 'observations'
      ? loader.observationFeatures.length
      : loader.analysisFeatures.length

  const legendSummary = React.useMemo(
    () =>
      mode === 'observations'
        ? computeObservationLegendStats(loader.observationFeatures, obsLayer)
        : computeAnalysisLegendStats(loader.analysisFeatures, anaLayer),
    [mode, loader.observationFeatures, loader.analysisFeatures, obsLayer, anaLayer],
  )

  const statsScope = resolveMapStatsScope({
    useViewportBbox,
    isLoading: loader.isLoading,
    isStreamingMore: loader.isStreamingMore,
    hasMorePages: loader.hasMorePages,
  })

  const scopeTone =
    statsScope.scope === 'full_area'
      ? 'olive'
      : statsScope.scope === 'partial'
        ? 'amber'
        : 'neutral'

  if (!selectedAreaId) {
    return (
      <EmptyState
        title="Aucune zone d’étude autorisée"
        description="La cartographie requiert une autorisation sur au moins une zone d’étude."
      />
    )
  }

  return (
    <div className="space-y-4">
      <PageHeader
        title="Cartographie interactive"
        description={`Centroïdes Sentinel-2 (grille nominale 20 m × 20 m) — ${selectedArea?.name ?? selectedAreaId}.`}
        actions={
          <div className="flex items-center gap-2">
            <Button
              type="button"
              size="sm"
              variant={mode === 'observations' ? 'primary' : 'outline'}
              onClick={() => {
                setMode('observations')
                setSelectedPixel(null)
              }}
            >
              Observations
            </Button>
            <Button
              type="button"
              size="sm"
              variant={mode === 'analysis' ? 'primary' : 'outline'}
              disabled={completedRuns.length === 0}
              onClick={() => {
                setMode('analysis')
                setSelectedPixel(null)
              }}
            >
              Analyse V5
            </Button>
          </div>
        }
      />

      {/* Filter toolbar */}
      <div className="grid gap-3 rounded-xl border border-[#E2E7DE] bg-white p-4 md:grid-cols-12">
        <div className="md:col-span-4">
          <div className="mb-1 text-xs font-medium text-[#203D2B]">
            {mode === 'observations' ? 'Jeu de données READY' : 'Analyse terminée'}
          </div>
          {mode === 'observations' ? (
            <DatasetSelector
              datasets={readyDatasets}
              statsMap={datasetStatsMap}
              value={selectedDatasetId}
              onChange={setSelectedDatasetId}
              onlyReady
            />
          ) : (
            <AnalysisSelector
              runs={completedRuns}
              value={selectedRunId}
              onChange={setSelectedRunId}
              onlyCompleted
            />
          )}
        </div>

        <div className="md:col-span-4">
          <div className="mb-1 text-xs font-medium text-[#203D2B]">
            Année et semaine (calendrier 52 sem.)
          </div>
          <YearWeekSelector
            years={availableYears}
            year={year}
            week={week}
            minWeek={minWeek}
            maxWeek={maxWeek}
            onYearChange={setYear}
            onWeekChange={setWeek}
          />
        </div>

        <div className="md:col-span-4">
          <div className="mb-1 text-xs font-medium text-[#203D2B]">Couche cartographique</div>
          {mode === 'observations' ? (
            <Select
              aria-label="Couche observations"
              value={obsLayer}
              onChange={(e) => setObsLayer(e.target.value as ObservationLayerKey)}
            >
              <option value="ndvi">NDVI</option>
              <option value="ndre">NDRE</option>
              <option value="ndwi">NDWI</option>
              <option value="savi">SAVI</option>
              <option value="validity">Validité / masque qualité</option>
            </Select>
          ) : (
            <Select
              aria-label="Couche analyse"
              value={anaLayer}
              onChange={(e) => setAnaLayer(e.target.value as AnalysisLayerKey)}
            >
              <option value="priority">Priorité soutenue & consensus</option>
              <option value="consensus">Votes de consensus (0–6 familles)</option>
              <option value="abstentions">Abstentions (fenêtres non évaluables)</option>
              {Object.entries(DETECTOR_LABELS).map(([id, label]) => (
                <option key={id} value={`detector:${id}`}>
                  Détecteur : {label}
                </option>
              ))}
            </Select>
          )}
        </div>

        <div className="flex flex-wrap items-center justify-between gap-2 border-t border-[#E2E7DE] pt-3 text-xs text-[#526156] md:col-span-12">
          <div className="flex flex-wrap items-center gap-4">
            <label className="inline-flex cursor-pointer items-center gap-2">
              <input
                type="checkbox"
                checked={useViewportBbox}
                onChange={(e) => setUseViewportBbox(e.target.checked)}
                className="h-4 w-4 accent-[#426B45]"
              />
              <span>Filtrer par emprise visible (bbox)</span>
            </label>
            <span className="tabular-nums">
              {formatInt(featureCount)} pixel(s) chargé(s) · {formatInt(loader.loadedPages)} page(s)
              {loader.weekStart ? ` · Semaine du ${formatDate(loader.weekStart)}` : ''}
            </span>
          </div>
          <div className="flex flex-wrap items-center gap-2">
            {loader.isLoading || loader.isStreamingMore ? (
              <span className="inline-flex items-center gap-1.5 font-medium text-[#426B45]">
                <Loader2 className="h-3.5 w-3.5 animate-spin" />
                {loader.isLoading ? 'Chargement initial…' : 'Chargement progressif…'}
              </span>
            ) : null}
            <Button
              type="button"
              size="sm"
              variant="outline"
              onClick={() => setFitRequestNonce((n) => n + 1)}
            >
              <Maximize2 className="h-3.5 w-3.5" />
              Recentrer sur la zone
            </Button>
            <Button type="button" size="sm" variant="outline" onClick={loader.reload}>
              <RefreshCw className="h-3.5 w-3.5" />
              Actualiser
            </Button>
          </div>
        </div>
      </div>

      {/* Always-visible live legend with actual counts, percentages & scope */}
      <MapLegend
        title={legendSummary.title}
        items={legendSummary.categories}
        scopeLabel={statsScope.label}
        scopeTone={scopeTone}
        totalCount={legendSummary.totalCount}
        priorityCount={legendSummary.priorityCount}
        nominalPriorityAreaHa={legendSummary.nominalPriorityAreaHa}
        footnote="Les points affichés correspondent aux centroïdes des pixels Sentinel-2 (résolution nominale 20 m × 20 m = 0,04 ha) et non à des polygones cadastraux ou à des diagnostics phytosanitaires confirmés."
      />

      {loader.error ? (
        <ErrorState
          error={loader.error}
          title="Erreur lors du chargement de la carte"
          onRetry={loader.reload}
        />
      ) : null}

      <div className="grid gap-4 lg:grid-cols-12">
        <div
          className={
            selectedPixel
              ? 'h-[560px] overflow-hidden rounded-xl border border-[#E2E7DE] bg-white lg:col-span-7 xl:col-span-8'
              : 'h-[560px] overflow-hidden rounded-xl border border-[#E2E7DE] bg-white lg:col-span-12'
          }
        >
          <MapContainer
            center={DEFAULT_CENTER}
            zoom={12}
            preferCanvas
            className="h-full w-full"
          >
            <TileLayer
              attribution='&copy; <a href="https://www.openstreetmap.org/copyright">OpenStreetMap</a>'
              url="https://{s}.tile.openstreetmap.org/{z}/{x}/{y}.png"
            />
            <CanvasPixelLayer
              mode={mode}
              observationFeatures={loader.observationFeatures}
              analysisFeatures={loader.analysisFeatures}
              observationLayer={obsLayer}
              analysisLayer={anaLayer}
              selectedPixelId={selectedPixel?.pixelId ?? null}
              fitKey={`${selectedAreaId}:${selectedDatasetId}:${selectedRunId}`}
              fitRequestNonce={fitRequestNonce}
              useViewportBbox={useViewportBbox}
              onSelectPixel={setSelectedPixel}
              onViewportBboxChange={setViewportBbox}
            />
          </MapContainer>
        </div>

        {selectedPixel ? (
          <div className="h-[560px] lg:col-span-5 xl:col-span-4">
            <PixelDetailPanel
              pixel={selectedPixel}
              datasetVersion={
                mode === 'analysis' && activeRun
                  ? activeRun.datasetVersion
                  : selectedDatasetId
              }
              fromYear={activeDataset?.fromYear ?? 2020}
              toYear={activeDataset?.toYear ?? 2024}
              analysisId={selectedRunId}
              analysisRun={activeRun}
              year={year}
              week={week}
              weekStart={loader.weekStart}
              defaultTab={mode === 'analysis' ? 'detection' : 'indices'}
              onClose={() => setSelectedPixel(null)}
            />
          </div>
        ) : null}
      </div>
    </div>
  )
}
