import * as React from 'react'
import { useQueryClient } from '@tanstack/react-query'
import type { User } from 'oidc-client-ts'
import { fetchCurrentUser } from '@/features/auth/api/authApi'
import { getOidcUserManager } from '@/features/auth/lib/oidcClient'
import { registerAuthInterceptors } from '@/shared/api/httpClient'
import type { RoleName, UserProfile } from '@/shared/types/domain'

export type AuthStatus = 'loading' | 'unauthenticated' | 'authenticated' | 'expired'

export interface AuthContextValue {
  status: AuthStatus
  profile: UserProfile | null
  accessToken: string | null
  authError: string | null
  login: () => Promise<void>
  completeCallback: () => Promise<void>
  logout: () => Promise<void>
  refreshProfile: () => Promise<void>
  hasRole: (role: RoleName) => boolean
  hasAnyRole: (roles: RoleName[]) => boolean
}

const AuthContext = React.createContext<AuthContextValue | null>(null)

export function AuthProvider({ children }: { children: React.ReactNode }) {
  const queryClient = useQueryClient()
  const [status, setStatus] = React.useState<AuthStatus>('unauthenticated')
  const [profile, setProfile] = React.useState<UserProfile | null>(null)
  const [accessToken, setAccessToken] = React.useState<string | null>(null)
  const [authError, setAuthError] = React.useState<string | null>(null)

  const tokenRef = React.useRef<string | null>(null)
  const oidcUserRef = React.useRef<User | null>(null)

  const clearSession = React.useCallback(
    (nextStatus: 'unauthenticated' | 'expired') => {
      tokenRef.current = null
      oidcUserRef.current = null
      setAccessToken(null)
      setProfile(null)
      setStatus(nextStatus)
      queryClient.clear()
    },
    [queryClient],
  )

  React.useEffect(() => {
    registerAuthInterceptors(
      () => tokenRef.current,
      () => {
        if (tokenRef.current !== null) {
          clearSession('expired')
        }
      },
    )
  }, [clearSession])

  React.useEffect(() => {
    const manager = getOidcUserManager()
    const handleTokenExpired = () => {
      clearSession('expired')
    }
    manager.events.addAccessTokenExpired(handleTokenExpired)
    return () => {
      manager.events.removeAccessTokenExpired(handleTokenExpired)
    }
  }, [clearSession])

  const login = React.useCallback(async () => {
    setAuthError(null)
    const manager = getOidcUserManager()
    await manager.signinRedirect()
  }, [])

  const completeCallback = React.useCallback(async () => {
    setStatus('loading')
    setAuthError(null)
    const manager = getOidcUserManager()
    try {
      const user = await manager.signinRedirectCallback()
      if (!user.access_token || user.expired) {
        throw new Error('Aucun jeton d’accès valide n’a été délivré par le serveur d’authentification.')
      }
      // Strictly use access_token (never id_token) for API requests.
      oidcUserRef.current = user
      tokenRef.current = user.access_token
      setAccessToken(user.access_token)

      // Clear any cached data from a previous account before loading the new profile.
      queryClient.clear()
      const me = await fetchCurrentUser()
      setProfile(me)
      setStatus('authenticated')
    } catch (err) {
      clearSession('unauthenticated')
      const message =
        err instanceof Error
          ? err.message
          : 'Échec de la validation OAuth2/OIDC. Veuillez réessayer.'
      setAuthError(message)
      throw err
    }
  }, [clearSession, queryClient])

  const refreshProfile = React.useCallback(async () => {
    if (!tokenRef.current) return
    const me = await fetchCurrentUser()
    setProfile(me)
  }, [])

  const logout = React.useCallback(async () => {
    const idTokenHint = oidcUserRef.current?.id_token
    const manager = getOidcUserManager()
    clearSession('unauthenticated')
    try {
      await manager.removeUser()
      await manager.signoutRedirect(
        idTokenHint ? { id_token_hint: idTokenHint } : undefined,
      )
    } catch {
      // If end_session_endpoint is unreachable, local in-memory session is already cleared.
    }
  }, [clearSession])

  const hasRole = React.useCallback(
    (role: RoleName) => Boolean(profile?.roles.includes(role)),
    [profile],
  )

  const hasAnyRole = React.useCallback(
    (roles: RoleName[]) => Boolean(profile && roles.some((r) => profile.roles.includes(r))),
    [profile],
  )

  const value = React.useMemo<AuthContextValue>(
    () => ({
      status,
      profile,
      accessToken,
      authError,
      login,
      completeCallback,
      logout,
      refreshProfile,
      hasRole,
      hasAnyRole,
    }),
    [
      status,
      profile,
      accessToken,
      authError,
      login,
      completeCallback,
      logout,
      refreshProfile,
      hasRole,
      hasAnyRole,
    ],
  )

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>
}

export function useAuth(): AuthContextValue {
  const ctx = React.useContext(AuthContext)
  if (!ctx) {
    throw new Error('useAuth doit être utilisé à l’intérieur de AuthProvider.')
  }
  return ctx
}

/**
 * Test-only helper provider allowing isolated route-guard and component tests
 * without touching live OIDC endpoints.
 */
export function AuthContextProviderForTests({
  value,
  children,
}: {
  value: AuthContextValue
  children: React.ReactNode
}) {
  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>
}
