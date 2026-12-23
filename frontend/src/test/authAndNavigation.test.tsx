import { describe, expect, it, vi } from 'vitest'
import { render, screen } from '@testing-library/react'
import { MemoryRouter, Route, Routes } from 'react-router-dom'
import {
  AuthContextProviderForTests,
  type AuthContextValue,
} from '@/features/auth/providers/AuthProvider'
import {
  ProtectedRoute,
  RoleRoute,
} from '@/features/auth/components/RouteGuards'
import { LoginPage } from '@/features/auth/pages/LoginPage'
import { UnauthorizedPage } from '@/features/auth/pages/UnauthorizedPage'
import { getVisibleNavItems } from '@/app/layouts/AppLayout'
import type { RoleName, UserProfile } from '@/shared/types/domain'

function makeAuthValue(
  overrides: Partial<AuthContextValue>,
): AuthContextValue {
  const profile = overrides.profile ?? null
  return {
    status: overrides.status ?? 'unauthenticated',
    profile,
    accessToken: overrides.accessToken ?? null,
    authError: overrides.authError ?? null,
    login: vi.fn().mockResolvedValue(undefined),
    completeCallback: vi.fn().mockResolvedValue(undefined),
    logout: vi.fn().mockResolvedValue(undefined),
    refreshProfile: vi.fn().mockResolvedValue(undefined),
    hasRole: (r: RoleName) => Boolean(profile?.roles.includes(r)),
    hasAnyRole: (roles: RoleName[]) =>
      Boolean(profile && roles.some((r) => profile.roles.includes(r))),
  }
}

const sampleProfile = (roles: RoleName[]): UserProfile => ({
  id: '00000000-0000-4000-8000-000000000099',
  firstName: 'Test',
  lastName: 'Utilisateur',
  email: 'test@olivesmart.local',
  enabled: true,
  roles,
  areaIds: ['00000000-0000-4000-8000-000000000001'],
  createdAt: '2026-01-01T00:00:00Z',
  updatedAt: '2026-01-01T00:00:00Z',
})

describe('ProtectedRoute, Session Expiration & Role-Based Navigation', () => {
  it('redirects unauthenticated users to /login and never displays protected content', () => {
    render(
      <AuthContextProviderForTests value={makeAuthValue({ status: 'unauthenticated' })}>
        <MemoryRouter initialEntries={['/']}>
          <Routes>
            <Route path="/login" element={<LoginPage />} />
            <Route element={<ProtectedRoute />}>
              <Route path="/" element={<div>Tableau de bord privé</div>} />
            </Route>
          </Routes>
        </MemoryRouter>
      </AuthContextProviderForTests>,
    )

    expect(screen.queryByText('Tableau de bord privé')).not.toBeInTheDocument()
    expect(screen.getByRole('button', { name: /Se connecter avec OliveSmart/i })).toBeInTheDocument()
  })

  it('shows session expiration message when status is expired', () => {
    render(
      <AuthContextProviderForTests value={makeAuthValue({ status: 'expired' })}>
        <MemoryRouter initialEntries={['/alerts']}>
          <Routes>
            <Route path="/login" element={<LoginPage />} />
            <Route element={<ProtectedRoute />}>
              <Route path="/alerts" element={<div>Alertes privées</div>} />
            </Route>
          </Routes>
        </MemoryRouter>
      </AuthContextProviderForTests>,
    )

    expect(screen.queryByText('Alertes privées')).not.toBeInTheDocument()
    expect(screen.getByRole('alert')).toHaveTextContent(/Votre session a expiré/i)
  })

  it('restricts ADMIN-only RoleRoute for LECTEUR and AGRONOME users', () => {
    const lecteurAuth = makeAuthValue({
      status: 'authenticated',
      accessToken: 'fake-token',
      profile: sampleProfile(['LECTEUR']),
    })

    render(
      <AuthContextProviderForTests value={lecteurAuth}>
        <MemoryRouter initialEntries={['/users']}>
          <Routes>
            <Route element={<ProtectedRoute />}>
              <Route path="/unauthorized" element={<UnauthorizedPage />} />
              <Route element={<RoleRoute allowedRoles={['ADMIN']} />}>
                <Route path="/users" element={<div>Administration Utilisateurs</div>} />
              </Route>
            </Route>
          </Routes>
        </MemoryRouter>
      </AuthContextProviderForTests>,
    )

    expect(screen.queryByText('Administration Utilisateurs')).not.toBeInTheDocument()
    expect(screen.getByText(/Accès non autorisé/i)).toBeInTheDocument()
  })

  it('filters sidebar navigation strictly by user role', () => {
    const lecteurPaths = getVisibleNavItems(['LECTEUR']).map((i) => i.to)
    const agroPaths = getVisibleNavItems(['AGRONOME']).map((i) => i.to)
    const adminPaths = getVisibleNavItems(['ADMIN']).map((i) => i.to)

    expect(lecteurPaths).not.toContain('/users')
    expect(agroPaths).not.toContain('/users')
    expect(adminPaths).toContain('/users')
    expect(lecteurPaths).toContain('/map')
    expect(lecteurPaths).toContain('/alerts')
  })
})
