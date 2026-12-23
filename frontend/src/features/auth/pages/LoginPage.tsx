import * as React from 'react'
import { Navigate, useSearchParams } from 'react-router-dom'
import { Lock, ShieldCheck, Satellite, AlertTriangle } from 'lucide-react'
import { useAuth } from '@/features/auth/providers/AuthProvider'
import { Button } from '@/shared/components/ui/Button'
import { env } from '@/shared/lib/env'

export function LoginPage() {
  const { status, login, authError } = useAuth()
  const [searchParams] = useSearchParams()
  const [redirecting, setRedirecting] = React.useState(false)
  const [localError, setLocalError] = React.useState<string | null>(null)

  const isExpired = status === 'expired' || searchParams.get('expired') === '1'

  if (status === 'authenticated') {
    return <Navigate to="/" replace />
  }

  async function handleSignIn() {
    setLocalError(null)
    setRedirecting(true)
    try {
      await login()
    } catch (err) {
      setRedirecting(false)
      setLocalError(
        err instanceof Error
          ? err.message
          : 'Impossible d’initialiser la redirection OAuth2 vers la passerelle.',
      )
    }
  }

  return (
    <div className="flex min-h-screen flex-col justify-between bg-[#F7F8F5] px-4 py-10">
      <main className="mx-auto my-auto w-full max-w-md">
        <div className="rounded-xl border border-[#E2E7DE] bg-white p-8">
          <div className="flex items-center gap-3">
            <div className="flex h-10 w-10 items-center justify-center rounded-lg bg-[#203D2B] text-white">
              <Satellite className="h-5 w-5" />
            </div>
            <div>
              <h1 className="text-xl font-semibold tracking-tight text-[#203D2B]">
                OliveSmart
              </h1>
              <p className="text-xs text-[#526156]">
                Surveillance satellitaire des oliveraies · Sentinel-2
              </p>
            </div>
          </div>

          <p className="mt-6 text-sm leading-relaxed text-[#1C261F]">
            Connectez-vous via le serveur d’authentification OAuth2 / OpenID Connect
            (PKCE S256) pour accéder aux zones d’étude autorisées.
          </p>

          {isExpired ? (
            <div
              role="alert"
              className="mt-4 flex items-start gap-2.5 rounded-lg border border-amber-200 bg-amber-50 p-3 text-xs text-amber-900"
            >
              <AlertTriangle className="mt-0.5 h-4 w-4 shrink-0 text-[#D97706]" />
              <span>
                Votre session a expiré. Veuillez vous réauthentifier pour obtenir un nouveau
                jeton d’accès sécurisé.
              </span>
            </div>
          ) : null}

          {authError || localError ? (
            <div
              role="alert"
              className="mt-4 rounded-lg border border-red-200 bg-red-50 p-3 text-xs text-red-900"
            >
              {localError ?? authError}
            </div>
          ) : null}

          <div className="mt-6">
            <Button
              type="button"
              size="lg"
              className="w-full"
              disabled={redirecting}
              onClick={handleSignIn}
            >
              <Lock className="h-4 w-4" />
              {redirecting ? 'Redirection vers Auth Service…' : 'Se connecter avec OliveSmart'}
            </Button>
          </div>

          <div className="mt-6 space-y-2 border-t border-[#E2E7DE] pt-4 text-xs text-[#526156]">
            <div className="flex items-center gap-2">
              <ShieldCheck className="h-4 w-4 shrink-0 text-[#426B45]" />
              <span>Flux Authorization Code + PKCE S256 sans secret embarqué.</span>
            </div>
            <div className="font-mono text-[11px] text-[#526156]">
              Passerelle : {env.oidcAuthority} · Client : {env.oidcClientId}
            </div>
          </div>
        </div>
      </main>

      <footer className="mt-8 text-center text-xs text-[#526156]">
        Plateforme de recherche agronomique — Meknès, Maroc
      </footer>
    </div>
  )
}
