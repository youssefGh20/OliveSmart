import { BrowserRouter, Navigate, Route, Routes } from 'react-router-dom'
import { AppLayout } from '@/app/layouts/AppLayout'
import {
  ProtectedRoute,
  RoleRoute,
} from '@/features/auth/components/RouteGuards'
import { LoginPage } from '@/features/auth/pages/LoginPage'
import { CallbackPage } from '@/features/auth/pages/CallbackPage'
import { UnauthorizedPage } from '@/features/auth/pages/UnauthorizedPage'
import { DashboardPage } from '@/features/dashboard/pages/DashboardPage'
import { DatasetsPage } from '@/features/datasets/pages/DatasetsPage'
import { MapPage } from '@/features/map/pages/MapPage'
import { AnalysesPage } from '@/features/analyses/pages/AnalysesPage'
import { ModelsComparisonPage } from '@/features/models/pages/ModelsComparisonPage'
import { AlertsPage } from '@/features/alerts/pages/AlertsPage'
import { UsersPage } from '@/features/users/pages/UsersPage'

export function AppRouter() {
  return (
    <BrowserRouter>
      <Routes>
        {/* Public OAuth2/OIDC routes */}
        <Route path="/login" element={<LoginPage />} />
        <Route path="/auth/callback" element={<CallbackPage />} />
        <Route path="/callback" element={<CallbackPage />} />

        {/* Protected authenticated application routes */}
        <Route element={<ProtectedRoute />}>
          <Route element={<AppLayout />}>
            <Route index element={<DashboardPage />} />
            <Route path="/map" element={<MapPage />} />
            <Route path="/datasets" element={<DatasetsPage />} />
            <Route path="/analyses" element={<AnalysesPage />} />
            <Route path="/models" element={<ModelsComparisonPage />} />
            <Route path="/alerts" element={<AlertsPage />} />
            <Route path="/unauthorized" element={<UnauthorizedPage />} />

            {/* ADMIN-only user & grant management */}
            <Route element={<RoleRoute allowedRoles={['ADMIN']} />}>
              <Route path="/users" element={<UsersPage />} />
            </Route>
          </Route>
        </Route>

        <Route path="*" element={<Navigate to="/" replace />} />
      </Routes>
    </BrowserRouter>
  )
}
