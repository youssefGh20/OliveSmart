import { z } from 'zod'

/**
 * Mirrors Alert Service backend business validation rules:
 * - Verdict must be CONFIRMED, REJECTED, or INDETERMINATE (OPEN is rejected)
 * - Comment must contain at least 5 meaningful characters (max 2000)
 * - CONFIRMED requires both inspectedAt and non-blank evidenceRef
 * - inspectedAt cannot be in the future and cannot predate the alert's weekStart
 */
export function buildReviewAlertSchema(alertWeekStart: string, todayIso?: string) {
  const today = todayIso ?? new Date().toISOString().slice(0, 10)

  return z
    .object({
      verdict: z.enum(['CONFIRMED', 'REJECTED', 'INDETERMINATE'], {
        message: 'Veuillez sélectionner un verdict valide.',
      }),
      inspectedAt: z.string().optional(),
      comment: z
        .string()
        .transform((s) => s.trim())
        .pipe(
          z
            .string()
            .min(5, 'Le commentaire doit contenir au moins 5 caractères.')
            .max(2000, 'Le commentaire ne peut pas dépasser 2000 caractères.'),
        ),
      evidenceRef: z
        .string()
        .max(255, 'La référence de preuve ne peut pas dépasser 255 caractères.')
        .optional(),
    })
    .superRefine((values, ctx) => {
      const inspected = values.inspectedAt?.trim() ?? ''
      const evidence = values.evidenceRef?.trim() ?? ''

      if (values.verdict === 'CONFIRMED') {
        if (!inspected) {
          ctx.addIssue({
            code: z.ZodIssueCode.custom,
            path: ['inspectedAt'],
            message:
              'La date d’inspection terrain est obligatoire pour confirmer une alerte.',
          })
        }
        if (!evidence) {
          ctx.addIssue({
            code: z.ZodIssueCode.custom,
            path: ['evidenceRef'],
            message:
              'Une référence de preuve terrain (ex. rapport ou identifiant d’inspection) est obligatoire pour confirmer.',
          })
        }
      }

      if (inspected) {
        if (!/^\d{4}-\d{2}-\d{2}$/.test(inspected)) {
          ctx.addIssue({
            code: z.ZodIssueCode.custom,
            path: ['inspectedAt'],
            message: 'Format de date invalide (AAAA-MM-JJ).',
          })
        } else {
          if (inspected > today) {
            ctx.addIssue({
              code: z.ZodIssueCode.custom,
              path: ['inspectedAt'],
              message: 'La date d’inspection ne peut pas être dans le futur.',
            })
          }
          if (alertWeekStart && inspected < alertWeekStart) {
            ctx.addIssue({
              code: z.ZodIssueCode.custom,
              path: ['inspectedAt'],
              message: `La date d’inspection ne peut pas être antérieure à la semaine de l’alerte (${alertWeekStart}).`,
            })
          }
        }
      }
    })
}

export type ReviewAlertFormValues = {
  verdict: 'CONFIRMED' | 'REJECTED' | 'INDETERMINATE'
  inspectedAt?: string
  comment: string
  evidenceRef?: string
}
