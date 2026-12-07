import { createDemoGateway } from "./demo";
import { createHttpGateway } from "./http";

const mode = import.meta.env.VITE_DATA_MODE ?? "demo";
if (!["demo", "api"].includes(mode)) throw new Error("VITE_DATA_MODE must be demo or api.");
export const gateway = mode === "api" ? createHttpGateway(import.meta.env.VITE_API_BASE ?? "/api/v1") : createDemoGateway();
