import * as React from 'react'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { AuthProvider } from '@/features/auth/providers/AuthProvider'
import { WorkspaceProvider } from '@/app/providers/WorkspaceContext'
import {
  retryDelayForReadQuery,
  shouldRetryReadQuery,
} from '@/shared/api/httpClient'

function createQueryClient(): QueryClient {
  return new QueryClient({
    defaultOptions: {
      queries: {
        retry: shouldRetryReadQuery,
        retryDelay: retryDelayForReadQuery,
        refetchOnWindowFocus: false,
      },
      mutations: {
        // Never automatically retry mutations, imports, or analysis submissions.
        retry: false,
      },
    },
  })
}

export function AppProviders({ children }: { children: React.ReactNode }) {
  const [queryClient] = React.useState(createQueryClient)

  return (
    <QueryClientProvider client={queryClient}>
      <AuthProvider>
        <WorkspaceProvider>{children}</WorkspaceProvider>
      </AuthProvider>
    </QueryClientProvider>
  )
}
