import { Badge } from '@/shared/components/StatusBadge'
import { formatDecimal, formatInt, formatPercent } from '@/shared/lib/format'

export interface LegendItem {
  key?: string
  label: string
  color: string
  count?: number
  percent?: number | null
}

export function MapLegend({
  title,
  items,
  scopeLabel,
  scopeTone = 'neutral',
  totalCount,
  priorityCount,
  nominalPriorityAreaHa,
  footnote,
}: {
  title: string
  items: LegendItem[]
  scopeLabel?: string
  scopeTone?: 'olive' | 'amber' | 'neutral'
  totalCount?: number
  priorityCount?: number | null
  nominalPriorityAreaHa?: number | null
  footnote?: string
}) {
  return (
    <section
      aria-label="Légende cartographique"
      className="rounded-xl border border-[#E2E7DE] bg-white px-4 py-3 text-xs"
    >
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="font-semibold text-[#203D2B]">{title}</div>
        <div className="flex flex-wrap items-center gap-2">
          {scopeLabel ? <Badge tone={scopeTone}>{scopeLabel}</Badge> : null}
          {totalCount !== undefined ? (
            <span className="tabular-nums text-[11px] text-[#526156]">
              Total compté : <strong className="text-[#1C261F]">{formatInt(totalCount)}</strong>{' '}
              pixels
            </span>
          ) : null}
        </div>
      </div>

      <div className="mt-2.5 grid gap-2 sm:grid-cols-2 lg:grid-cols-3 xl:grid-cols-4">
        {items.map((item) => (
          <div
            key={item.key ?? item.label}
            className="flex items-center justify-between gap-2 rounded-lg border border-[#E2E7DE]/80 bg-[#F7F8F5]/60 px-2.5 py-1.5 text-[#1C261F]"
          >
            <div className="flex min-w-0 items-center gap-2">
              <span
                className="inline-block h-2.5 w-2.5 shrink-0 rounded-full border border-black/15"
                style={{ backgroundColor: item.color }}
                aria-hidden="true"
              />
              <span className="truncate" title={item.label}>
                {item.label}
              </span>
            </div>
            {item.count !== undefined ? (
              <span className="shrink-0 font-mono text-[11px] tabular-nums text-[#526156]">
                {formatInt(item.count)}
                {item.percent !== undefined && item.percent !== null
                  ? ` (${formatPercent(item.percent)})`
                  : ''}
              </span>
            ) : null}
          </div>
        ))}
      </div>

      {priorityCount !== undefined &&
      priorityCount !== null &&
      nominalPriorityAreaHa !== undefined &&
      nominalPriorityAreaHa !== null ? (
        <div className="mt-2.5 flex flex-wrap items-center justify-between gap-2 rounded-lg border border-red-200/80 bg-red-50/60 px-3 py-2 text-[11px] text-[#7F1D1D]">
          <span>
            Surface nominale en priorité soutenue :{' '}
            <strong className="font-mono tabular-nums">
              {formatDecimal(nominalPriorityAreaHa, 2)} ha
            </strong>{' '}
            ({formatInt(priorityCount)} pixels × 0,04 ha)
          </span>
          <span className="text-[#991B1B]">
            Estimation sur centroïdes 20 m × 20 m (non cadastrale)
          </span>
        </div>
      ) : null}

      {footnote ? (
        <p className="mt-2 border-t border-[#E2E7DE] pt-2 text-[11px] text-[#526156]">
          {footnote}
        </p>
      ) : null}
    </section>
  )
}
