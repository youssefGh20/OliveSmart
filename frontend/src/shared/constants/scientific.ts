import type { AlertStatus, AnalysisStatus, RoleName } from '@/shared/types/domain'

export const DETECTOR_LABELS: Record<string, string> = {
  seasonal_zscore: 'Z-score saisonnier',
  isolation_forest: 'Isolation Forest',
  one_class_svm: 'One-Class SVM',
  dense_autoencoder: 'Auto-encodeur dense',
  lstm_autoencoder: 'Auto-encodeur LSTM',
  xgboost_no_weather: 'XGBoost sans météo',
  xgboost_with_weather: 'XGBoost + météo',
}

export const DETECTOR_SHORT_LABELS: Record<string, string> = {
  seasonal_zscore: 'Z-score sais.',
  isolation_forest: 'Iso. Forest',
  one_class_svm: 'One-Class SVM',
  dense_autoencoder: 'AE dense',
  lstm_autoencoder: 'AE LSTM',
  xgboost_no_weather: 'XGB sans météo',
  xgboost_with_weather: 'XGB + météo',
}

export const PREDICTOR_LABELS: Record<string, string> = {
  seasonal_median: 'Médiane saisonnière',
  persistence: 'Persistance (référence prédictive)',
  xgboost_no_weather: 'XGBoost sans météo',
  xgboost_with_weather: 'XGBoost + météo',
}

export const PREDICTOR_SHORT_LABELS: Record<string, string> = {
  seasonal_median: 'Médiane sais.',
  persistence: 'Persistance',
  xgboost_no_weather: 'XGB sans météo',
  xgboost_with_weather: 'XGB + météo',
}

export const SPLIT_LABELS: Record<string, string> = {
  heldout: 'Réserve spatiale',
  held_out: 'Réserve spatiale',
  fit_region: 'Zone d’ajustement',
  all: 'Ensemble des pixels',
  test: 'Évaluation (test)',
}

export const ANALYSIS_STATUS_LABELS: Record<AnalysisStatus, string> = {
  QUEUED: 'En attente',
  RUNNING: 'En cours',
  COMPLETED: 'Terminée',
  FAILED: 'Échouée',
}

export const ALERT_STATUS_LABELS: Record<AlertStatus, string> = {
  OPEN: 'À examiner',
  CONFIRMED: 'Confirmée',
  REJECTED: 'Rejetée',
  INDETERMINATE: 'Indéterminée',
}

export const ROLE_LABELS: Record<RoleName, string> = {
  ADMIN: 'Administrateur',
  AGRONOME: 'Agronome',
  LECTEUR: 'Lecteur',
}

export const ABSTENTION_REASON_LABELS: Record<string, string> = {
  INVALID_TARGET_WEEK: 'Observation cible invalide (nuages / masque qualité)',
  INSUFFICIENT_OBSERVATIONS: 'Historique insuffisant dans la fenêtre de 6 semaines',
  MISSING_TARGET: 'Observation absente pour la semaine cible',
  MISSING_WEATHER: 'Données météorologiques indisponibles',
}

export function getDetectorLabel(id: string): string {
  return DETECTOR_LABELS[id] ?? id
}

export function getDetectorShortLabel(id: string): string {
  return DETECTOR_SHORT_LABELS[id] ?? getDetectorLabel(id)
}

export function getPredictorLabel(id: string): string {
  return PREDICTOR_LABELS[id] ?? id
}

export function getPredictorShortLabel(id: string): string {
  return PREDICTOR_SHORT_LABELS[id] ?? getPredictorLabel(id)
}

export function getSplitLabel(split: string): string {
  if (!split) return '—'
  return SPLIT_LABELS[split.trim().toLowerCase()] ?? SPLIT_LABELS[split] ?? split
}

/**
 * Maps vegetation index values (NDVI/NDRE/NDWI/SAVI) into a clear, colorblind-aware
 * agricultural palette. Returns neutral gray when value is null/invalid.
 */
export function vegetationColor(
  value: number | null | undefined,
  indexName: 'ndvi' | 'ndre' | 'ndwi' | 'savi',
): string {
  if (value === null || value === undefined || Number.isNaN(value)) {
    return '#94A3B8'
  }
  if (indexName === 'ndwi') {
    if (value < -0.2) return '#B45309'
    if (value < 0.0) return '#D97706'
    if (value < 0.15) return '#65A30D'
    if (value < 0.3) return '#0D9488'
    return '#0369A1'
  }
  if (indexName === 'ndre') {
    if (value < 0.1) return '#DC2626'
    if (value < 0.2) return '#D97706'
    if (value < 0.3) return '#84A955'
    if (value < 0.42) return '#426B45'
    return '#203D2B'
  }
  // NDVI & SAVI
  if (value < 0.15) return '#DC2626'
  if (value < 0.28) return '#D97706'
  if (value < 0.42) return '#8BA86B'
  if (value < 0.58) return '#426B45'
  return '#203D2B'
}
