from __future__ import annotations

from typing import Any, Protocol
import httpx
from .contracts import CatalogSnapshot, EvidenceSnapshot, StepEvent


class ToolsClientProtocol(Protocol):
    async def read_resume_evidence(self, task_id: str, execution_id: str) -> EvidenceSnapshot: ...
    async def read_direction_catalog(self, task_id: str, execution_id: str) -> CatalogSnapshot: ...
    async def send_heartbeat(self, task_id: str, execution_id: str) -> None: ...
    async def submit_step_event(self, task_id: str, event: StepEvent) -> dict[str, Any]: ...


class BackendToolsClient:
    """Whitelisted internal HTTP client: only accesses scoped task endpoints on Java backend."""

    def __init__(self, callback_base_url: str, internal_token: str, timeout: float = 15.0) -> None:
        self._base_url = callback_base_url.rstrip("/")
        self._internal_token = internal_token
        self._timeout = timeout

    def _headers(self, execution_id: str | None = None) -> dict[str, str]:
        headers = {
            "X-Internal-Token": self._internal_token,
            "Content-Type": "application/json",
        }
        if execution_id:
            headers["X-Execution-Id"] = execution_id
        return headers

    async def read_resume_evidence(self, task_id: str, execution_id: str) -> EvidenceSnapshot:
        url = f"{self._base_url}/internal/v1/tasks/{task_id}/evidence"
        async with httpx.AsyncClient(timeout=self._timeout) as client:
            resp = await client.get(url, headers=self._headers(execution_id))
            resp.raise_for_status()
            data = resp.json()["data"]
            return EvidenceSnapshot.model_validate(data)

    async def read_direction_catalog(self, task_id: str, execution_id: str) -> CatalogSnapshot:
        url = f"{self._base_url}/internal/v1/tasks/{task_id}/catalog"
        async with httpx.AsyncClient(timeout=self._timeout) as client:
            resp = await client.get(url, headers=self._headers(execution_id))
            resp.raise_for_status()
            data = resp.json()["data"]
            return CatalogSnapshot.model_validate(data)

    async def send_heartbeat(self, task_id: str, execution_id: str) -> None:
        url = f"{self._base_url}/internal/v1/tasks/{task_id}/heartbeat"
        async with httpx.AsyncClient(timeout=self._timeout) as client:
            resp = await client.post(url, headers=self._headers(execution_id))
            resp.raise_for_status()

    async def submit_step_event(self, task_id: str, event: StepEvent) -> dict[str, Any]:
        url = f"{self._base_url}/internal/v1/tasks/{task_id}/events"
        async with httpx.AsyncClient(timeout=self._timeout) as client:
            resp = await client.post(
                url,
                headers=self._headers(event.executionId),
                json=event.model_dump(mode="json"),
            )
            resp.raise_for_status()
            return resp.json().get("data", {})
