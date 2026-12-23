import { AlertCircle, Inbox, RefreshCw } from 'lucide-react'
import { Button } from '@/shared/components/ui/Button'
import { cn } from '@/shared/lib/cn'
import { normalizeApiError } from '@/shared/api/errors'

export function PageHeader({
  title,
  description,
  actions,
}: {
  title: string
  description?: string
  actions?: React.ReactNode
}) {
  return (
    <div className="mb-6 flex flex-wrap items-end justify-between gap-4 border-b border-[#E2E7DE] pb-4">
      <div className="space-y-1">
        <h1 className="text-2xl font-semibold tracking-tight text-[#203D2B]">
          {title}
        </h1>
        {description ? (
          <p className="max-w-3xl text-sm text-[#526156]">{description}</p>
        ) : null}
      </div>
      {actions ? <div className="flex flex-wrap items-center gap-2">{actions}</div> : null}
    </div>
  )
}

export function StatCard({
  label,
  value,
  sublabel,
  accent = 'default',
}: {
  label: string
  value: string
  sublabel?: string
  accent?: 'default' | 'olive' | 'amber' | 'red'
}) {
  const valueTone =
    accent === 'red'
      ? 'text-[#DC2626]'
      : accent === 'amber'
        ? 'text-[#D97706]'
        : accent === 'olive'
          ? 'text-[#426B45]'
          : 'text-[#203D2B]'

  return (
    <div className="rounded-xl border border-[#E2E7DE] bg-white px-4 py-3.5">
      <div className="text-xs font-medium text-[#526156]">{label}</div>
      <div className={cn('mt-1.5 text-2xl font-semibold tracking-tight tabular-nums', valueTone)}>
        {value}
      </div>
      {sublabel ? (
        <div className="mt-1 text-xs text-[#526156]">{sublabel}</div>
      ) : null}
    </div>
  )
}

export function EmptyState({
  title,
  description,
  action,
  className,
}: {
  title: string
  description: string
  action?: React.ReactNode
  className?: string
}) {
  return (
    <div
      className={cn(
        'flex flex-col items-center justify-center rounded-xl border border-dashed border-[#CBDAC8] bg-white px-6 py-12 text-center',
        className,
      )}
    >
      <div className="mb-3 flex h-10 w-10 items-center justify-center rounded-lg bg-[#F4F7F3] text-[#426B45]">
        <Inbox className="h-5 w-5" />
      </div>
      <h3 className="text-sm font-semibold text-[#203D2B]">{title}</h3>
      <p className="mt-1 max-w-md text-sm text-[#526156]">{description}</p>
      {action ? <div className="mt-4">{action}</div> : null}
    </div>
  )
}

export function ErrorState({
  error,
  title = 'Impossible de charger les données',
  onRetry,
  className,
}: {
  error: unknown
  title?: string
  onRetry?: () => void
  className?: string
}) {
  const normalized = normalizeApiError(error)
  return (
    <div
      role="alert"
      className={cn(
        'rounded-xl border border-red-200 bg-red-50/70 p-4 text-sm text-red-900',
        className,
      )}
    >
      <div className="flex items-start gap-3">
        <AlertCircle className="mt-0.5 h-5 w-5 shrink-0 text-[#DC2626]" />
        <div className="flex-1 space-y-1">
          <div className="font-semibold">{title}</div>
          <p className="text-red-800">{normalized.message}</p>
          {onRetry ? (
            <div className="pt-2">
              <Button type="button" size="sm" variant="outline" onClick={onRetry}>
                <RefreshCw className="h-3.5 w-3.5" />
                Réessayer
              </Button>
            </div>
          ) : null}
        </div>
      </div>
    </div>
  )
}

export function LoadingSkeleton({
  rows = 4,
  className,
}: {
  rows?: number
  className?: string
}) {
  return (
    <div className={cn('space-y-3', className)} aria-busy="true" aria-label="Chargement en cours">
      {Array.from({ length: rows }).map((_, idx) => (
        <div
          key={idx}
          className="h-10 w-full animate-pulse rounded-lg bg-[#E6EDE4]/80"
        />
      ))}
    </div>
  )
}
