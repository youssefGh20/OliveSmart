import { cn } from '@/shared/lib/cn'
import {
  ALERT_STATUS_LABELS,
  ANALYSIS_STATUS_LABELS,
  ROLE_LABELS,
} from '@/shared/constants/scientific'
import type { AlertStatus, AnalysisStatus, RoleName } from '@/shared/types/domain'

type Tone = 'olive' | 'forest' | 'amber' | 'red' | 'neutral' | 'blue'

const TONE_STYLES: Record<Tone, string> = {
  olive: 'bg-[#E6EDE4] text-[#203D2B] border-[#CBDAC8]',
  forest: 'bg-[#203D2B] text-white border-[#203D2B]',
  amber: 'bg-amber-50 text-amber-800 border-amber-200',
  red: 'bg-red-50 text-[#B91C1C] border-red-200',
  neutral: 'bg-slate-100 text-slate-700 border-slate-200',
  blue: 'bg-sky-50 text-sky-800 border-sky-200',
}

export function Badge({
  children,
  tone = 'neutral',
  className,
}: {
  children: React.ReactNode
  tone?: Tone
  className?: string
}) {
  return (
    <span
      className={cn(
        'inline-flex items-center rounded-full border px-2.5 py-0.5 text-xs font-medium',
        TONE_STYLES[tone],
        className,
      )}
    >
      {children}
    </span>
  )
}

export function StatusBadge({
  status,
  kind,
}: {
  status: string
  kind: 'analysis' | 'alert' | 'dataset' | 'import' | 'role' | 'account'
}) {
  if (kind === 'analysis') {
    const label = ANALYSIS_STATUS_LABELS[status as AnalysisStatus] ?? status
    const tone: Tone =
      status === 'COMPLETED'
        ? 'olive'
        : status === 'RUNNING'
          ? 'blue'
          : status === 'QUEUED'
            ? 'amber'
            : 'red'
    return <Badge tone={tone}>{label}</Badge>
  }

  if (kind === 'alert') {
    const label = ALERT_STATUS_LABELS[status as AlertStatus] ?? status
    const tone: Tone =
      status === 'OPEN'
        ? 'red'
        : status === 'CONFIRMED'
          ? 'forest'
          : status === 'INDETERMINATE'
            ? 'amber'
            : 'neutral'
    return <Badge tone={tone}>{label}</Badge>
  }

  if (kind === 'role') {
    const label = ROLE_LABELS[status as RoleName] ?? status
    const tone: Tone =
      status === 'ADMIN' ? 'forest' : status === 'AGRONOME' ? 'olive' : 'neutral'
    return <Badge tone={tone}>{label}</Badge>
  }

  if (kind === 'account') {
    return status === 'ACTIVE' ? (
      <Badge tone="olive">Actif</Badge>
    ) : (
      <Badge tone="neutral">Désactivé</Badge>
    )
  }

  // dataset or import status
  const map: Record<string, { label: string; tone: Tone }> = {
    READY: { label: 'Prêt', tone: 'olive' },
    COMPLETED: { label: 'Terminé', tone: 'olive' },
    SUCCEEDED: { label: 'Terminé', tone: 'olive' },
    IMPORTING: { label: 'Import en cours', tone: 'blue' },
    RUNNING: { label: 'En cours', tone: 'blue' },
    PENDING: { label: 'En attente', tone: 'amber' },
    QUEUED: { label: 'En attente', tone: 'amber' },
    FAILED: { label: 'Échoué', tone: 'red' },
  }
  const entry = map[status] ?? { label: status, tone: 'neutral' as Tone }
  return <Badge tone={entry.tone}>{entry.label}</Badge>
}
