import * as React from 'react'
import { Link } from 'react-router-dom'
import { ArrowRight, Users } from 'lucide-react'
import { useAuth } from '@/features/auth/providers/AuthProvider'
import { useWorkspace } from '@/app/providers/WorkspaceContext'
import {
  useDatasets,
  useDatasetStatistics,
  useDatasetStatsMap,
} from '@/features/datasets/hooks/useDatasets'
import { buildDatasetPresentation } from '@/features/datasets/lib/datasetPresentation'
import { useAnalyses } from '@/features/analyses/hooks/useAnalyses'
import { useAlertStats } from '@/features/alerts/hooks/useAlerts'
import {
  AnalysisSelector,
  DatasetSelector,
} from '@/shared/components/Selectors'
import { DataTable, type ColumnDef } from '@/shared/components/DataTable'
import {
  EmptyState,
  ErrorState,
  LoadingSkeleton,
  PageHeader,
  StatCard,
} from '@/shared/components/Feedback'
import { StatusBadge } from '@/shared/components/StatusBadge'
import { TimeSeriesChart } from '@/shared/components/TimeSeriesChart'
import { Button } from '@/shared/components/ui/Button'
import {
  Card,
  CardContent,
  CardDescription,
  CardHeader,
  CardTitle,
} from '@/shared/components/ui/Card'
import { ANALYSIS_STATUS_LABELS } from '@/shared/constants/scientific'
import {
  formatDateTime,
  formatHectares,
  formatInt,
  formatPercent,
  shortId,
} from '@/shared/lib/format'
import type { AnalysisRun } from '@/shared/types/domain'

export function DashboardPage() {
  const { hasRole } = useAuth()
  const { selectedAreaId, selectedArea, isLoadingAreas, areasError, refetchAreas } =
    useWorkspace()

  const datasetsQuery = useDatasets(selectedAreaId)
  const analysesQuery = useAnalyses(selectedAreaId, 0, 10)

  const datasets = datasetsQuery.data ?? []
  const datasetStatsMap = useDatasetStatsMap(datasets)
  const runs = analysesQuery.data?.content ?? []

  const [selectedDatasetId, setSelectedDatasetId] = React.useState('')
  const [selectedRunId, setSelectedRunId] = React.useState('')

  React.useEffect(() => {
    if (datasets.length === 0) {
      setSelectedDatasetId('')
      return
    }
    if (!datasets.some((d) => d.id === selectedDatasetId)) {
      const ready = datasets.find((d) => d.status === 'READY') ?? datasets[0]
      setSelectedDatasetId(ready.id)
    }
  }, [datasets, selectedDatasetId])

  React.useEffect(() => {
    if (runs.length === 0) {
      setSelectedRunId('')
      return
    }
    if (!runs.some((r) => r.id === selectedRunId)) {
      const completed = runs.find((r) => r.status === 'COMPLETED') ?? runs[0]
      setSelectedRunId(completed.id)
    }
  }, [runs, selectedRunId])

  const selectedDataset = datasets.find((d) => d.id === selectedDatasetId) ?? null
  const selectedRun = runs.find((r) => r.id === selectedRunId) ?? null

  const statsQuery = useDatasetStatistics(
    selectedDatasetId,
    selectedDataset?.status === 'READY',
  )

  // Real database aggregation scoped to the selected analysis run (never a 50+ page count).
  const alertStatsQuery = useAlertStats(
    {
      areaId: selectedAreaId,
      runId: selectedRunId || undefined,
    },
    Boolean(selectedAreaId),
  )

  if (isLoadingAreas) {
    return <LoadingSkeleton rows={6} />
  }

  if (areasError) {
    return (
      <ErrorState
        error={areasError}
        title="Impossible de charger les zones d’étude autorisées"
        onRetry={refetchAreas}
      />
    )
  }

  if (!selectedAreaId) {
    return (
      <div className="space-y-6">
        <PageHeader title="Tableau de bord" />
        <EmptyState
          title="Aucune zone d’étude attribuée"
          description="Votre compte est authentifié mais ne dispose actuellement d’aucune autorisation sur une zone d’étude. Demandez à un administrateur de vous accorder un accès."
          action={
            hasRole('ADMIN') ? (
              <Button asChild>
                <Link to="/users">
                  <Users className="h-4 w-4" />
                  Gérer les utilisateurs et droits d’accès
                </Link>
              </Button>
            ) : undefined
          }
        />
      </div>
    )
  }

  const selectedDatasetPresentation = selectedDataset
    ? buildDatasetPresentation(
        selectedDataset,
        statsQuery.data ?? datasetStatsMap[selectedDataset.id],
      )
    : null

  const ndviTrendData = (statsQuery.data?.yearly ?? []).map((y) => ({
    label: String(y.year),
    ndvi: y.meanNdvi,
  }))

  const recentRunColumns: ColumnDef<AnalysisRun>[] = [
    {
      key: 'id',
      header: 'Exécution',
      render: (r) => (
        <span className="font-mono text-xs" title={r.id}>
          {shortId(r.id)}
        </span>
      ),
    },
    { key: 'model', header: 'Modèle', render: (r) => r.modelVersion },
    {
      key: 'period',
      header: 'Période analysée',
      render: (r) =>
        `${r.fromYear} S${String(r.fromWeek).padStart(2, '0')} – ${r.toYear} S${String(r.toWeek).padStart(2, '0')}`,
    },
    {
      key: 'status',
      header: 'Statut',
      render: (r) => <StatusBadge status={r.status} kind="analysis" />,
    },
    {
      key: 'progress',
      header: 'Progression',
      align: 'right',
      render: (r) => `${r.progress} %`,
    },
    {
      key: 'created',
      header: 'Créée le',
      render: (r) => formatDateTime(r.createdAt),
    },
  ]

  const alertStats = alertStatsQuery.data
  const openAlertsValue = alertStatsQuery.isLoading
    ? '…'
    : alertStats
      ? formatInt(alertStats.open)
      : '—'

  const openAlertsSublabel = alertStats
    ? `Total exécution : ${formatInt(alertStats.total)} (${formatHectares(alertStats.total)}) · Conf. ${formatInt(alertStats.confirmed)} · Rej. ${formatInt(alertStats.rejected)} · Indét. ${formatInt(alertStats.indeterminate)}`
    : selectedRun
      ? `Exécution ${shortId(selectedRun.id)} — agrégation indisponible`
      : 'Aucune analyse sélectionnée'

  return (
    <div className="space-y-6">
      <PageHeader
        title="Tableau de bord"
        description={`Synthèse agrégée de la zone ${selectedArea?.name ?? selectedAreaId}.`}
        actions={
          <>
            <Button variant="outline" size="sm" asChild>
              <Link to="/map">
                Ouvrir la cartographie
                <ArrowRight className="h-3.5 w-3.5" />
              </Link>
            </Button>
            <Button size="sm" asChild>
              <Link to="/alerts">
                Consulter les alertes
                <ArrowRight className="h-3.5 w-3.5" />
              </Link>
            </Button>
          </>
        }
      />

      {/* Explicit context selectors so every figure is tied to a real dataset & analysis run */}
      <div className="grid gap-4 rounded-xl border border-[#E2E7DE] bg-white p-4 md:grid-cols-2">
        <div className="space-y-1">
          <label
            htmlFor="dashboard-dataset"
            className="text-xs font-medium text-[#203D2B]"
          >
            Jeu de données de référence
          </label>
          <DatasetSelector
            id="dashboard-dataset"
            datasets={datasets}
            statsMap={datasetStatsMap}
            value={selectedDatasetId}
            onChange={setSelectedDatasetId}
          />
        </div>
        <div className="space-y-1">
          <label
            htmlFor="dashboard-analysis"
            className="text-xs font-medium text-[#203D2B]"
          >
            Exécution d’analyse suivie
          </label>
          <AnalysisSelector
            id="dashboard-analysis"
            runs={runs}
            value={selectedRunId}
            onChange={setSelectedRunId}
          />
        </div>
      </div>

      {statsQuery.error ? (
        <ErrorState
          error={statsQuery.error}
          onRetry={() => void statsQuery.refetch()}
        />
      ) : null}

      {alertStatsQuery.error ? (
        <ErrorState
          error={alertStatsQuery.error}
          title="Impossible de charger les statistiques agrégées des alertes"
          onRetry={() => void alertStatsQuery.refetch()}
        />
      ) : null}

      <div className="grid gap-4 sm:grid-cols-2 lg:grid-cols-4">
        <StatCard
          label="Pixels surveillés"
          value={statsQuery.data ? formatInt(statsQuery.data.pixels) : '—'}
          sublabel={
            statsQuery.data
              ? `Période ${statsQuery.data.fromYear}–${statsQuery.data.toYear} (${formatInt(statsQuery.data.weatherDays)} j. météo)`
              : 'Sélectionnez un jeu READY'
          }
        />
        <StatCard
          label="Observations valides"
          value={
            statsQuery.data ? formatInt(statsQuery.data.validObservations) : '—'
          }
          sublabel={
            statsQuery.data
              ? `Taux valide : ${formatPercent(statsQuery.data.validRatePercent)} · Couverture : ${formatPercent(statsQuery.data.coverageRatePercent)}`
              : 'Données agrégées indisponibles'
          }
          accent="olive"
        />
        <StatCard
          label="Statut de l’analyse"
          value={
            selectedRun
              ? `${selectedRun.modelVersion} · ${ANALYSIS_STATUS_LABELS[selectedRun.status]}`
              : '—'
          }
          sublabel={
            selectedRun
              ? `${selectedRun.fromYear} S${String(selectedRun.fromWeek).padStart(2, '0')} – ${selectedRun.toYear} S${String(selectedRun.toWeek).padStart(2, '0')} · ${selectedRun.progress} %`
              : 'Aucune analyse sur cette zone'
          }
        />
        <StatCard
          label="Alertes prioritaires à examiner"
          value={openAlertsValue}
          sublabel={openAlertsSublabel}
          accent="red"
        />
      </div>

      <div className="grid gap-6 lg:grid-cols-12">
        <Card className="lg:col-span-5">
          <CardHeader>
            <div>
              <CardTitle>Tendance annuelle NDVI moyen</CardTitle>
              <CardDescription>
                Calculé exclusivement sur les observations valides —{' '}
                {selectedDatasetPresentation?.title ?? 'aucun jeu sélectionné'}.
              </CardDescription>
            </div>
          </CardHeader>
          <CardContent>
            {statsQuery.isLoading ? (
              <LoadingSkeleton rows={4} />
            ) : (
              <TimeSeriesChart data={ndviTrendData} height={240} />
            )}
          </CardContent>
        </Card>

        <Card className="lg:col-span-7">
          <CardHeader>
            <div>
              <CardTitle>Analyses récentes</CardTitle>
              <CardDescription>
                Cliquez sur une exécution pour actualiser les statistiques d’analyse et d’alertes
                de la zone {selectedArea?.name ?? ''}.
              </CardDescription>
            </div>
            <Button variant="ghost" size="sm" asChild>
              <Link to="/analyses">Tout voir</Link>
            </Button>
          </CardHeader>
          <CardContent className="p-0">
            {analysesQuery.isLoading ? (
              <div className="p-5">
                <LoadingSkeleton rows={4} />
              </div>
            ) : analysesQuery.error ? (
              <div className="p-5">
                <ErrorState
                  error={analysesQuery.error}
                  onRetry={() => void analysesQuery.refetch()}
                />
              </div>
            ) : (
              <DataTable
                columns={recentRunColumns}
                rows={runs.slice(0, 6)}
                getRowKey={(r) => r.id}
                selectedKey={selectedRunId}
                onRowClick={(r) => setSelectedRunId(r.id)}
                emptyMessage="Aucune exécution d’analyse pour cette zone."
              />
            )}
          </CardContent>
        </Card>
      </div>
    </div>
  )
}
