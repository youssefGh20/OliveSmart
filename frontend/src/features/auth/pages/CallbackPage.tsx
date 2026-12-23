import * as React from 'react'
import { useNavigate } from 'react-router-dom'
import { useAuth } from '@/features/auth/providers/AuthProvider'
import { Button } from '@/shared/components/ui/Button'

export function CallbackPage() {
  const { completeCallback } = useAuth()
  const navigate = useNavigate()
  const [errorMessage, setErrorMessage] = React.useState<string | null>(null)
  const handledRef = React.useRef(false)

  React.useEffect(() => {
    if (handledRef.current) return
    handledRef.current = true

    completeCallback()
      .then(() => {
        navigate('/', { replace: true })
      })
      .catch((err: unknown) => {
        setErrorMessage(
          err instanceof Error
            ? err.message
            : 'Erreur lors de la finalisation de l’authentification OIDC.',
        )
      })
  }, [completeCallback, navigate])

  if (errorMessage) {
    return (
      <div className="flex min-h-screen items-center justify-center bg-[#F7F8F5] px-4">
        <div className="w-full max-w-md rounded-xl border border-[#E2E7DE] bg-white p-6">
          <h1 className="text-base font-semibold text-[#203D2B]">
            Échec de l’authentification
          </h1>
          <p className="mt-2 text-sm text-[#526156]">{errorMessage}</p>
          <div className="mt-5">
            <Button type="button" onClick={() => navigate('/login', { replace: true })}>
              Retour à la connexion
            </Button>
          </div>
        </div>
      </div>
    )
  }

  return (
    <div className="flex min-h-screen items-center justify-center bg-[#F7F8F5] px-4">
      <div className="rounded-xl border border-[#E2E7DE] bg-white px-8 py-6 text-center">
        <div className="mx-auto h-6 w-6 animate-spin rounded-full border-2 border-[#426B45] border-t-transparent" />
        <p className="mt-3 text-sm font-medium text-[#203D2B]">
          Validation du jeton OAuth2 et chargement du profil…
        </p>
      </div>
    </div>
  )
}
