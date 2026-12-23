import { Navigate, Outlet, useLocation } from 'react-router-dom'
import { useAuth } from '@/features/auth/providers/AuthProvider'
import { LoadingSkeleton } from '@/shared/components/Feedback'
import type { RoleName } from '@/shared/types/domain'

export function ProtectedRoute() {
  const { status, profile } = useAuth()
  const location = useLocation()

  if (status === 'loading') {
    return (
      <div className="mx-auto max-w-2xl px-6 py-16">
        <LoadingSkeleton rows={5} />
      </div>
    )
  }

  if (status === 'expired') {
    return <Navigate to="/login?expired=1" replace state={{ from: location.pathname }} />
  }

  if (status !== 'authenticated' || !profile) {
    return <Navigate to="/login" replace state={{ from: location.pathname }} />
  }

  return <Outlet />
}

export function RoleRoute({ allowedRoles }: { allowedRoles: RoleName[] }) {
  const { hasAnyRole } = useAuth()
  if (!hasAnyRole(allowedRoles)) {
    return <Navigate to="/unauthorized" replace />
  }
  return <Outlet />
}
