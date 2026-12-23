import { Select } from '@/shared/components/ui/FormControls'
import { buildDatasetPresentation } from '@/features/datasets/lib/datasetPresentation'
import { ANALYSIS_STATUS_LABELS } from '@/shared/constants/scientific'
import { computeOliveWeekStart, shortId } from '@/shared/lib/format'
import type {
  AnalysisRun,
  DatasetStatistics,
  DatasetSummary,
  StudyAreaSummary,
} from '@/shared/types/domain'

export function AreaSelector({
  areas,
  value,
  onChange,
  disabled,
  id = 'area-selector',
}: {
  areas: StudyAreaSummary[]
  value: string
  onChange: (areaId: string) => void
  disabled?: boolean
  id?: string
}) {
  return (
    <Select
      id={id}
      aria-label="Zone d’étude"
      value={value}
      disabled={disabled || areas.length === 0}
      onChange={(e) => onChange(e.target.value)}
    >
      {areas.length === 0 ? (
        <option value="">Aucune zone autorisée</option>
      ) : (
        areas.map((area) => (
          <option key={area.id} value={area.id}>
            {area.name}
          </option>
        ))
      )}
    </Select>
  )
}

export function DatasetSelector({
  datasets,
  statsMap,
  value,
  onChange,
  disabled,
  onlyReady = false,
  id = 'dataset-selector',
}: {
  datasets: DatasetSummary[]
  statsMap?: Record<string, DatasetStatistics>
  value: string
  onChange: (datasetId: string) => void
  disabled?: boolean
  onlyReady?: boolean
  id?: string
}) {
  const filtered = onlyReady ? datasets.filter((d) => d.status === 'READY') : datasets
  return (
    <Select
      id={id}
      aria-label="Jeu de données"
      value={value}
      disabled={disabled || filtered.length === 0}
      onChange={(e) => onChange(e.target.value)}
    >
      {filtered.length === 0 ? (
        <option value="">Aucun jeu de données disponible</option>
      ) : (
        filtered.map((ds) => {
          const presentation = buildDatasetPresentation(ds, statsMap?.[ds.id])
          return (
            <option key={ds.id} value={ds.id}>
              {presentation.selectorLabel}
            </option>
          )
        })
      )}
    </Select>
  )
}

export function AnalysisSelector({
  runs,
  value,
  onChange,
  disabled,
  onlyCompleted = false,
  allowAll = false,
  allLabel = 'Toutes les analyses',
  id = 'analysis-selector',
}: {
  runs: AnalysisRun[]
  value: string
  onChange: (runId: string) => void
  disabled?: boolean
  onlyCompleted?: boolean
  allowAll?: boolean
  allLabel?: string
  id?: string
}) {
  const filtered = onlyCompleted ? runs.filter((r) => r.status === 'COMPLETED') : runs
  return (
    <Select
      id={id}
      aria-label="Exécution d’analyse"
      value={value}
      disabled={disabled || (!allowAll && filtered.length === 0)}
      onChange={(e) => onChange(e.target.value)}
    >
      {allowAll ? <option value="">{allLabel}</option> : null}
      {filtered.length === 0 && !allowAll ? (
        <option value="">Aucune analyse disponible</option>
      ) : (
        filtered.map((run) => (
          <option key={run.id} value={run.id}>
            {run.modelVersion} · {run.fromYear} S{String(run.fromWeek).padStart(2, '0')}–
            {run.toYear} S{String(run.toWeek).padStart(2, '0')} (
            {ANALYSIS_STATUS_LABELS[run.status]}) · {shortId(run.id)}
          </option>
        ))
      )}
    </Select>
  )
}

export function YearWeekSelector({
  years,
  year,
  week,
  minWeek = 1,
  maxWeek = 52,
  onYearChange,
  onWeekChange,
}: {
  years: number[]
  year: number
  week: number
  minWeek?: number
  maxWeek?: number
  onYearChange: (year: number) => void
  onWeekChange: (week: number) => void
}) {
  const weekOptions: number[] = []
  for (let w = minWeek; w <= maxWeek; w++) {
    weekOptions.push(w)
  }

  return (
    <div className="flex flex-wrap items-center gap-2">
      <div className="w-28">
        <Select
          aria-label="Année"
          value={String(year)}
          onChange={(e) => onYearChange(Number.parseInt(e.target.value, 10))}
        >
          {years.map((y) => (
            <option key={y} value={y}>
              {y}
            </option>
          ))}
        </Select>
      </div>
      <div className="w-44">
        <Select
          aria-label="Semaine (calendrier 52 semaines)"
          value={String(week)}
          onChange={(e) => onWeekChange(Number.parseInt(e.target.value, 10))}
        >
          {weekOptions.map((w) => (
            <option key={w} value={w}>
              S{String(w).padStart(2, '0')} · {computeOliveWeekStart(year, w)}
            </option>
          ))}
        </Select>
      </div>
    </div>
  )
}
