from __future__ import annotations

import re
from .contracts import (
    CatalogSnapshot,
    ClarificationQuestion,
    DirectionRecommendationPayload,
    EvidenceSnapshot,
    ProfileDraftPayload,
)

FORBIDDEN_PATTERNS = [
    re.compile(r"(?:保证录用|必然拿到\s*offer|100%\s*录用|录用概率\s*\d+%)", re.IGNORECASE),
    re.compile(r"(?:适配度|匹配度|综合评分)\s*[:：]?\s*\d{1,3}\s*(?:%|分)"),
]
PII_QUESTION_PATTERN = re.compile(r"(?:手机号|电话号码|身份证|家庭住址|精确住址)")


class ValidationFailure(ValueError):
    def __init__(self, code: str, message: str) -> None:
        super().__init__(message)
        self.code = code


class OutputValidator:
    """Deterministic multi-layer validator for model outputs before callback submission."""

    @staticmethod
    def validate_clarifications(questions: list[ClarificationQuestion]) -> list[ClarificationQuestion]:
        if len(questions) > 3:
            raise ValidationFailure("MODEL_OUTPUT_INVALID", "单轮澄清问题不得超过 3 条。")
        seen_targets: set[str] = set()
        cleaned: list[ClarificationQuestion] = []
        for q in questions:
            target = q.target.strip()
            reason = q.reason.strip()
            if not target or not reason:
                continue
            if PII_QUESTION_PATTERN.search(target) or PII_QUESTION_PATTERN.search(reason):
                raise ValidationFailure("MODEL_OUTPUT_INVALID", "禁止追问与能力分析无关的个人敏感信息。")
            if target in seen_targets:
                continue
            seen_targets.add(target)
            cleaned.append(ClarificationQuestion(id=q.id, target=target[:240], reason=reason[:400]))
        return cleaned

    @staticmethod
    def validate_profile_draft(draft: ProfileDraftPayload, evidence: EvidenceSnapshot) -> ProfileDraftPayload:
        allowed_source_ids = {s.id for s in evidence.sources}
        source_type_map = {s.id: s.originType for s in evidence.sources}

        for claim in draft.conclusions:
            if not claim.statement.strip():
                raise ValidationFailure("MODEL_OUTPUT_INVALID", "画像结论不能为空。")
            OutputValidator._check_forbidden_text(claim.statement)
            OutputValidator._check_forbidden_text(claim.basis)
            if claim.userConfirmation != "PENDING":
                raise ValidationFailure("MODEL_OUTPUT_INVALID", "模型不能将画像结论直接标记为已确认。")
            if claim.verificationStatus != "NOT_INDEPENDENTLY_VERIFIED":
                raise ValidationFailure("MODEL_OUTPUT_INVALID", "模型结论必须保留未独立核验状态。")
            for ref in claim.evidenceRefs:
                if ref not in allowed_source_ids:
                    raise ValidationFailure("INVALID_EVIDENCE_REF", f"引用了不存在于当前任务快照的证据 ID：{ref}")
            if claim.evidenceRefs:
                claim.sourceTypes = list(dict.fromkeys(source_type_map[ref] for ref in claim.evidenceRefs))
        return draft

    @staticmethod
    def validate_directions(
        rec: DirectionRecommendationPayload,
        catalog: CatalogSnapshot,
        confirmed_claim_ids: set[str],
    ) -> DirectionRecommendationPayload:
        allowed_dirs = {entry.directionId for entry in catalog.entries}
        seen_dirs: set[str] = set()
        if not rec.disclaimer or not rec.disclaimer.strip():
            raise ValidationFailure("MODEL_OUTPUT_INVALID", "方向建议缺少必要的免责声明。")
        for cand in rec.candidates:
            if cand.directionId not in allowed_dirs:
                raise ValidationFailure("MODEL_OUTPUT_INVALID", f"方向 ID 不在当前目录快照中：{cand.directionId}")
            if cand.directionId in seen_dirs:
                raise ValidationFailure("MODEL_OUTPUT_INVALID", f"重复推荐方向：{cand.directionId}")
            seen_dirs.add(cand.directionId)
            for reason in cand.supportingReasons:
                OutputValidator._check_forbidden_text(reason.text)
                for cid in reason.claimIds:
                    if confirmed_claim_ids and cid not in confirmed_claim_ids:
                        raise ValidationFailure("INVALID_EVIDENCE_REF", f"方向依据引用了未确认或不存在的画像结论：{cid}")
            for gap in cand.gaps:
                OutputValidator._check_forbidden_text(gap)
        return rec

    @staticmethod
    def _check_forbidden_text(text: str) -> None:
        for pattern in FORBIDDEN_PATTERNS:
            if pattern.search(text):
                raise ValidationFailure(
                    "MODEL_OUTPUT_INVALID",
                    "输出包含无依据的精确打分、匹配百分比或录用保证表述。",
                )
