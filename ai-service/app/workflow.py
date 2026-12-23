from __future__ import annotations

import asyncio
import uuid
from .contracts import ExecutionRequest, StepEvent
from .model_adapter import ModelAdapter, OpenAICompatibleAdapter, RuleAssistedFallbackAdapter
from .tools import ToolsClientProtocol
from .validators import OutputValidator, ValidationFailure


class AnalysisWorkflowOrchestrator:
    """Single constrained workflow orchestrator for CareerPilot AI analysis tasks."""

    def __init__(self) -> None:
        self._active_executions: set[str] = set()
        self._lock = asyncio.Lock()

    async def try_register_execution(self, execution_id: str) -> bool:
        async with self._lock:
            if execution_id in self._active_executions:
                return False
            self._active_executions.add(execution_id)
            return True

    async def release_execution(self, execution_id: str) -> None:
        async with self._lock:
            self._active_executions.discard(execution_id)

    def select_adapter(self, request: ExecutionRequest) -> ModelAdapter:
        if request.modelConfig is not None:
            return OpenAICompatibleAdapter(request.modelConfig)
        return RuleAssistedFallbackAdapter()

    async def execute(
        self,
        request: ExecutionRequest,
        tools: ToolsClientProtocol,
        adapter: ModelAdapter | None = None,
    ) -> StepEvent:
        chosen = adapter or self.select_adapter(request)
        try:
            evidence = await tools.read_resume_evidence(request.taskId, request.executionId)
            await tools.send_heartbeat(request.taskId, request.executionId)

            if request.step in ("LOAD_CATALOG", "BUILD_DIRECTIONS") or request.taskType == "DIRECTION_ONLY":
                catalog = await tools.read_direction_catalog(request.taskId, request.executionId)
                raw_rec = await chosen.build_directions(evidence, catalog)
                confirmed_ids = {
                    str(c.get("id"))
                    for c in (evidence.confirmedProfile.conclusions if evidence.confirmedProfile else [])
                    if c.get("userConfirmation") == "CONFIRMED"
                }
                validated_rec = OutputValidator.validate_directions(raw_rec, catalog, confirmed_ids)
                event = StepEvent(
                    eventId=str(uuid.uuid4()),
                    executionId=request.executionId,
                    step="BUILD_DIRECTIONS",
                    eventType="DIRECTIONS_READY",
                    payload=validated_rec.model_dump(mode="json"),
                )
            else:
                if request.step == "READ_EVIDENCE":
                    questions = OutputValidator.validate_clarifications(await chosen.check_gaps(evidence))
                    if questions:
                        event = StepEvent(
                            eventId=str(uuid.uuid4()),
                            executionId=request.executionId,
                            step="CHECK_GAPS",
                            eventType="CLARIFICATION_REQUIRED",
                            payload={"questions": [q.model_dump(mode="json") for q in questions]},
                        )
                        await tools.submit_step_event(request.taskId, event)
                        return event

                raw_draft = await chosen.build_profile(evidence)
                validated_draft = OutputValidator.validate_profile_draft(raw_draft, evidence)
                event = StepEvent(
                    eventId=str(uuid.uuid4()),
                    executionId=request.executionId,
                    step="BUILD_PROFILE",
                    eventType="PROFILE_DRAFT_READY",
                    payload=validated_draft.model_dump(mode="json"),
                )

            await tools.submit_step_event(request.taskId, event)
            return event
        except ValidationFailure as failure:
            return await self._emit_failure(tools, request, failure.code, str(failure))
        except Exception:
            return await self._emit_failure(
                tools,
                request,
                "MODEL_EXECUTION_FAILED",
                "AI 模型分析执行异常，未保存不完整结果，请稍后重试。",
            )
        finally:
            await self.release_execution(request.executionId)

    @staticmethod
    async def _emit_failure(
        tools: ToolsClientProtocol,
        request: ExecutionRequest,
        code: str,
        safe_message: str,
    ) -> StepEvent:
        event = StepEvent(
            eventId=str(uuid.uuid4()),
            executionId=request.executionId,
            step=request.step,
            eventType="EXECUTION_FAILED",
            payload={"code": code, "safeMessage": safe_message},
        )
        try:
            await tools.submit_step_event(request.taskId, event)
        except Exception:
            pass
        return event
