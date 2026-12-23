import * as React from 'react'
import { useQuery } from '@tanstack/react-query'
import { httpClient } from '@/shared/api/httpClient'
import { useAuth } from '@/features/auth/providers/AuthProvider'
import type { StudyAreaSummary } from '@/shared/types/domain'

export interface WorkspaceContextValue {
  areas: StudyAreaSummary[]
  selectedAreaId: string
  selectedArea: StudyAreaSummary | null
  setSelectedAreaId: (areaId: string) => void
  isLoadingAreas: boolean
  areasError: unknown
  refetchAreas: () => void
}

const WorkspaceContext = React.createContext<WorkspaceContextValue | null>(null)

async function fetchAuthorizedAreas(): Promise<StudyAreaSummary[]> {
  const { data } = await httpClient.get<StudyAreaSummary[]>('/api/v1/areas')
  return data
}

export function WorkspaceProvider({ children }: { children: React.ReactNode }) {
  const { status, profile } = useAuth()
  const [selectedAreaId, setSelectedAreaId] = React.useState<string>('')

  const areasQuery = useQuery({
    queryKey: ['areas', profile?.id ?? 'anonymous'],
    queryFn: fetchAuthorizedAreas,
    enabled: status === 'authenticated' && Boolean(profile?.id),
    staleTime: 60_000,
  })

  const areas = areasQuery.data ?? []

  React.useEffect(() => {
    if (areas.length === 0) {
      setSelectedAreaId('')
      return
    }
    const stillValid = areas.some((a) => a.id === selectedAreaId)
    if (!stillValid) {
      setSelectedAreaId(areas[0].id)
    }
  }, [areas, selectedAreaId])

  const selectedArea = React.useMemo(
    () => areas.find((a) => a.id === selectedAreaId) ?? null,
    [areas, selectedAreaId],
  )

  const value = React.useMemo<WorkspaceContextValue>(
    () => ({
      areas,
      selectedAreaId,
      selectedArea,
      setSelectedAreaId,
      isLoadingAreas: areasQuery.isLoading,
      areasError: areasQuery.error,
      refetchAreas: () => {
        void areasQuery.refetch()
      },
    }),
    [areas, selectedAreaId, selectedArea, areasQuery],
  )

  return (
    <WorkspaceContext.Provider value={value}>{children}</WorkspaceContext.Provider>
  )
}

export function useWorkspace(): WorkspaceContextValue {
  const ctx = React.useContext(WorkspaceContext)
  if (!ctx) {
    throw new Error('useWorkspace doit être utilisé à l’intérieur de WorkspaceProvider.')
  }
  return ctx
}
