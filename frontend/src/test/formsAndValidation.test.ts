import { describe, expect, it } from 'vitest'
import { buildReviewAlertSchema } from '@/features/alerts/schemas/reviewAlertSchema'
import { createAnalysisSchema } from '@/features/analyses/schemas/createAnalysisSchema'

describe('Alert Review Validation Schema', () => {
  const schema = buildReviewAlertSchema('2024-04-15', '2026-12-22')

  it('rejects CONFIRMED without inspectedAt or evidenceRef', () => {
    const missingBoth = schema.safeParse({
      verdict: 'CONFIRMED',
      comment: 'Stress hydrique observé sur site.',
    })
    expect(missingBoth.success).toBe(false)

    const missingEvidence = schema.safeParse({
      verdict: 'CONFIRMED',
      inspectedAt: '2024-04-18',
      comment: 'Stress hydrique observé sur site.',
      evidenceRef: '   ',
    })
    expect(missingEvidence.success).toBe(false)
  })

  it('rejects impossible inspection dates (before alert weekStart or in the future)', () => {
    const beforeWeek = schema.safeParse({
      verdict: 'CONFIRMED',
      inspectedAt: '2024-04-10',
      evidenceRef: 'inspection-001',
      comment: 'Inspection terrain antérieure impossible.',
    })
    expect(beforeWeek.success).toBe(false)

    const futureDate = schema.safeParse({
      verdict: 'CONFIRMED',
      inspectedAt: '2027-01-05',
      evidenceRef: 'inspection-002',
      comment: 'Inspection future impossible.',
    })
    expect(futureDate.success).toBe(false)
  })

  it('rejects short/blank comments and accepts valid CONFIRMED and REJECTED reviews', () => {
    const shortComment = schema.safeParse({
      verdict: 'REJECTED',
      comment: 'ok',
    })
    expect(shortComment.success).toBe(false)

    const validConfirmed = schema.safeParse({
      verdict: 'CONFIRMED',
      inspectedAt: '2024-04-18',
      evidenceRef: 'inspection-001',
      comment: 'Inspection terrain réalisée : symptômes compatibles observés.',
    })
    expect(validConfirmed.success).toBe(true)

    const validRejected = schema.safeParse({
      verdict: 'REJECTED',
      comment: 'Artefact nuageux confirmé lors de la vérification visuelle.',
    })
    expect(validRejected.success).toBe(true)
  })
})

describe('Analysis Form Validation Schema', () => {
  it('validates week bounds (1..52) and chronological ordering', () => {
    expect(
      createAnalysisSchema.safeParse({
        datasetVersion: '1fbe60a3-1301-45be-8da6-b7ada8743f0b',
        modelVersion: 'V5',
        fromYear: 2024,
        fromWeek: 6,
        toYear: 2024,
        toWeek: 52,
      }).success,
    ).toBe(true)

    expect(
      createAnalysisSchema.safeParse({
        datasetVersion: '1fbe60a3-1301-45be-8da6-b7ada8743f0b',
        modelVersion: 'V5',
        fromYear: 2024,
        fromWeek: 0,
        toYear: 2024,
        toWeek: 52,
      }).success,
    ).toBe(false)

    expect(
      createAnalysisSchema.safeParse({
        datasetVersion: '1fbe60a3-1301-45be-8da6-b7ada8743f0b',
        modelVersion: 'V5',
        fromYear: 2024,
        fromWeek: 20,
        toYear: 2024,
        toWeek: 10,
      }).success,
    ).toBe(false)
  })
})
