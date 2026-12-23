import * as React from 'react'
import { useMutation, useQueryClient } from '@tanstack/react-query'
import { CloudRain, Upload } from 'lucide-react'
import { useAuth } from '@/features/auth/providers/AuthProvider'
import { useWorkspace } from '@/app/providers/WorkspaceContext'
import {
  submitObservationImport,
  submitWeatherImport,
} from '@/features/datasets/api/datasetsApi'
import {
  useDatasets,
  useDatasetStatistics,
  useDatasetStatsMap,
  useImportJobPolling,
} from '@/features/datasets/hooks/useDatasets'
import { buildDatasetPresentation } from '@/features/datasets/lib/datasetPresentation'
import { DataTable, type ColumnDef } from '@/shared/components/DataTable'
import {
  EmptyState,
  ErrorState,
  LoadingSkeleton,
  PageHeader,
  StatCard,
} from '@/shared/components/Feedback'
import { Badge, StatusBadge } from '@/shared/components/StatusBadge'
import { Button } from '@/shared/components/ui/Button'
import {
  Card,
  CardContent,
  CardDescription,
  CardHeader,
  CardTitle,
} from '@/shared/components/ui/Card'
import { FormField, Input } from '@/shared/components/ui/FormControls'
import { normalizeApiError } from '@/shared/api/errors'
import {
  formatDecimal,
  formatInt,
  formatPercent,
  shortId,
} from '@/shared/lib/format'
import type { DatasetSummary, YearStatistics } from '@/shared/types/domain'

const MAX_UPLOAD_BYTES = 250 * 1024 * 1024 // Matches Observation Service 250 MB limit

export function DatasetsPage() {
  const { hasRole } = useAuth()
  const { selectedAreaId, selectedArea } = useWorkspace()
  const queryClient = useQueryClient()
  const isAgronome = hasRole('AGRONOME')

  const datasetsQuery = useDatasets(selectedAreaId)
  const datasets = datasetsQuery.data ?? []
  const datasetStatsMap = useDatasetStatsMap(datasets)

  const [selectedDatasetId, setSelectedDatasetId] = React.useState<string>('')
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

  const selectedDataset = datasets.find((d) => d.id === selectedDatasetId) ?? null
  const statsQuery = useDatasetStatistics(
    selectedDatasetId,
    selectedDataset?.status === 'READY',
  )

  // Observation ZIP/CSV import state (explicit user action only)
  const [obsFile, setObsFile] = React.useState<File | null>(null)
  const [obsValidationError, setObsValidationError] = React.useState<string | null>(null)
  const [obsUploadProgress, setObsUploadProgress] = React.useState<number>(0)
  const [activeImportId, setActiveImportId] = React.useState<string | null>(null)

  const importJobQuery = useImportJobPolling(activeImportId)

  React.useEffect(() => {
    const status = importJobQuery.data?.status
    if (status === 'READY' || status === 'COMPLETED' || status === 'SUCCEEDED') {
      void queryClient.invalidateQueries({ queryKey: ['datasets', selectedAreaId] })
    }
  }, [importJobQuery.data?.status, queryClient, selectedAreaId])

  const obsImportMutation = useMutation({
    mutationFn: ({ areaId, file }: { areaId: string; file: File }) =>
      submitObservationImport(areaId, file, setObsUploadProgress),
    onSuccess: (job) => {
      setActiveImportId(job.id)
      setObsFile(null)
      void queryClient.invalidateQueries({ queryKey: ['datasets', selectedAreaId] })
    },
  })

  // Weather CSV import state
  const [weatherFile, setWeatherFile] = React.useState<File | null>(null)
  const [weatherSource, setWeatherSource] = React.useState<string>('Open-Meteo ERA5')
  const [weatherValidationError, setWeatherValidationError] = React.useState<string | null>(null)
  const [weatherUploadProgress, setWeatherUploadProgress] = React.useState<number>(0)

  const weatherImportMutation = useMutation({
    mutationFn: ({
      baseDatasetId,
      file,
      source,
    }: {
      baseDatasetId: string
      file: File
      source: string
    }) => submitWeatherImport(baseDatasetId, file, source, setWeatherUploadProgress),
    onSuccess: (res) => {
      setWeatherFile(null)
      void queryClient.invalidateQueries({ queryKey: ['datasets', selectedAreaId] })
      setSelectedDatasetId(res.datasetVersion)
    },
  })

  function handleObsFileChange(file: File | null) {
    setObsValidationError(null)
    setObsUploadProgress(0)
    if (!file) {
      setObsFile(null)
      return
    }
    const lower = file.name.toLowerCase()
    if (!lower.endsWith('.zip') && !lower.endsWith('.csv')) {
      setObsValidationError('Formats acceptés uniquement : archive .zip ou fichier .csv.')
      setObsFile(null)
      return
    }
    if (file.size > MAX_UPLOAD_BYTES) {
      setObsValidationError('Le fichier dépasse la limite maximale de 250 Mo.')
      setObsFile(null)
      return
    }
    setObsFile(file)
  }

  function handleWeatherFileChange(file: File | null) {
    setWeatherValidationError(null)
    setWeatherUploadProgress(0)
    if (!file) {
      setWeatherFile(null)
      return
    }
    if (!file.name.toLowerCase().endsWith('.csv')) {
      setWeatherValidationError('Seuls les fichiers CSV météo quotidiens (.csv) sont acceptés.')
      setWeatherFile(null)
      return
    }
    if (file.size > MAX_UPLOAD_BYTES) {
      setWeatherValidationError('Le fichier dépasse la limite maximale de 250 Mo.')
      setWeatherFile(null)
      return
    }
    setWeatherFile(file)
  }

  if (!selectedAreaId) {
    return (
      <EmptyState
        title="Aucune zone d’étude autorisée"
        description="Aucun jeu de données ne peut être consulté tant qu’une zone d’étude ne vous a pas été attribuée par un administrateur."
      />
    )
  }

  const datasetColumns: ColumnDef<DatasetSummary>[] = [
    {
      key: 'label',
      header: 'Jeu de données',
      render: (ds) => {
        const pres = buildDatasetPresentation(ds, datasetStatsMap[ds.id])
        return (
          <div className="space-y-0.5">
            <div className="flex flex-wrap items-center gap-2">
              <span className="font-medium text-[#203D2B]">{pres.title}</span>
              <Badge tone={pres.badgeTone}>{pres.kindLabel}</Badge>
            </div>
            <div className="font-mono text-[11px] text-[#526156]" title={ds.id}>
              Réf. {shortId(ds.id)}
            </div>
          </div>
        )
      },
    },
    {
      key: 'status',
      header: 'Statut',
      render: (ds) => <StatusBadge status={ds.status} kind="dataset" />,
    },
    {
      key: 'pixels',
      header: 'Pixels',
      align: 'right',
      render: (ds) => formatInt(ds.pixels),
    },
    {
      key: 'rows',
      header: 'Observations',
      align: 'right',
      render: (ds) => formatInt(ds.rows),
    },
    {
      key: 'validRows',
      header: 'Valides',
      align: 'right',
      render: (ds) => formatInt(ds.validRows),
    },
    {
      key: 'weather',
      header: 'Jours météo',
      align: 'right',
      render: (ds) => {
        const st = datasetStatsMap[ds.id]
        return st ? formatInt(st.weatherDays) : '—'
      },
    },
  ]

  const yearlyColumns: ColumnDef<YearStatistics>[] = [
    { key: 'year', header: 'Année', render: (y) => y.year },
    {
      key: 'expected',
      header: 'Attendues',
      align: 'right',
      render: (y) => formatInt(y.expectedObservations),
    },
    {
      key: 'present',
      header: 'Présentes',
      align: 'right',
      render: (y) => formatInt(y.observations),
    },
    {
      key: 'valid',
      header: 'Valides',
      align: 'right',
      render: (y) => formatInt(y.validObservations),
    },
    {
      key: 'invalid',
      header: 'Invalides',
      align: 'right',
      render: (y) => formatInt(y.invalidObservations),
    },
    {
      key: 'missing',
      header: 'Manquantes',
      align: 'right',
      render: (y) => formatInt(y.missingObservations),
    },
    {
      key: 'rate',
      header: 'Taux valide',
      align: 'right',
      render: (y) => formatPercent(y.validRatePercent),
    },
    {
      key: 'ndvi',
      header: 'NDVI moyen (valides)',
      align: 'right',
      render: (y) => formatDecimal(y.meanNdvi, 4),
    },
  ]

  return (
    <div className="space-y-6">
      <PageHeader
        title="Jeux de données"
        description={`Versions satellitaires Sentinel-2 et couverture météorologique pour la zone ${selectedArea?.name ?? selectedAreaId}.`}
      />

      {datasetsQuery.isLoading ? (
        <LoadingSkeleton rows={4} />
      ) : datasetsQuery.error ? (
        <ErrorState
          error={datasetsQuery.error}
          onRetry={() => void datasetsQuery.refetch()}
        />
      ) : (
        <DataTable
          columns={datasetColumns}
          rows={datasets}
          getRowKey={(d) => d.id}
          selectedKey={selectedDatasetId}
          onRowClick={(d) => setSelectedDatasetId(d.id)}
          emptyMessage="Aucun jeu de données disponible pour cette zone d’étude."
        />
      )}

      {selectedDataset ? (
        <Card>
          <CardHeader>
            <div>
              <CardTitle>
                {
                  buildDatasetPresentation(
                    selectedDataset,
                    statsQuery.data ?? datasetStatsMap[selectedDataset.id],
                  ).title
                }
              </CardTitle>
              <CardDescription className="mt-1 space-y-0.5 font-mono text-[11px]">
                <div>Identifiant : {selectedDataset.id}</div>
                {selectedDataset.sha256 ? (
                  <div className="break-all">SHA-256 : {selectedDataset.sha256}</div>
                ) : null}
              </CardDescription>
            </div>
            <StatusBadge status={selectedDataset.status} kind="dataset" />
          </CardHeader>
          <CardContent className="space-y-5">
            {selectedDataset.status !== 'READY' ? (
              <p className="text-sm text-[#526156]">
                Les statistiques détaillées ne sont exposées que pour les versions au statut
                READY.
              </p>
            ) : statsQuery.isLoading ? (
              <LoadingSkeleton rows={3} />
            ) : statsQuery.error ? (
              <ErrorState
                error={statsQuery.error}
                onRetry={() => void statsQuery.refetch()}
              />
            ) : statsQuery.data ? (
              <>
                <div className="grid gap-4 sm:grid-cols-2 lg:grid-cols-5">
                  <StatCard
                    label="Pixels distincts"
                    value={formatInt(statsQuery.data.pixels)}
                    sublabel={`${statsQuery.data.fromYear} – ${statsQuery.data.toYear}`}
                  />
                  <StatCard
                    label="Observations présentes"
                    value={formatInt(statsQuery.data.observations)}
                    sublabel={`Couverture ${formatPercent(statsQuery.data.coverageRatePercent)}`}
                  />
                  <StatCard
                    label="Observations valides"
                    value={formatInt(statsQuery.data.validObservations)}
                    sublabel={`Taux valide ${formatPercent(statsQuery.data.validRatePercent)}`}
                    accent="olive"
                  />
                  <StatCard
                    label="Invalides / Manquantes"
                    value={`${formatInt(statsQuery.data.invalidObservations)} / ${formatInt(statsQuery.data.missingObservations)}`}
                    sublabel={`Acquisitions : ${formatInt(statsQuery.data.acquisitionLogRows)}`}
                  />
                  <StatCard
                    label="Jours météo enregistrés"
                    value={formatInt(statsQuery.data.weatherDays)}
                    sublabel={
                      statsQuery.data.weatherDays > 0
                        ? 'Enrichi météo (compatible V5)'
                        : 'Aucune météo associée'
                    }
                    accent={statsQuery.data.weatherDays > 0 ? 'olive' : 'amber'}
                  />
                </div>

                <div>
                  <h3 className="mb-2 text-sm font-semibold text-[#203D2B]">
                    Détail annuel (calendrier 52 semaines)
                  </h3>
                  <DataTable
                    columns={yearlyColumns}
                    rows={statsQuery.data.yearly}
                    getRowKey={(y) => String(y.year)}
                  />
                </div>
              </>
            ) : null}
          </CardContent>
        </Card>
      ) : null}

      {isAgronome ? (
        <div className="grid gap-6 lg:grid-cols-2">
          <Card>
            <CardHeader>
              <div>
                <CardTitle>Importer des observations Sentinel-2</CardTitle>
                <CardDescription>
                  Transfert multipart direct (.zip ou .csv, max 250 Mo) sans lecture en mémoire
                  dans le navigateur.
                </CardDescription>
              </div>
              <Upload className="h-4 w-4 text-[#426B45]" />
            </CardHeader>
            <CardContent className="space-y-4">
              <FormField
                label="Archive ZIP ou fichier CSV"
                htmlFor="obs-import-file"
                error={obsValidationError ?? undefined}
                hint={`Zone cible : ${selectedArea?.name ?? selectedAreaId}`}
              >
                <Input
                  id="obs-import-file"
                  type="file"
                  accept=".zip,.csv"
                  onChange={(e) => handleObsFileChange(e.target.files?.[0] ?? null)}
                />
              </FormField>

              {obsImportMutation.isPending ? (
                <div className="space-y-1">
                  <div className="flex justify-between text-xs text-[#526156]">
                    <span>Envoi du fichier…</span>
                    <span className="tabular-nums">{obsUploadProgress} %</span>
                  </div>
                  <div className="h-2 overflow-hidden rounded-full bg-[#E6EDE4]">
                    <div
                      className="h-full bg-[#426B45] transition-all"
                      style={{ width: `${obsUploadProgress}%` }}
                    />
                  </div>
                </div>
              ) : null}

              {obsImportMutation.error ? (
                <ErrorState
                  error={obsImportMutation.error}
                  title="Échec de la soumission de l’import"
                />
              ) : null}

              {importJobQuery.data ? (
                <div className="rounded-lg border border-[#E2E7DE] bg-[#F7F8F5] p-3 text-xs">
                  <div className="flex items-center justify-between">
                    <span className="font-semibold text-[#203D2B]">
                      Tâche d’import {shortId(importJobQuery.data.id)}
                    </span>
                    <StatusBadge status={importJobQuery.data.status} kind="import" />
                  </div>
                  <div className="mt-1 text-[#526156]">
                    Lignes traitées : {formatInt(importJobQuery.data.rows)} · Valides :{' '}
                    {formatInt(importJobQuery.data.validRows)} · Pixels :{' '}
                    {formatInt(importJobQuery.data.pixels)}
                  </div>
                  {importJobQuery.data.errorMessage ? (
                    <div className="mt-1 text-[#DC2626]">
                      {importJobQuery.data.errorMessage}
                    </div>
                  ) : null}
                </div>
              ) : null}

              <Button
                type="button"
                disabled={!obsFile || obsImportMutation.isPending}
                onClick={() => {
                  if (obsFile) {
                    obsImportMutation.mutate({ areaId: selectedAreaId, file: obsFile })
                  }
                }}
              >
                <Upload className="h-4 w-4" />
                {obsImportMutation.isPending ? 'Envoi en cours…' : 'Lancer l’import'}
              </Button>
            </CardContent>
          </Card>

          <Card>
            <CardHeader>
              <div>
                <CardTitle>Enrichir un jeu avec un CSV météo</CardTitle>
                <CardDescription>
                  Crée une nouvelle version immuable enrichie sans modifier la version READY
                  existante.
                </CardDescription>
              </div>
              <CloudRain className="h-4 w-4 text-[#426B45]" />
            </CardHeader>
            <CardContent className="space-y-4">
              <div className="rounded-lg border border-[#E2E7DE] bg-[#F7F8F5] px-3 py-2 text-xs text-[#526156]">
                Version de base sélectionnée :{' '}
                <span className="font-medium text-[#203D2B]">
                  {selectedDataset
                    ? buildDatasetPresentation(
                        selectedDataset,
                        statsQuery.data ?? datasetStatsMap[selectedDataset.id],
                      ).title
                    : 'Aucune'}
                </span>
                {selectedDataset ? (
                  <div className="mt-0.5 font-mono text-[11px] text-[#526156]">
                    {selectedDataset.id}
                  </div>
                ) : null}
              </div>

              <FormField
                label="Source météorologique (optionnel)"
                htmlFor="weather-source"
                hint="Provenance conservée telle quelle (ex. Open-Meteo ERA5)."
              >
                <Input
                  id="weather-source"
                  value={weatherSource}
                  onChange={(e) => setWeatherSource(e.target.value)}
                  placeholder="Open-Meteo ERA5"
                />
              </FormField>

              <FormField
                label="Fichier météo quotidien (.csv)"
                htmlFor="weather-import-file"
                error={weatherValidationError ?? undefined}
              >
                <Input
                  id="weather-import-file"
                  type="file"
                  accept=".csv"
                  onChange={(e) => handleWeatherFileChange(e.target.files?.[0] ?? null)}
                />
              </FormField>

              {weatherImportMutation.isPending ? (
                <div className="space-y-1">
                  <div className="flex justify-between text-xs text-[#526156]">
                    <span>Envoi du fichier météo…</span>
                    <span className="tabular-nums">{weatherUploadProgress} %</span>
                  </div>
                  <div className="h-2 overflow-hidden rounded-full bg-[#E6EDE4]">
                    <div
                      className="h-full bg-[#426B45] transition-all"
                      style={{ width: `${weatherUploadProgress}%` }}
                    />
                  </div>
                </div>
              ) : null}

              {weatherImportMutation.error ? (
                <p className="text-xs text-[#DC2626]" role="alert">
                  {normalizeApiError(weatherImportMutation.error).message}
                </p>
              ) : null}

              {weatherImportMutation.data ? (
                <div className="rounded-lg border border-[#CBDAC8] bg-[#F4F7F3] p-3 text-xs text-[#203D2B]">
                  Nouvelle version prête :{' '}
                  <span className="font-mono font-semibold">
                    {weatherImportMutation.data.datasetVersion}
                  </span>{' '}
                  ({formatInt(weatherImportMutation.data.weatherDays)} jours météo).
                </div>
              ) : null}

              <Button
                type="button"
                disabled={
                  !weatherFile ||
                  !selectedDataset ||
                  selectedDataset.status !== 'READY' ||
                  weatherImportMutation.isPending
                }
                onClick={() => {
                  if (weatherFile && selectedDataset) {
                    weatherImportMutation.mutate({
                      baseDatasetId: selectedDataset.id,
                      file: weatherFile,
                      source: weatherSource,
                    })
                  }
                }}
              >
                <CloudRain className="h-4 w-4" />
                {weatherImportMutation.isPending
                  ? 'Import météo en cours…'
                  : 'Importer la météo'}
              </Button>
            </CardContent>
          </Card>
        </div>
      ) : null}
    </div>
  )
}
