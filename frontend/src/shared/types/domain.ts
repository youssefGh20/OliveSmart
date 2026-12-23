// Exact TypeScript contracts matching the OliveSmart Spring Boot microservices DTOs.

export type RoleName = 'ADMIN' | 'AGRONOME' | 'LECTEUR'

// --- Auth Service ---

export interface UserProfile {
  id: string
  firstName: string
  lastName: string
  email: string
  enabled: boolean
  roles: RoleName[]
  areaIds: string[]
  createdAt: string
  updatedAt: string
}

export interface AuthPagedResponse<T> {
  items: T[]
  page: number
  size: number
  totalElements: number
  totalPages: number
}

export interface CreateUserPayload {
  firstName: string
  lastName: string
  email: string
  password: string
  roles: RoleName[]
}

export interface UpdateUserRolesPayload {
  roles: RoleName[]
}

export interface UpdateUserStatusPayload {
  enabled: boolean
}

export interface StudyAreaGrant {
  id: string
  userId: string
  areaId: string
  createdAt: string
}

// --- Observation Service ---

export interface StudyAreaSummary {
  id: string
  name: string
}

export interface DatasetSummary {
  id: string
  areaId: string
  status: string
  rows: number
  validRows: number
  pixels: number
  fromYear: number | null
  toYear: number | null
  sha256: string | null
}

export interface YearStatistics {
  year: number
  expectedObservations: number
  observations: number
  validObservations: number
  invalidObservations: number
  missingObservations: number
  validRatePercent: number | null
  meanNdvi: number | null
}

export interface DatasetStatistics {
  datasetVersion: string
  areaId: string
  status: string
  fromYear: number
  toYear: number
  pixels: number
  expectedObservations: number
  observations: number
  validObservations: number
  invalidObservations: number
  missingObservations: number
  validRatePercent: number | null
  coverageRatePercent: number | null
  acquisitionLogRows: number
  weatherDays: number
  yearly: YearStatistics[]
}

export interface ImportStatus {
  id: string
  datasetVersionId: string | null
  areaId: string
  status: string
  datasetStatus: string | null
  rows: number
  validRows: number
  pixels: number
  fromYear: number | null
  toYear: number | null
  errorCode: string | null
  errorMessage: string | null
}

export interface WeatherImportResult {
  datasetVersion: string
  parentDatasetVersion: string
  areaId: string
  status: string
  sha256: string
  weatherSha256: string
  weatherDays: number
  fromDate: string | null
  toDate: string | null
  sources: string[]
  createdNewVersion: boolean
}

export interface ObservationPixelProperties {
  pixelId: string
  sourcePixelId: string | null
  sceneDate: string | null
  ndvi: number | null
  ndre: number | null
  ndwi: number | null
  savi: number | null
  valid: boolean
}

export interface ObservationGeoJsonFeature {
  type: 'Feature'
  id: string
  geometry: {
    type: 'Point'
    coordinates: [number, number] // [longitude, latitude]
  }
  properties: ObservationPixelProperties
}

export interface ObservationGeoJsonPage {
  type: 'FeatureCollection'
  datasetVersion: string
  year: number
  week: number
  weekStart: string
  count: number
  nextCursor: string | null
  features: ObservationGeoJsonFeature[]
}

export interface PixelObservationPoint {
  year: number
  week: number
  weekStart: string
  sceneDate: string | null
  ndvi: number | null
  ndre: number | null
  ndwi: number | null
  savi: number | null
  valid: boolean
}

export interface PixelSeriesPage {
  items: PixelObservationPoint[]
  nextCursor: number | null
}

// --- Analysis Service ---

export type AnalysisStatus = 'QUEUED' | 'RUNNING' | 'COMPLETED' | 'FAILED'

export interface ModelManifest {
  modelVersion: string
  manifestChecksum: string
  description: string
  requiresWeather: boolean
  minHistoryYears: number
  detectorIds: string[]
  predictorIds: string[]
}

export interface CreateAnalysisPayload {
  areaId: string
  datasetVersion: string
  modelVersion: string
  fromYear: number
  fromWeek: number
  toYear: number
  toWeek: number
}

export interface AnalysisRun {
  id: string
  areaId: string
  datasetVersion: string
  modelVersion: string
  modelManifestId: string
  manifestChecksum: string
  requestedBy: string
  fromYear: number
  fromWeek: number
  toYear: number
  toWeek: number
  status: AnalysisStatus
  progress: number
  maxAttempts: number
  errorCode: string | null
  errorMessage: string | null
  createdAt: string
  startedAt: string | null
  completedAt: string | null
}

export interface AnalysisPagedResponse<T> {
  content: T[]
  page: number
  size: number
  totalElements: number
  totalPages: number
}

export interface DetectorScore {
  modelId: string
  score: number | null
  threshold: number | null
  flagged: boolean | null
}

export interface PredictorValue {
  predictorId: string
  ndviPredicted: number | null
  ndviObserved: number | null
}

export interface AnalysisMetric {
  metricName: string
  modelId: string
  period: string
  split: string
  value: number | null
  sampleCount: number
}

export interface AnalysisPixelProperties {
  pixelId: string
  evaluable: boolean
  abstentionReason: string | null
  consensus: number | null
  priority: string | null
  scores: Record<string, DetectorScore>
  predictions: Record<string, PredictorValue>
}

export interface AnalysisGeoJsonFeature {
  type: 'Feature'
  id: string
  geometry: {
    type: 'Point'
    coordinates: [number, number]
  }
  properties: AnalysisPixelProperties
}

export interface AnalysisGeoJsonPage {
  type: 'FeatureCollection'
  analysisId: string
  datasetVersion: string
  year: number
  week: number
  weekStart: string
  count: number
  nextCursor: string | null
  features: AnalysisGeoJsonFeature[]
}

export interface PixelTimelinePoint {
  year: number
  week: number
  weekStart: string
  longitude: number
  latitude: number
  evaluable: boolean
  abstentionReason: string | null
  consensus: number | null
  priority: string | null
  scores: DetectorScore[]
  predictions: PredictorValue[]
}

export interface PixelTimelineResponse {
  analysisId: string
  pixelId: string
  count: number
  points: PixelTimelinePoint[]
}

// --- Alert Service ---

export type AlertStatus = 'OPEN' | 'CONFIRMED' | 'REJECTED' | 'INDETERMINATE'
export type ReviewVerdict = 'CONFIRMED' | 'REJECTED' | 'INDETERMINATE'

export interface AlertSummary {
  id: string
  runId: string
  areaId: string
  pixelId: string
  weekStart: string
  longitude: number
  latitude: number
  severity: string
  status: AlertStatus
  revision: number
  createdAt: string
}

export interface AlertReview {
  id: string
  reviewerId: string
  verdict: ReviewVerdict
  inspectedAt: string | null
  comment: string
  evidenceRef: string | null
  createdAt: string
}

export interface AlertDetail extends AlertSummary {
  reviews: AlertReview[]
}

export interface AlertPageResponse {
  items: AlertSummary[]
  count: number
  nextCursor: string | null
}

export interface AlertStats {
  areaId: string
  runId: string | null
  from: string | null
  to: string | null
  total: number
  open: number
  confirmed: number
  rejected: number
  indeterminate: number
}

export interface ReviewAlertPayload {
  verdict: ReviewVerdict
  inspectedAt?: string | null
  comment: string
  evidenceRef?: string | null
  expectedRevision: number
}
