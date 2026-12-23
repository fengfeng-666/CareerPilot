from __future__ import annotations

import hmac
import os
from fastapi import BackgroundTasks, FastAPI, Header, HTTPException
from .contracts import ExecutionRequest
from .tools import BackendToolsClient
from .workflow import AnalysisWorkflowOrchestrator

INTERNAL_TOKEN = os.getenv("INTERNAL_AI_TOKEN", "careerpilot-internal-dev-token")

app = FastAPI(title="CareerPilot AI Service", version="0.1.0")
orchestrator = AnalysisWorkflowOrchestrator()


def _verify_internal_token(provided: str | None) -> None:
    if not provided or not hmac.compare_digest(provided.strip(), INTERNAL_TOKEN.strip()):
        raise HTTPException(
            status_code=401,
            detail={"code": "INTERNAL_AUTH_REQUIRED", "message": "内部服务认证失败。"},
        )


@app.get("/health")
async def health() -> dict[str, str]:
    return {"status": "UP", "service": "careerpilot-ai-service"}


@app.post("/internal/v1/executions", status_code=202)
async def accept_execution(
    request: ExecutionRequest,
    background_tasks: BackgroundTasks,
    x_internal_token: str | None = Header(default=None, alias="X-Internal-Token"),
) -> dict[str, object]:
    _verify_internal_token(x_internal_token)
    accepted = await orchestrator.try_register_execution(request.executionId)
    if not accepted:
        return {
            "accepted": True,
            "duplicate": True,
            "executionId": request.executionId,
            "taskId": request.taskId,
        }
    tools = BackendToolsClient(request.callbackBaseUrl, INTERNAL_TOKEN)
    background_tasks.add_task(orchestrator.execute, request, tools)
    return {
        "accepted": True,
        "duplicate": False,
        "executionId": request.executionId,
        "taskId": request.taskId,
    }
