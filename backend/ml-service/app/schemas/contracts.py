from typing import Any, Optional
from pydantic import BaseModel, Field


class ModelManifestDto(BaseModel):
    """Exact match for Analysis Service MlModelRegistryClient.ModelManifest."""

    modelVersion: str
    manifestChecksum: str
    description: str
    requiresWeather: bool
    minHistoryYears: int
    detectorIds: list[str]
    predictorIds: list[str]
    rawManifestJson: str


class EventEnvelopeDto(BaseModel):
    eventId: str
    eventType: str
    schemaVersion: str
    occurredAt: str
    correlationId: str
    producer: str
    payload: dict[str, Any]


class AnalysisRequestedPayload(BaseModel):
    runId: str
    areaId: str
    datasetVersion: str
    modelVersion: str
    manifestChecksum: str
    fromYear: int
    fromWeek: int
    toYear: int
    toWeek: int
    attemptNumber: int = 1


class DetectorScoreItem(BaseModel):
    modelId: str
    score: Optional[float] = None
    threshold: Optional[float] = None
    flagged: Optional[bool] = None


class PredictorValueItem(BaseModel):
    predictorId: str
    ndviPredicted: Optional[float] = None
    ndviObserved: Optional[float] = None


class PixelWeekBatchItem(BaseModel):
    pixelId: str
    year: int
    week: int
    weekStart: str
    longitude: float
    latitude: float
    evaluable: bool
    abstentionReason: Optional[str] = None
    consensus: Optional[int] = None
    priority: Optional[str] = None
    scores: list[DetectorScoreItem] = Field(default_factory=list)
    predictions: list[PredictorValueItem] = Field(default_factory=list)


class SubmitBatchPayload(BaseModel):
    attemptId: str
    leaseToken: str
    checksum: str
    progress: Optional[int] = None
    records: list[PixelWeekBatchItem]


class MetricItem(BaseModel):
    metricName: str
    modelId: str
    period: str
    split: str
    value: Optional[float] = None
    sampleCount: int


class CompleteRunPayload(BaseModel):
    attemptId: str
    leaseToken: str
    expectedBatchCount: int
    expectedRecordCount: int
    metrics: list[MetricItem] = Field(default_factory=list)


class FailRunPayload(BaseModel):
    attemptId: str
    leaseToken: str
    errorCode: str
    errorMessage: Optional[str] = None
    retryable: bool = False
