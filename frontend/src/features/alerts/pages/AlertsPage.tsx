import * as React from 'react'
import { useMutation, useQueryClient } from '@tanstack/react-query'
import { useForm } from 'react-hook-form'
import { zodResolver } from '@hookform/resolvers/zod'
import { AlertTriangle, CheckCircle2, Download, History, X } from 'lucide-react'
import { useAuth } from '@/features/auth/providers/AuthProvider'
import { useWorkspace } from '@/app/providers/WorkspaceContext'
import { useAnalyses } from '@/features/analyses/hooks/useAnalyses'
import {
  exportAlertsCsv,
  reviewAlert,
} from '@/features/alerts/api/alertsApi'
import {
  useAlertDetail,
  useAlertsPage,
  useAlertStats,
} from '@/features/alerts/hooks/useAlerts'
import { AnalysisSelector } from '@/shared/components/Selectors'
import {
  buildReviewAlertSchema,
  type ReviewAlertFormValues,
} from '@/features/alerts/schemas/reviewAlertSchema'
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
  FormField,
  Input,
  Select,
  Textarea,
} from '@/shared/components/ui/FormControls'
import { ApiError, normalizeApiError } from '@/shared/api/errors'
import {
  formatCoordinatesLatLon,
  formatDate,
  formatDateTime,
  formatHectares,
  formatInt,
  shortId,
} from '@/shared/lib/format'
import type { AlertDetail, AlertStatus, AlertSummary } from '@/shared/types/domain'

function AlertDetailDrawer({
  alert,
  isAgronome,
  onClose,
  onReviewed,
}: {
  alert: AlertDetail
  isAgronome: boolean
  onClose: () => void
  onReviewed: () => void
}) {
  const [conflictNotice, setConflictNotice] = React.useState<string | null>(null)
  const [successNotice, setSuccessNotice] = React.useState<string | null>(null)

  const schema = React.useMemo(
    () => buildReviewAlertSchema(alert.weekStart),
    [alert.weekStart],
  )

  const form = useForm<ReviewAlertFormValues>({
    resolver: zodResolver(schema),
    defaultValues: {
      verdict: 'CONFIRMED',
      inspectedAt: '',
      comment: '',
      evidenceRef: '',
    },
  })

  const verdict = form.watch('verdict')

  const reviewMutation = useMutation({
    mutationFn: (values: ReviewAlertFormValues) =>
      reviewAlert(alert.id, {
        verdict: values.verdict,
        inspectedAt: values.inspectedAt?.trim() ? values.inspectedAt.trim() : null,
        comment: values.comment.trim(),
        evidenceRef: values.evidenceRef?.trim() ? values.evidenceRef.trim() : null,
        expectedRevision: alert.revision,
      }),
    onSuccess: () => {
      setConflictNotice(null)
      setSuccessNotice('Qualification enregistrée et journalisée avec succès.')
      form.reset({
        verdict: 'CONFIRMED',
        inspectedAt: '',
        comment: '',
        evidenceRef: '',
      })
      onReviewed()
    },
    onError: (err) => {
      setSuccessNotice(null)
      const apiErr = err instanceof ApiError ? err : normalizeApiError(err)
      if (apiErr.status === 409) {
        setConflictNotice(
          'Cette alerte a été modifiée simultanément par un autre utilisateur (conflit de révision HTTP 409). Les données ont été actualisées ; vérifiez la nouvelle révision avant de soumettre à nouveau.',
        )
        onReviewed()
      }
    },
  })

  return (
    <aside
      aria-label="Détails de l’alerte"
      className="flex flex-col rounded-xl border border-[#E2E7DE] bg-white"
    >
      <div className="flex items-start justify-between gap-3 border-b border-[#E2E7DE] px-5 py-4">
        <div>
          <div className="flex flex-wrap items-center gap-2">
            <h2 className="text-base font-semibold text-[#203D2B]">
              Alerte {shortId(alert.id)}
            </h2>
            <StatusBadge status={alert.status} kind="alert" />
            <Badge tone="neutral">Rév. {alert.revision}</Badge>
          </div>
          <p className="mt-1 text-xs text-[#526156]">
            Semaine du {formatDate(alert.weekStart)} · Sévérité : {alert.severity}
          </p>
        </div>
        <button
          type="button"
          onClick={onClose}
          aria-label="Fermer le panneau d’alerte"
          className="rounded-md p-1 text-[#526156] hover:bg-[#F4F7F3]"
        >
          <X className="h-4 w-4" />
        </button>
      </div>

      <div className="space-y-5 p-5 text-xs">
        <div className="grid grid-cols-2 gap-3 rounded-lg bg-[#F7F8F5] p-3">
          <div>
            <div className="text-[#526156]">Pixel</div>
            <div className="mt-0.5 font-mono text-[#1C261F]" title={alert.pixelId}>
              {shortId(alert.pixelId)}
            </div>
          </div>
          <div>
            <div className="text-[#526156]">Exécution d’analyse</div>
            <div className="mt-0.5 font-mono text-[#1C261F]" title={alert.runId}>
              {shortId(alert.runId)}
            </div>
          </div>
          <div>
            <div className="text-[#526156]">Coordonnées WGS84</div>
            <div className="mt-0.5 font-mono tabular-nums text-[#1C261F]">
              {formatCoordinatesLatLon(alert.latitude, alert.longitude)}
            </div>
          </div>
          <div>
            <div className="text-[#526156]">Créée le</div>
            <div className="mt-0.5 text-[#1C261F]">{formatDateTime(alert.createdAt)}</div>
          </div>
        </div>

        {/* Review form — AGRONOME only */}
        {isAgronome ? (
          <form
            onSubmit={form.handleSubmit((v) => reviewMutation.mutate(v))}
            className="space-y-3 rounded-xl border border-[#E2E7DE] p-4"
            noValidate
          >
            <h3 className="text-sm font-semibold text-[#203D2B]">
              Qualifier cette alerte (Agronome)
            </h3>

            {conflictNotice ? (
              <div
                role="alert"
                className="flex items-start gap-2 rounded-lg border border-amber-200 bg-amber-50 p-3 text-amber-900"
              >
                <AlertTriangle className="mt-0.5 h-4 w-4 shrink-0 text-[#D97706]" />
                <span>{conflictNotice}</span>
              </div>
            ) : null}

            {successNotice ? (
              <div className="flex items-center gap-2 rounded-lg border border-[#CBDAC8] bg-[#F4F7F3] p-3 text-[#203D2B]">
                <CheckCircle2 className="h-4 w-4 shrink-0 text-[#426B45]" />
                <span>{successNotice}</span>
              </div>
            ) : null}

            {reviewMutation.error &&
            normalizeApiError(reviewMutation.error).status !== 409 ? (
              <ErrorState
                error={reviewMutation.error}
                title="Qualification refusée"
              />
            ) : null}

            <FormField
              label="Verdict agronomique"
              htmlFor="review-verdict"
              error={form.formState.errors.verdict?.message}
            >
              <Select id="review-verdict" {...form.register('verdict')}>
                <option value="CONFIRMED">Confirmée (inspection terrain requise)</option>
                <option value="REJECTED">Rejetée (faux positif / artefacts)</option>
                <option value="INDETERMINATE">Indéterminée (suivi complémentaire)</option>
              </Select>
            </FormField>

            <FormField
              label={
                verdict === 'CONFIRMED'
                  ? 'Date d’inspection terrain (obligatoire)'
                  : 'Date d’inspection terrain (optionnel)'
              }
              htmlFor="review-inspected-at"
              error={form.formState.errors.inspectedAt?.message}
            >
              <Input
                id="review-inspected-at"
                type="date"
                min={alert.weekStart}
                {...form.register('inspectedAt')}
              />
            </FormField>

            <FormField
              label={
                verdict === 'CONFIRMED'
                  ? 'Référence de preuve terrain (obligatoire)'
                  : 'Référence de preuve terrain (optionnel)'
              }
              htmlFor="review-evidence"
              error={form.formState.errors.evidenceRef?.message}
              hint="Identifiant textuel du compte-rendu ou de la visite (ex. inspection-2024-04-18). Aucun téléversement de fichier n’est exposé par l’API."
            >
              <Input
                id="review-evidence"
                placeholder="ex. rapport-terrain-0418"
                {...form.register('evidenceRef')}
              />
            </FormField>

            <FormField
              label="Commentaire d’expertise"
              htmlFor="review-comment"
              error={form.formState.errors.comment?.message}
            >
              <Textarea
                id="review-comment"
                rows={3}
                placeholder="Observations terrain, contexte hydrique ou motif de qualification…"
                {...form.register('comment')}
              />
            </FormField>

            <div className="flex items-center justify-between pt-1">
              <span className="font-mono text-[11px] text-[#526156]">
                Verrou optimiste : expectedRevision = {alert.revision}
              </span>
              <Button type="submit" size="sm" disabled={reviewMutation.isPending}>
                {reviewMutation.isPending ? 'Enregistrement…' : 'Enregistrer la qualification'}
              </Button>
            </div>
          </form>
        ) : (
          <div className="rounded-lg border border-[#E2E7DE] bg-[#F7F8F5] p-3 text-[#526156]">
            Consultation en lecture seule : seul un utilisateur disposant du rôle{' '}
            <strong>AGRONOME</strong> autorisé sur cette zone peut qualifier une alerte.
          </div>
        )}

        {/* Append-only chronological review history */}
        <div>
          <div className="mb-2 flex items-center gap-1.5 text-sm font-semibold text-[#203D2B]">
            <History className="h-4 w-4 text-[#426B45]" />
            <span>Historique des qualifications ({alert.reviews.length})</span>
          </div>
          {alert.reviews.length === 0 ? (
            <p className="rounded-lg border border-dashed border-[#CBDAC8] px-3 py-4 text-center text-[#526156]">
              Aucune qualification enregistrée pour cette alerte.
            </p>
          ) : (
            <ol className="space-y-2.5">
              {alert.reviews.map((rev) => (
                <li
                  key={rev.id}
                  className="rounded-lg border border-[#E2E7DE] bg-[#F7F8F5]/70 p-3"
                >
                  <div className="flex flex-wrap items-center justify-between gap-2">
                    <StatusBadge status={rev.verdict} kind="alert" />
                    <span className="text-[11px] text-[#526156]">
                      {formatDateTime(rev.createdAt)}
                    </span>
                  </div>
                  <p className="mt-2 leading-relaxed text-[#1C261F]">{rev.comment}</p>
                  <div className="mt-2 flex flex-wrap gap-x-4 gap-y-1 text-[11px] text-[#526156]">
                    <span>Examinateur : {shortId(rev.reviewerId)}</span>
                    {rev.inspectedAt ? (
                      <span>Inspection : {formatDate(rev.inspectedAt)}</span>
                    ) : null}
                    {rev.evidenceRef ? (
                      <span className="font-mono">Réf. : {rev.evidenceRef}</span>
                    ) : null}
                  </div>
                </li>
              ))}
            </ol>
          )}
        </div>
      </div>
    </aside>
  )
}

export function AlertsPage() {
  const { hasRole } = useAuth()
  const { selectedAreaId, selectedArea } = useWorkspace()
  const queryClient = useQueryClient()
  const isAgronome = hasRole('AGRONOME')

  const [runFilter, setRunFilter] = React.useState('')
  const [statusFilter, setStatusFilter] = React.useState<AlertStatus | ''>('')
  const [fromDate, setFromDate] = React.useState('')
  const [toDate, setToDate] = React.useState('')
  const [cursorStack, setCursorStack] = React.useState<Array<string | null>>([null])
  const [selectedAlertId, setSelectedAlertId] = React.useState<string | null>(null)
  const [exporting, setExporting] = React.useState(false)
  const [exportError, setExportError] = React.useState<string | null>(null)

  const analysesQuery = useAnalyses(selectedAreaId, 0, 20)
  const runs = analysesQuery.data?.content ?? []

  const currentCursor = cursorStack[cursorStack.length - 1] ?? null

  // Reset run filter when study area changes
  React.useEffect(() => {
    setRunFilter('')
  }, [selectedAreaId])

  // Reset pagination whenever filters or area change
  React.useEffect(() => {
    setCursorStack([null])
    setSelectedAlertId(null)
  }, [selectedAreaId, runFilter, statusFilter, fromDate, toDate])

  const alertsQuery = useAlertsPage({
    areaId: selectedAreaId,
    runId: runFilter || undefined,
    status: statusFilter,
    from: fromDate || undefined,
    to: toDate || undefined,
    cursor: currentCursor,
    limit: 50,
  })

  const alertStatsQuery = useAlertStats(
    {
      areaId: selectedAreaId,
      runId: runFilter || undefined,
      from: fromDate || undefined,
      to: toDate || undefined,
    },
    Boolean(selectedAreaId),
  )

  const detailQuery = useAlertDetail(selectedAlertId)

  async function handleExport() {
    if (!selectedAreaId) return
    setExportError(null)
    setExporting(true)
    try {
      await exportAlertsCsv({
        areaId: selectedAreaId,
        runId: runFilter || undefined,
        status: statusFilter,
        from: fromDate || undefined,
        to: toDate || undefined,
      })
    } catch (err) {
      setExportError(normalizeApiError(err).message)
    } finally {
      setExporting(false)
    }
  }

  if (!selectedAreaId) {
    return (
      <EmptyState
        title="Aucune zone d’étude autorisée"
        description="Vous devez disposer d’un accès à une zone d’étude pour consulter les alertes prioritaires."
      />
    )
  }

  const columns: ColumnDef<AlertSummary>[] = [
    {
      key: 'weekStart',
      header: 'Semaine',
      render: (a) => <span className="tabular-nums">{formatDate(a.weekStart)}</span>,
    },
    {
      key: 'pixel',
      header: 'Pixel',
      render: (a) => (
        <span className="font-mono text-xs text-[#203D2B]" title={a.pixelId}>
          {shortId(a.pixelId)}
        </span>
      ),
    },
    {
      key: 'coords',
      header: 'Coordonnées WGS84',
      render: (a) => (
        <span className="font-mono text-xs tabular-nums text-[#526156]">
          {formatCoordinatesLatLon(a.latitude, a.longitude)}
        </span>
      ),
    },
    {
      key: 'status',
      header: 'Statut',
      render: (a) => <StatusBadge status={a.status} kind="alert" />,
    },
    {
      key: 'rev',
      header: 'Rév.',
      align: 'right',
      render: (a) => a.revision,
    },
  ]

  const rows = alertsQuery.data?.items ?? []

  return (
    <div className="space-y-5">
      <PageHeader
        title="Alertes prioritaires"
        description={`Anomalies à priorité soutenue pour ${selectedArea?.name ?? selectedAreaId}. Une alerte indique une zone à investiguer sur le terrain et non un diagnostic phytosanitaire automatique.`}
        actions={
          <Button
            type="button"
            variant="outline"
            size="sm"
            disabled={exporting}
            onClick={() => void handleExport()}
          >
            <Download className="h-3.5 w-3.5" />
            {exporting ? 'Export CSV…' : 'Exporter en CSV'}
          </Button>
        }
      />

      {/* Real aggregated counts by status */}
      {alertStatsQuery.data ? (
        <div className="grid gap-3 sm:grid-cols-2 lg:grid-cols-5">
          <StatCard
            label="Total (filtres actifs)"
            value={formatInt(alertStatsQuery.data.total)}
            sublabel={`Surface nominale : ${formatHectares(alertStatsQuery.data.total)}`}
          />
          <StatCard
            label="À examiner"
            value={formatInt(alertStatsQuery.data.open)}
            sublabel="Statut OPEN"
            accent="red"
          />
          <StatCard
            label="Confirmées"
            value={formatInt(alertStatsQuery.data.confirmed)}
            sublabel="Inspection terrain documentée"
            accent="olive"
          />
          <StatCard
            label="Rejetées"
            value={formatInt(alertStatsQuery.data.rejected)}
            sublabel="Faux positif / artefact"
          />
          <StatCard
            label="Indéterminées"
            value={formatInt(alertStatsQuery.data.indeterminate)}
            sublabel="Suivi complémentaire"
            accent="amber"
          />
        </div>
      ) : alertStatsQuery.error ? (
        <ErrorState
          error={alertStatsQuery.error}
          title="Impossible de charger les compteurs agrégés d’alertes"
          onRetry={() => void alertStatsQuery.refetch()}
        />
      ) : null}

      {/* Filters */}
      <div className="grid gap-3 rounded-xl border border-[#E2E7DE] bg-white p-4 sm:grid-cols-2 lg:grid-cols-5">
        <FormField label="Exécution d’analyse" htmlFor="alert-run-filter">
          <AnalysisSelector
            id="alert-run-filter"
            runs={runs}
            value={runFilter}
            onChange={setRunFilter}
            allowAll
            allLabel="Toutes les analyses"
          />
        </FormField>

        <FormField label="Statut" htmlFor="alert-status-filter">
          <Select
            id="alert-status-filter"
            value={statusFilter}
            onChange={(e) => setStatusFilter(e.target.value as AlertStatus | '')}
          >
            <option value="">Tous les statuts</option>
            <option value="OPEN">À examiner (OPEN)</option>
            <option value="CONFIRMED">Confirmée (CONFIRMED)</option>
            <option value="REJECTED">Rejetée (REJECTED)</option>
            <option value="INDETERMINATE">Indéterminée (INDETERMINATE)</option>
          </Select>
        </FormField>

        <FormField label="À partir du" htmlFor="alert-from-date">
          <Input
            id="alert-from-date"
            type="date"
            value={fromDate}
            onChange={(e) => setFromDate(e.target.value)}
          />
        </FormField>

        <FormField label="Jusqu’au" htmlFor="alert-to-date">
          <Input
            id="alert-to-date"
            type="date"
            value={toDate}
            onChange={(e) => setToDate(e.target.value)}
          />
        </FormField>

        <div className="flex items-end">
          <Button
            type="button"
            variant="ghost"
            size="sm"
            onClick={() => {
              setRunFilter('')
              setStatusFilter('')
              setFromDate('')
              setToDate('')
            }}
          >
            Réinitialiser les filtres
          </Button>
        </div>
      </div>

      {exportError ? (
        <div role="alert" className="rounded-lg border border-red-200 bg-red-50 p-3 text-xs text-red-900">
          {exportError}
        </div>
      ) : null}

      <div className="grid gap-5 lg:grid-cols-12">
        <div className={selectedAlertId ? 'space-y-3 lg:col-span-7' : 'space-y-3 lg:col-span-12'}>
          {alertsQuery.isLoading ? (
            <LoadingSkeleton rows={6} />
          ) : alertsQuery.error ? (
            <ErrorState
              error={alertsQuery.error}
              onRetry={() => void alertsQuery.refetch()}
            />
          ) : (
            <>
              <DataTable
                columns={columns}
                rows={rows}
                getRowKey={(a) => a.id}
                selectedKey={selectedAlertId}
                onRowClick={(a) => setSelectedAlertId(a.id)}
                emptyMessage="Aucune alerte ne correspond aux filtres sélectionnés."
              />

              <div className="flex items-center justify-between text-xs text-[#526156]">
                <span className="tabular-nums">
                  Page {cursorStack.length} · {rows.length} alerte(s) affichée(s)
                </span>
                <div className="flex gap-2">
                  <Button
                    type="button"
                    size="sm"
                    variant="outline"
                    disabled={cursorStack.length <= 1}
                    onClick={() => setCursorStack((s) => s.slice(0, -1))}
                  >
                    Page précédente
                  </Button>
                  <Button
                    type="button"
                    size="sm"
                    variant="outline"
                    disabled={!alertsQuery.data?.nextCursor}
                    onClick={() => {
                      const next = alertsQuery.data?.nextCursor
                      if (next) {
                        setCursorStack((s) => [...s, next])
                      }
                    }}
                  >
                    Page suivante
                  </Button>
                </div>
              </div>
            </>
          )}
        </div>

        {selectedAlertId ? (
          <div className="lg:col-span-5">
            {detailQuery.isLoading ? (
              <LoadingSkeleton rows={6} />
            ) : detailQuery.error ? (
              <ErrorState
                error={detailQuery.error}
                onRetry={() => void detailQuery.refetch()}
              />
            ) : detailQuery.data ? (
              <AlertDetailDrawer
                alert={detailQuery.data}
                isAgronome={isAgronome}
                onClose={() => setSelectedAlertId(null)}
                onReviewed={() => {
                  void detailQuery.refetch()
                  void queryClient.invalidateQueries({ queryKey: ['alerts', selectedAreaId] })
                  void queryClient.invalidateQueries({ queryKey: ['alert-stats', selectedAreaId] })
                }}
              />
            ) : null}
          </div>
        ) : null}
      </div>
    </div>
  )
}
