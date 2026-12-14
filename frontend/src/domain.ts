export type StudyStatus = "IN_STUDY" | "GRADUATED" | "OTHER" | "UNKNOWN";
export interface Education { id: string; school: string; major: string; degree: string; studyStatus: StudyStatus; startDate: string | null; endDate: string | null }
export interface Skill { id: string; name: string; selfReportedLevel: string; practiceDescription: string }
export interface Project { id: string; name: string; goal: string; role: string; technologies: string[]; work: string; outcomes: string[] }
export interface Experience { id: string; type: string; organization: string; role: string; work: string; outcomes: string[]; startDate: string | null; endDate: string | null }
export interface ResumeLink { id: string; label: string; url: string }
export interface ResumeContent {
  basic: { displayName: string; contact: { email: string | null; phone: string | null } };
  education: Education[]; skills: Skill[]; projects: Project[]; experiences: Experience[]; links: ResumeLink[];
}
export type SourceType = "FILE_EXTRACT" | "USER_INPUT" | "USER_CORRECTION" | "CLARIFICATION";
export interface Source { id: string; originType: SourceType; text: string; locator: string; derivedFromSourceIds: string[] }
export interface ResumeVersion {
  id: string; resumeId: string; versionNo: number; content: ResumeContent; sources: Source[]; createdAt: string;
}
export interface ResumeResource { id: string; currentVersionId: string; rowVersion: number }
export type TaskStatus = "QUEUED" | "RUNNING" | "WAITING_INPUT" | "WAITING_CONFIRMATION" | "SUCCEEDED" | "FAILED" | "CANCELLED";
export interface AnalysisTask {
  id: string; type: "FULL_ANALYSIS" | "DIRECTION_ONLY"; resumeVersionId: string; inputProfileVersionId: string | null;
  status: TaskStatus; step: string; rowVersion: number; isStale: boolean;
  clarificationRoundId: string | null; draftProfileVersionId: string | null; recommendationId: string | null;
  failureCode: string | null; safeMessage: string | null; retryOfTaskId: string | null;
}
export interface Question { id: string; target: string; reason: string }
export interface Clarification { id: string; taskId: string; questions: Question[] }
export interface Answer { questionId: string; answerText: string; answerStatus: "ANSWERED" | "UNKNOWN" }
export interface Claim {
  id: string; category: string; statement: string; basis: string; evidenceRefs: string[]; sourceTypes: SourceType[];
  isInference: boolean; userConfirmation: "PENDING" | "CONFIRMED" | "REJECTED";
  verificationStatus: "NOT_INDEPENDENTLY_VERIFIED";
}
export interface Preferences { interests: string[]; locationPreference: string | null; jobIntent: string | null }
export interface Profile {
  id: string; resumeVersionId: string; previousVersionId: string | null; status: "DRAFT" | "CONFIRMED";
  conclusions: Claim[]; preferences: Preferences; unknowns: string[]; sources: Source[];
  currentConfirmedProfileVersionId: string | null; profileHeadRowVersion: number; isStale: boolean;
}
export interface Direction {
  directionId: string; version: string; name: string; description: string; requirements: string[];
  references: { title: string; url: string | null }[]; referenceStatus: "DOCUMENTED_REFERENCE" | "NEEDS_VERIFICATION";
}
export interface Catalog { id: string; entries: Direction[] }
export interface Candidate { directionId: string; supportingReasons: { text: string; claimIds: string[] }[]; gaps: string[]; unknowns: string[] }
export interface Recommendation { id: string; profileVersionId: string; catalogSnapshotId: string; candidates: Candidate[]; emptyReason: string | null; disclaimer: string; isStale: boolean }
export interface Selection { id: string; profileVersionId: string; catalogSnapshotId: string; recommendationId: string; decision: "SELECTED" | "DECLINED" | "DEFERRED"; selectedDirectionIds: string[] }
export interface ImportResource { id: string; status: "UPLOADED" | "PARSING" | "READY" | "FAILED" | "CONFIRMED"; rowVersion: number; content: ResumeContent | null; sources: Source[]; safeMessage: string | null; fieldSources?: Record<string, string[]> }
export interface Deletion { id: string; status: "PENDING" | "RUNNING" | "COMPLETED" | "FAILED"; safeMessage: string | null }
export interface Notice { version: string; purpose: string; provider: string; retention: string }
export interface Workspace {
  capabilities?: { resume: boolean; modelConfig: boolean; analysis: boolean; resumeImport: boolean };
  resume: ResumeResource | null; versions: ResumeVersion[]; tasks: AnalysisTask[];
  import: ImportResource | null; profile: Profile | null; clarification: Clarification | null;
  catalog: Catalog | null; recommendation: Recommendation | null; selection: Selection | null; deletion: Deletion | null;
}
export interface WriteOptions { key: string; expectedVersion?: number; expectedRowVersion?: number }
export interface Gateway {
  reset?(): void;
  mode: "demo" | "api";
  load(signal?: AbortSignal): Promise<Workspace>;
  saveResume(content: ResumeContent, options: WriteOptions): Promise<void>;
  startImport(file: File | null, options: WriteOptions): Promise<void>;
  confirmImport(content: ResumeContent, options: WriteOptions): Promise<void>;
  getNotice(): Promise<Notice>;
  consent(version: string, options: WriteOptions): Promise<void>;
  startAnalysis(type: AnalysisTask["type"], options: WriteOptions): Promise<void>;
  answer(answers: Answer[], options: WriteOptions): Promise<void>;
  cancel(options: WriteOptions): Promise<void>;
  retry(options: WriteOptions): Promise<void>;
  reviseProfile(conclusions: Claim[], preferences: Preferences, options: WriteOptions): Promise<void>;
  confirmProfile(options: WriteOptions): Promise<void>;
  select(decision: Selection["decision"], ids: string[], options: WriteOptions): Promise<void>;
  deleteData(options: WriteOptions): Promise<void>;
}
export class ApiError extends Error {
  constructor(public code: string, message: string, public retryable = false) { super(message); this.name = "ApiError"; }
}
export const emptyContent = (): ResumeContent => ({
  basic: { displayName: "", contact: { email: null, phone: null } }, education: [], skills: [], projects: [], experiences: [], links: [],
});
export const emptyWorkspace = (): Workspace => ({ resume: null, versions: [], tasks: [], import: null, profile: null, clarification: null, catalog: null, recommendation: null, selection: null, deletion: null });
export const newId = () => crypto.randomUUID();
export const latestVersion = (workspace: Workspace) => workspace.versions.find(v => v.id === workspace.resume?.currentVersionId) ?? null;
export const latestTask = (workspace: Workspace) => workspace.tasks.at(-1) ?? null;
