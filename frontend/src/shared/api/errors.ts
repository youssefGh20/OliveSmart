import axios from 'axios'

export interface BackendErrorPayload {
  timestamp?: string
  status?: number
  error?: string
  message?: string
  path?: string
}

export class ApiError extends Error {
  readonly status: number
  readonly retryAfterSeconds: number | null
  readonly serverMessage: string | null
  readonly isNetworkError: boolean
  readonly isCanceled: boolean

  constructor(options: {
    message: string
    status: number
    retryAfterSeconds?: number | null
    serverMessage?: string | null
    isNetworkError?: boolean
    isCanceled?: boolean
  }) {
    super(options.message)
    this.name = 'ApiError'
    this.status = options.status
    this.retryAfterSeconds = options.retryAfterSeconds ?? null
    this.serverMessage = options.serverMessage ?? null
    this.isNetworkError = options.isNetworkError ?? false
    this.isCanceled = options.isCanceled ?? false
  }
}

export function normalizeApiError(err: unknown): ApiError {
  if (err instanceof ApiError) {
    return err
  }

  if (axios.isCancel(err)) {
    return new ApiError({
      message: 'Requête annulée.',
      status: 0,
      isCanceled: true,
    })
  }

  if (axios.isAxiosError(err)) {
    if (!err.response) {
      return new ApiError({
        message:
          'Impossible de joindre la passerelle API. Vérifiez que les services OliveSmart sont démarrés.',
        status: 0,
        isNetworkError: true,
      })
    }

    const status = err.response.status
    const payload = err.response.data as BackendErrorPayload | undefined
    const serverMessage =
      typeof payload?.message === 'string' && payload.message.trim().length > 0
        ? payload.message.trim()
        : null

    const rawRetryAfter = err.response.headers?.['retry-after']
    const parsedRetry =
      typeof rawRetryAfter === 'string' && /^\d+$/.test(rawRetryAfter.trim())
        ? Number.parseInt(rawRetryAfter.trim(), 10)
        : null

    return new ApiError({
      status,
      retryAfterSeconds: parsedRetry,
      serverMessage,
      message: mapStatusToFrenchMessage(status, serverMessage, parsedRetry),
    })
  }

  if (err instanceof Error) {
    return new ApiError({
      status: 0,
      message: err.message || 'Une erreur inattendue est survenue.',
    })
  }

  return new ApiError({
    status: 0,
    message: 'Une erreur inattendue est survenue.',
  })
}

export function mapStatusToFrenchMessage(
  status: number,
  serverMessage: string | null,
  retryAfterSeconds: number | null,
): string {
  switch (status) {
    case 400:
      return serverMessage
        ? `Requête invalide : ${serverMessage}`
        : 'Les paramètres fournis sont invalides. Vérifiez votre saisie.'
    case 401:
      return 'Votre session a expiré ou l’authentification est requise. Veuillez vous reconnecter.'
    case 403:
      return 'Accès refusé : vous ne disposez pas des droits ou de l’autorisation sur cette zone d’étude.'
    case 404:
      return 'La ressource demandée est introuvable ou n’est pas encore disponible.'
    case 409:
      return serverMessage
        ? `Conflit d’état : ${serverMessage}`
        : 'Un conflit d’état est survenu (modification concurrente ou état incompatible).'
    case 413:
      return 'Le fichier sélectionné dépasse la taille maximale autorisée par le serveur (250 Mo).'
    case 422:
      return serverMessage
        ? `Validation métier refusée : ${serverMessage}`
        : 'Les données saisies ne respectent pas les règles métier requises.'
    case 429:
      return retryAfterSeconds
        ? `Trop de requêtes envoyées. Patientez ${retryAfterSeconds} seconde(s) avant de réessayer.`
        : 'Limite de requêtes atteinte. Patientez quelques instants avant de réessayer.'
    case 503:
      return 'Un service backend nécessaire est temporairement indisponible. Réessayez ultérieurement.'
    case 504:
      return 'Le délai de réponse du serveur a été dépassé. Réessayez ou réduisez le périmètre demandé.'
    default:
      return status >= 500
        ? 'Erreur interne du serveur. Veuillez réessayer ultérieurement.'
        : serverMessage ?? `Erreur HTTP ${status}.`
  }
}
