import { z } from 'zod'

export const createAnalysisSchema = z
  .object({
    datasetVersion: z.string().min(1, 'Veuillez sélectionner un jeu de données READY.'),
    modelVersion: z.string().min(1, 'Veuillez sélectionner une version de modèle.'),
    fromYear: z
      .number({ message: 'L’année de début doit être un nombre.' })
      .int('L’année de début doit être un entier.')
      .min(1900, 'Année invalide.')
      .max(2100, 'Année invalide.'),
    fromWeek: z
      .number({ message: 'La semaine de début doit être un nombre.' })
      .int('La semaine de début doit être un entier.')
      .min(1, 'Semaine comprise entre 1 et 52.')
      .max(52, 'Semaine comprise entre 1 et 52.'),
    toYear: z
      .number({ message: 'L’année de fin doit être un nombre.' })
      .int('L’année de fin doit être un entier.')
      .min(1900, 'Année invalide.')
      .max(2100, 'Année invalide.'),
    toWeek: z
      .number({ message: 'La semaine de fin doit être un nombre.' })
      .int('La semaine de fin doit être un entier.')
      .min(1, 'Semaine comprise entre 1 et 52.')
      .max(52, 'Semaine comprise entre 1 et 52.'),
  })
  .refine(
    (data) =>
      data.toYear > data.fromYear ||
      (data.toYear === data.fromYear && data.toWeek >= data.fromWeek),
    {
      message: 'La fin de période doit être postérieure ou égale au début.',
      path: ['toWeek'],
    },
  )

export type CreateAnalysisFormValues = z.infer<typeof createAnalysisSchema>
