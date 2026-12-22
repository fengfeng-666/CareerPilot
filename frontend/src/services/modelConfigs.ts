import { accountRequest } from "../auth";

export interface ModelConfig {
  id: string;
  name: string;
  provider: string;
  baseUrl: string;
  modelName: string;
  timeoutSeconds: number;
  maxRetries: number;
  enabled: boolean;
  rowVersion: number;
  hasApiKey: boolean;
  keyHint: string;
}

export interface ModelConfigDraft {
  name: string;
  provider: string;
  baseUrl: string;
  modelName: string;
  timeoutSeconds: number;
  maxRetries: number;
  enabled: boolean;
  apiKey: string;
  clearApiKey: boolean;
}

export interface ModelConfigInput extends Omit<ModelConfigDraft, "apiKey"> {
  apiKey: string | null;
  expectedRowVersion?: number;
}

const INVISIBLE_TEXT_NOISE = /[\u0000-\u001F\u007F-\u009F\u200B-\u200D\uFEFF]/g;
const ISO_CONTROL_CHARS = /[\u0000-\u001F\u007F-\u009F]/;

export function sanitizeModelConfigText(value: string): string {
  return value.replace(INVISIBLE_TEXT_NOISE, "").trim();
}

export function hasControlChars(value: string): boolean {
  return ISO_CONTROL_CHARS.test(value);
}

export function normalizeModelConfigDraft(draft: ModelConfigDraft): ModelConfigDraft {
  return {
    ...draft,
    name: sanitizeModelConfigText(draft.name),
    baseUrl: sanitizeModelConfigText(draft.baseUrl),
    modelName: sanitizeModelConfigText(draft.modelName),
  };
}

export async function listModelConfigs(): Promise<ModelConfig[]> {
  const result = await accountRequest<{ items: ModelConfig[] }>("/model-configs");
  if (!Array.isArray(result?.items)) throw new Error("配置列表响应不完整，请重新读取。");
  return result.items;
}

export const createModelConfig = (input: ModelConfigInput) =>
  accountRequest<ModelConfig>("/model-configs", "POST", input);

export const updateModelConfig = (id: string, input: ModelConfigInput & { expectedRowVersion: number }) =>
  accountRequest<ModelConfig>(`/model-configs/${encodeURIComponent(id)}`, "PATCH", input);

export const deleteModelConfig = (id: string, expectedRowVersion: number) =>
  accountRequest<{ id: string; deleted: boolean }>(
    `/model-configs/${encodeURIComponent(id)}?expectedRowVersion=${expectedRowVersion}`, "DELETE",
  );
