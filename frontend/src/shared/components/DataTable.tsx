import * as React from 'react'
import { cn } from '@/shared/lib/cn'

export interface ColumnDef<T> {
  key: string
  header: string
  align?: 'left' | 'right'
  className?: string
  render: (row: T) => React.ReactNode
}

export function DataTable<T>({
  columns,
  rows,
  getRowKey,
  onRowClick,
  selectedKey,
  emptyMessage = 'Aucune donnée disponible.',
}: {
  columns: ColumnDef<T>[]
  rows: T[]
  getRowKey: (row: T) => string
  onRowClick?: (row: T) => void
  selectedKey?: string | null
  emptyMessage?: string
}) {
  if (rows.length === 0) {
    return (
      <div className="rounded-xl border border-[#E2E7DE] bg-white px-4 py-8 text-center text-sm text-[#526156]">
        {emptyMessage}
      </div>
    )
  }

  return (
    <div className="overflow-x-auto rounded-xl border border-[#E2E7DE] bg-white">
      <table className="w-full border-collapse text-left text-sm">
        <thead>
          <tr className="border-b border-[#E2E7DE] bg-[#F7F8F5] text-xs font-semibold text-[#526156]">
            {columns.map((col) => (
              <th
                key={col.key}
                scope="col"
                className={cn(
                  'px-4 py-3 whitespace-nowrap',
                  col.align === 'right' && 'text-right',
                  col.className,
                )}
              >
                {col.header}
              </th>
            ))}
          </tr>
        </thead>
        <tbody className="divide-y divide-[#E2E7DE]">
          {rows.map((row) => {
            const key = getRowKey(row)
            const isSelected = selectedKey !== undefined && selectedKey === key
            return (
              <tr
                key={key}
                aria-selected={isSelected || undefined}
                onClick={onRowClick ? () => onRowClick(row) : undefined}
                className={cn(
                  'transition-colors',
                  onRowClick && 'cursor-pointer hover:bg-[#F4F7F3]',
                  isSelected &&
                    'bg-[#E6EDE4]/85 font-medium shadow-[inset_3px_0_0_#426B45]',
                )}
              >
                {columns.map((col) => (
                  <td
                    key={col.key}
                    className={cn(
                      'px-4 py-3 align-middle text-[#1C261F]',
                      col.align === 'right' && 'text-right tabular-nums',
                      col.className,
                    )}
                  >
                    {col.render(row)}
                  </td>
                ))}
              </tr>
            )
          })}
        </tbody>
      </table>
    </div>
  )
}
