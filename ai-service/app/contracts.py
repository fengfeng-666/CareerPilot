from __future__ import annotations

from typing import Any, Literal
from pydantic import BaseModel, Field


class ModelConfigPayload(BaseModel):
    provider: Literal["OPENAI_COMPATIBLE"] = "OPENAI_COMPATIBLE"
    baseUrl: str
    modelName: str
    apiKey: str
    timeoutSeconds: int = Field(default=30, ge=5, le=120)
    maxRetries: int = Field(default=1, ge=0, le=3)


class ExecutionRequest(BaseModel):
    taskId: str
    executionId: str
    taskType: Literal["FULL_ANALYSIS", "DIRECTION_ONLY"]
    step: str
    callbackBaseUrl: str
    modelConfig: ModelConfigPayload | None = None


class EvidenceSource(BaseModel):
    id: str
    originType: Literal["FILE_EXTRACT", "USER_INPUT", "USER_CORRECTION", "CLARIFICATION"]
    text: str
    locator: str
    derivedFromSourceIds: list[str] = Field(default_factory=list)


class ConfirmedProfileSnapshot(BaseModel):
    id: str
    conclusions: list[dict[str, Any]] = Field(default_factory=list)
    preferences: dict[str, Any] = Field(default_factory=dict)
    unknowns: list[str] = Field(default_factory=list)


class EvidenceSnapshot(BaseModel):
    taskId: str
    executionId: str
    step: str
    clarificationRounds: int = 0
    resumeContent: dict[str, Any]
    sources: list[EvidenceSource] = Field(default_factory=list)
    confirmedProfile: ConfirmedProfileSnapshot | None = None


class CatalogReference(BaseModel):
    title: str
    url: str | None = None


class CatalogEntry(BaseModel):
    directionId: str
    version: str
    name: str
    description: str
    requirements: list[str] = Field(default_factory=list)
    references: list[CatalogReference] = Field(default_factory=list)
    referenceStatus: Literal["DOCUMENTED_REFERENCE", "NEEDS_VERIFICATION"]


class CatalogSnapshot(BaseModel):
    id: str
    version: str = "2026.12"
    entries: list[CatalogEntry] = Field(default_factory=list)


class ClarificationQuestion(BaseModel):
    id: str
    target: str
    reason: str


class ProfileConclusion(BaseModel):
    id: str
    category: str
    statement: str
    basis: str
    evidenceRefs: list[str] = Field(default_factory=list)
    sourceTypes: list[Literal["FILE_EXTRACT", "USER_INPUT", "USER_CORRECTION", "CLARIFICATION"]] = Field(
        default_factory=lambda: ["USER_INPUT"]
    )
    isInference: bool = True
    userConfirmation: Literal["PENDING"] = "PENDING"
    verificationStatus: Literal["NOT_INDEPENDENTLY_VERIFIED"] = "NOT_INDEPENDENTLY_VERIFIED"


class ProfileDraftPayload(BaseModel):
    conclusions: list[ProfileConclusion] = Field(default_factory=list)
    unknowns: list[str] = Field(default_factory=list)


class SupportingReason(BaseModel):
    text: str
    claimIds: list[str] = Field(default_factory=list)


class DirectionCandidate(BaseModel):
    directionId: str
    supportingReasons: list[SupportingReason] = Field(default_factory=list)
    gaps: list[str] = Field(default_factory=list)
    unknowns: list[str] = Field(default_factory=list)


class DirectionRecommendationPayload(BaseModel):
    candidates: list[DirectionCandidate] = Field(default_factory=list)
    emptyReason: str | None = None
    disclaimer: str = "职业方向建议仅基于当前已确认简历与补充证据生成，用于探索参考，不构成录用保证或职业定论。"


class StepEvent(BaseModel):
    eventId: str
    executionId: str
    step: str
    eventType: Literal[
        "CLARIFICATION_REQUIRED",
        "PROFILE_DRAFT_READY",
        "DIRECTIONS_READY",
        "EXECUTION_FAILED",
    ]
    schemaVersion: str = "0.1"
    payload: dict[str, Any]
