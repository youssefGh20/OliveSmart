import { Link } from 'react-router-dom'
import { ShieldAlert } from 'lucide-react'
import { Button } from '@/shared/components/ui/Button'

export function UnauthorizedPage() {
  return (
    <div className="mx-auto my-12 max-w-lg rounded-xl border border-[#E2E7DE] bg-white p-8 text-center">
      <div className="mx-auto mb-3 flex h-11 w-11 items-center justify-center rounded-lg bg-amber-50 text-[#D97706]">
        <ShieldAlert className="h-6 w-6" />
      </div>
      <h1 className="text-lg font-semibold text-[#203D2B]">Accès non autorisé</h1>
      <p className="mt-2 text-sm text-[#526156]">
        Votre rôle actuel ne permet pas d’accéder à cette section. Si vous pensez qu’il s’agit
        d’une erreur, contactez un administrateur OliveSmart.
      </p>
      <div className="mt-6 flex justify-center">
        <Button asChild>
          <Link to="/">Retour au tableau de bord</Link>
        </Button>
      </div>
    </div>
  )
}
