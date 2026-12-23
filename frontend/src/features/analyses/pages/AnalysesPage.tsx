import * as React from 'react'
import { Link } from 'react-router-dom'
import { useMutation, useQueryClient } from '@tanstack/react-query'
import { useForm } from 'react-hook-form'
import { zodResolver } from '@hookform/resolvers/zod'
import { BarChart3, Download, Map as MapIcon, Play } from 'lucide-react'
import { useAuth } from '@/features/auth/providers/AuthProvider'
import { useWorkspace } from '@/app/providers/WorkspaceContext'
import {
  useDatasets,
  useDatasetStatsMap,
} from '@/features/datasets/hooks/useDatasets'
import { buildDatasetPresentation } from '@/features/datasets/lib/datasetPresentation'
import {
  createAnalysis,
  exportAnalysisCsv,
} from '@/features/analyses/api/analysesApi'
import {
  useAnalyses,
  useAnalysisDetail,
  useModels,
} from '@/features/analyses/hooks/useAnalyses'
import {
  createAnalysisSchema,
  type CreateAnalysisFormValues,
} from '@/features/analyses/schemas/createAnalysisSchema'
import { DataTable, type ColumnDef } from '@/shared/components/DataTable'
import {
  EmptyState,
  ErrorState,
  LoadingSkeleton,
  PageHeader,
} from '@/shared/components/Feedback'
import { StatusBadge } from '@/shared/components/StatusBadge'
import { Button } from '@/shared/components/ui/Button'
import {
  Card,
  CardContent,
  CardDescription,
  CardHeader,
  CardTitle,
} from '@/shared/components/ui/Card'
import { FormField, Input, Select } from '@/shared/components/ui/FormControls'
import { normalizeApiError } from '@/shared/api/errors'
import { formatDateTime, formatInt, shortId } from '@/shared/lib/format'
import type { AnalysisRun } from '@/shared/types/domain'

function makeIdempotencyKey(): string {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
    return crypto.randomUUID()
  }
  return `ana-${Date.now()}-${Math.random().toString(16).slice(2, 10)}`
}

export function AnalysesPage() {
  const { hasRole } = useAuth()
  const { selectedAreaId, selectedArea } = useWorkspace()
  const queryClient = useQueryClient()
  const isAgronome = hasRole('AGRONOME')

  const [page, setPage] = React.useState(0)
  const [selectedRunId, setSelectedRunId] = React.useState<string | null>(null)
  const [exportError, setExportError] = React.useState<string | null>(null)
  const [exportingId, setExportingId] = React.useState<string | null>(null)

  const datasetsQuery = useDatasets(selectedAreaId)
  const modelsQuery = useModels()
  const analysesQuery = useAnalyses(selectedAreaId, page, 15)
  const selectedRunQuery = useAnalysisDetail(selectedRunId)

  const readyDatasets = React.useMemo(
    () => (datasetsQuery.data ?? []).filter((d) => d.status === 'READY'),
    [datasetsQuery.data],
  )
  const datasetStatsMap = useDatasetStatsMap(readyDatasets)
  const datasetById = React.useMemo(() => {
    const map = new Map<string, (typeof readyDatasets)[number]>()
    for (const ds of datasetsQuery.data ?? []) {
      map.set(ds.id, ds)
    }
    return map
  }, [datasetsQuery.data])
  const models = modelsQuery.data ?? []
  const runs = analysesQuery.data?.content ?? []

  // Preserve the same Idempotency-Key across deliberate retries of identical parameters.
  const idempotencyRef = React.useRef<{ signature: string; key: string } | null>(null)

  const form = useForm<CreateAnalysisFormValues>({
    resolver: zodResolver(createAnalysisSchema),
    defaultValues: {
      datasetVersion: '',
      modelVersion: '',
      fromYear: 2024,
      fromWeek: 6,
      toYear: 2024,
      toWeek: 52,
    },
  })

  React.useEffect(() => {
    if (readyDatasets.length > 0 && !form.getValues('datasetVersion')) {
      form.setValue('datasetVersion', readyDatasets[0].id)
    }
  }, [readyDatasets, form])

  React.useEffect(() => {
    if (models.length > 0 && !form.getValues('modelVersion')) {
      form.setValue('modelVersion', models[0].modelVersion)
    }
  }, [models, form])

  const createMutation = useMutation({
    mutationFn: ({
      values,
      idempotencyKey,
    }: {
      values: CreateAnalysisFormValues
      idempotencyKey: string
    }) =>
      createAnalysis(
        {
          areaId: selectedAreaId,
          datasetVersion: values.datasetVersion,
          modelVersion: values.modelVersion,
          fromYear: values.fromYear,
          fromWeek: values.fromWeek,
          toYear: values.toYear,
          toWeek: values.toWeek,
        },
        idempotencyKey,
      ),
    onSuccess: (created) => {
      idempotencyRef.current = null
      setSelectedRunId(created.id)
      void queryClient.invalidateQueries({ queryKey: ['analyses', selectedAreaId] })
    },
  })

  function onSubmit(values: CreateAnalysisFormValues) {
    const signature = JSON.stringify({ areaId: selectedAreaId, ...values })
    if (!idempotencyRef.current || idempotencyRef.current.signature !== signature) {
      idempotencyRef.current = { signature, key: makeIdempotencyKey() }
    }
    createMutation.mutate({
      values,
      idempotencyKey: idempotencyRef.current.key,
    })
  }

  async function handleExport(runId: string) {
    setExportError(null)
    setExportingId(runId)
    try {
      await exportAnalysisCsv(runId)
    } catch (err) {
      setExportError(normalizeApiError(err).message)
    } finally {
      setExportingId(null)
    }
  }

  if (!selectedAreaId) {
    return (
      <EmptyState
        title="Aucune zone d’étude autorisée"
        description="Vous devez disposer d’une autorisation de zone pour consulter ou lancer des analyses."
      />
    )
  }

  const columns: ColumnDef<AnalysisRun>[] = [
    {
      key: 'id',
      header: 'Exécution',
      render: (r) => (
        <span className="font-mono text-xs text-[#203D2B]" title={r.id}>
          {shortId(r.id)}
        </span>
      ),
    },
    { key: 'model', header: 'Modèle', render: (r) => r.modelVersion },
    {
      key: 'dataset',
      header: 'Jeu de données',
      render: (r) => {
        const ds = datasetById.get(r.datasetVersion)
        if (!ds) {
          return (
            <span className="font-mono text-xs" title={r.datasetVersion}>
              {shortId(r.datasetVersion)}
            </span>
          )
        }
        const pres = buildDatasetPresentation(ds, datasetStatsMap[ds.id])
        return (
          <div title={r.datasetVersion}>
            <div className="text-xs font-medium text-[#203D2B]">{pres.title}</div>
            <div className="font-mono text-[11px] text-[#526156]">
              {shortId(r.datasetVersion)}
            </div>
          </div>
        )
      },
    },
    {
      key: 'period',
      header: 'Période',
      render: (r) => `${r.fromYear} S${r.fromWeek} – ${r.toYear} S${r.toWeek}`,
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
      render: (r) => (
        <div className="flex items-center justify-end gap-2">
          <div className="h-1.5 w-16 overflow-hidden rounded-full bg-[#E6EDE4]">
            <div
              className="h-full bg-[#426B45]"
              style={{ width: `${Math.min(100, Math.max(0, r.progress))}%` }}
            />
          </div>
          <span className="w-10 text-right text-xs tabular-nums">{r.progress} %</span>
        </div>
      ),
    },
    {
      key: 'actions',
      header: 'Résultats',
      align: 'right',
      render: (r) => {
        const completed = r.status === 'COMPLETED'
        return (
          <div
            className="flex items-center justify-end gap-1.5"
            onClick={(e) => e.stopPropagation()}
          >
            {completed ? (
              <>
                <Button size="sm" variant="outline" asChild>
                  <Link to="/map">
                    <MapIcon className="h-3.5 w-3.5" />
                    Carte
                  </Link>
                </Button>
                <Button size="sm" variant="outline" asChild>
                  <Link to="/models">
                    <BarChart3 className="h-3.5 w-3.5" />
                    Métriques
                  </Link>
                </Button>
                <Button
                  size="sm"
                  variant="outline"
                  disabled={exportingId === r.id}
                  onClick={() => void handleExport(r.id)}
                >
                  <Download className="h-3.5 w-3.5" />
                  CSV
                </Button>
              </>
            ) : (
              <span className="text-xs text-[#526156]">Disponible après achèvement</span>
            )}
          </div>
        )
      },
    },
  ]

  const detailRun =
    selectedRunQuery.data ?? runs.find((r) => r.id === selectedRunId) ?? null

  return (
    <div className="space-y-6">
      <PageHeader
        title="Analyses"
        description={`Orchestration et suivi des exécutions scientifiques pour la zone ${selectedArea?.name ?? selectedAreaId}.`}
      />

      {isAgronome ? (
        <Card>
          <CardHeader>
            <div>
              <CardTitle>Lancer une nouvelle analyse</CardTitle>
              <CardDescription>
                Soumission idempotente (en-tête Idempotency-Key). Nécessite un jeu READY
                compatible avec le modèle choisi.
              </CardDescription>
            </div>
          </CardHeader>
          <CardContent>
            {modelsQuery.error ? (
              <ErrorState
                error={modelsQuery.error}
                title="Registre de modèles temporairement indisponible"
                onRetry={() => void modelsQuery.refetch()}
              />
            ) : (
              <form
                onSubmit={form.handleSubmit(onSubmit)}
                className="grid gap-4 md:grid-cols-12"
                noValidate
              >
                <div className="md:col-span-5">
                  <FormField
                    label="Jeu de données READY"
                    htmlFor="ana-dataset"
                    error={form.formState.errors.datasetVersion?.message}
                  >
                    <Select id="ana-dataset" {...form.register('datasetVersion')}>
                      <option value="">Sélectionner un jeu READY…</option>
                      {readyDatasets.map((d) => (
                        <option key={d.id} value={d.id}>
                          {buildDatasetPresentation(d, datasetStatsMap[d.id]).selectorLabel}
                        </option>
                      ))}
                    </Select>
                  </FormField>
                </div>

                <div className="md:col-span-3">
                  <FormField
                    label="Version de modèle"
                    htmlFor="ana-model"
                    error={form.formState.errors.modelVersion?.message}
                  >
                    <Select id="ana-model" {...form.register('modelVersion')}>
                      <option value="">Sélectionner un modèle…</option>
                      {models.map((m) => (
                        <option key={m.modelVersion} value={m.modelVersion}>
                          {m.modelVersion}
                          {m.requiresWeather ? ' (météo requise)' : ''}
                        </option>
                      ))}
                    </Select>
                  </FormField>
                </div>

                <div className="md:col-span-1">
                  <FormField
                    label="Année déb."
                    htmlFor="ana-from-year"
                    error={form.formState.errors.fromYear?.message}
                  >
                    <Input
                      id="ana-from-year"
                      type="number"
                      {...form.register('fromYear', { valueAsNumber: true })}
                    />
                  </FormField>
                </div>

                <div className="md:col-span-1">
                  <FormField
                    label="Sem. déb."
                    htmlFor="ana-from-week"
                    error={form.formState.errors.fromWeek?.message}
                  >
                    <Input
                      id="ana-from-week"
                      type="number"
                      min={1}
                      max={52}
                      {...form.register('fromWeek', { valueAsNumber: true })}
                    />
                  </FormField>
                </div>

                <div className="md:col-span-1">
                  <FormField
                    label="Année fin"
                    htmlFor="ana-to-year"
                    error={form.formState.errors.toYear?.message}
                  >
                    <Input id="ana-to-year" type="number" {...form.register('toYear', { valueAsNumber: true })} />
                  </FormField>
                </div>

                <div className="md:col-span-1">
                  <FormField
                    label="Sem. fin"
                    htmlFor="ana-to-week"
                    error={form.formState.errors.toWeek?.message}
                  >
                    <Input
                      id="ana-to-week"
                      type="number"
                      min={1}
                      max={52}
                      {...form.register('toWeek', { valueAsNumber: true })}
                    />
                  </FormField>
                </div>

                <div className="flex flex-wrap items-center justify-between gap-3 md:col-span-12">
                  <div className="text-xs text-[#526156]">
                    Calendrier non-ISO (52 semaines / an). La progression est rapportée
                    directement par le service d’analyse.
                  </div>
                  <Button
                    type="submit"
                    disabled={createMutation.isPending || models.length === 0}
                  >
                    <Play className="h-4 w-4" />
                    {createMutation.isPending ? 'Soumission…' : 'Lancer l’analyse'}
                  </Button>
                </div>

                {createMutation.error ? (
                  <div className="md:col-span-12">
                    <ErrorState
                      error={createMutation.error}
                      title="Impossible de créer l’analyse"
                    />
                  </div>
                ) : null}
              </form>
            )}
          </CardContent>
        </Card>
      ) : null}

      {exportError ? (
        <div role="alert" className="rounded-lg border border-red-200 bg-red-50 p-3 text-xs text-red-900">
          {exportError}
        </div>
      ) : null}

      <div className="space-y-3">
        <h2 className="text-sm font-semibold text-[#203D2B]">Historique des analyses</h2>
        {analysesQuery.isLoading ? (
          <LoadingSkeleton rows={4} />
        ) : analysesQuery.error ? (
          <ErrorState
            error={analysesQuery.error}
            onRetry={() => void analysesQuery.refetch()}
          />
        ) : (
          <>
            <DataTable
              columns={columns}
              rows={runs}
              getRowKey={(r) => r.id}
              selectedKey={selectedRunId}
              onRowClick={(r) => setSelectedRunId(r.id)}
              emptyMessage="Aucune exécution d’analyse enregistrée pour cette zone."
            />
            {analysesQuery.data && analysesQuery.data.totalPages > 1 ? (
              <div className="flex items-center justify-between text-xs text-[#526156]">
                <span>
                  Page {analysesQuery.data.page + 1} / {analysesQuery.data.totalPages} (
                  {formatInt(analysesQuery.data.totalElements)} exécution(s))
                </span>
                <div className="flex gap-2">
                  <Button
                    type="button"
                    size="sm"
                    variant="outline"
                    disabled={page === 0}
                    onClick={() => setPage((p) => Math.max(0, p - 1))}
                  >
                    Précédent
                  </Button>
                  <Button
                    type="button"
                    size="sm"
                    variant="outline"
                    disabled={page + 1 >= analysesQuery.data.totalPages}
                    onClick={() => setPage((p) => p + 1)}
                  >
                    Suivant
                  </Button>
                </div>
              </div>
            ) : null}
          </>
        )}
      </div>

      {detailRun ? (
        <Card>
          <CardHeader>
            <div>
              <CardTitle>Détails de l’exécution {shortId(detailRun.id)}</CardTitle>
              <CardDescription className="font-mono text-xs">
                ID : {detailRun.id} · Manifest SHA-256 : {shortId(detailRun.manifestChecksum)}
              </CardDescription>
            </div>
            <StatusBadge status={detailRun.status} kind="analysis" />
          </CardHeader>
          <CardContent className="grid gap-3 text-xs sm:grid-cols-2 lg:grid-cols-4">
            <div>
              <div className="text-[#526156]">Créée le</div>
              <div className="mt-0.5 font-medium">{formatDateTime(detailRun.createdAt)}</div>
            </div>
            <div>
              <div className="text-[#526156]">Démarrée le</div>
              <div className="mt-0.5 font-medium">{formatDateTime(detailRun.startedAt)}</div>
            </div>
            <div>
              <div className="text-[#526156]">Terminée le</div>
              <div className="mt-0.5 font-medium">
                {formatDateTime(detailRun.completedAt)}
              </div>
            </div>
            <div>
              <div className="text-[#526156]">Progression rapportée</div>
              <div className="mt-0.5 font-medium tabular-nums">{detailRun.progress} %</div>
            </div>
            {detailRun.errorMessage ? (
              <div className="rounded-lg border border-red-200 bg-red-50 p-3 text-red-900 sm:col-span-2 lg:col-span-4">
                <span className="font-semibold">{detailRun.errorCode ?? 'ERREUR'} : </span>
                {detailRun.errorMessage}
              </div>
            ) : null}
          </CardContent>
        </Card>
      ) : null}
    </div>
  )
}
