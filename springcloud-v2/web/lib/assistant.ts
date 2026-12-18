/**
 * 全局智能体 API 封装（计划四 assistant 定稿合同：AssistantController）。
 * 路径前缀 /api/v2 由 lib/api.ts 统一拼接。
 * 定稿要点：
 * - 确认端点为 /sessions/{sessionId}/actions/{actionId}/confirm（无 body），无 DELETE 会话端点；
 * - MessageView.toolCalls：user 恒为 null，assistant 为 { rounds, calls[] } 对象，calls 各键恒存在；
 * - 确认失败仍返回 HTTP 200，按 status / result.ok 判定成败。
 */
import { asArray, asRecord, get, post, toEpochSeconds } from "./api";
import { newRequestId, numOf, recArray, strOf } from "./career";

export interface AssistantSession {
  id: string;
  title: string;
  createdAt: number;
  updatedAt: number;
}

/** 确认卡片预览（仅 create_mock_interview 非 null） */
export interface MockInterviewPreview {
  type: string;
  interviewTitle: string;
  scenarioId: string | null;
  application: {
    id: string;
    companyName: string;
    positionTitle: string;
    status: string;
  } | null;
  round: {
    id: string;
    roundType: string;
    scheduledAt: number | null;
    status: string;
  } | null;
  quotaNote: string;
}

export interface AssistantToolCall {
  seq: number;
  name: string;
  arguments: Record<string, unknown>;
  ok: boolean;
  summary: string;
  durationMs: number;
  pendingActionId: string | null;
  preview: MockInterviewPreview | null;
}

export interface AssistantToolCalls {
  rounds: number;
  calls: AssistantToolCall[];
}

export interface AssistantMessage {
  id: string;
  role: "user" | "assistant";
  content: string;
  toolCalls: AssistantToolCalls | null;
  createdAt: number;
}

export interface ConfirmError {
  code: string;
  message: string;
}

export interface ActionConfirmView {
  actionId: string;
  status: "EXECUTED" | "FAILED";
  toolName: string;
  result: Record<string, unknown> | null;
  error: ConfirmError | null;
}

export interface SendMessageResult {
  session: AssistantSession | null;
  userMessage: AssistantMessage | null;
  assistantMessage: AssistantMessage | null;
}

/** 后端注册的 8 个工具名（定稿合同） */
export const ASSISTANT_TOOLS = [
  "search_knowledge",
  "get_position",
  "get_resume_profile",
  "get_application_status",
  "generate_question_set",
  "recommend_questions",
  "create_mock_interview",
  "generate_briefing",
] as const;

export const TOOL_LABEL: Record<string, string> = {
  search_knowledge: "检索知识库",
  get_position: "查询岗位",
  get_resume_profile: "读取简历画像",
  get_application_status: "查询申请进度",
  generate_question_set: "生成题组",
  recommend_questions: "推荐练习题",
  create_mock_interview: "创建模拟面试",
  generate_briefing: "生成面试前情提要",
};

function nullableText(value: unknown): string | null {
  return typeof value === "string" && value ? value : null;
}

export function normalizeSession(raw: unknown): AssistantSession | null {
  const r = asRecord(raw);
  const id = strOf(r.id);
  if (!id) return null;
  return {
    id,
    title: strOf(r.title),
    createdAt: toEpochSeconds(r.createdAt) ?? 0,
    updatedAt: toEpochSeconds(r.updatedAt) ?? 0,
  };
}

export function normalizePreview(raw: unknown): MockInterviewPreview | null {
  if (!raw || typeof raw !== "object") return null;
  const r = asRecord(raw);
  const app = r.application && typeof r.application === "object" ? asRecord(r.application) : null;
  const round = r.round && typeof r.round === "object" ? asRecord(r.round) : null;
  return {
    type: strOf(r.type),
    interviewTitle: strOf(r.interviewTitle),
    scenarioId: nullableText(r.scenarioId),
    application: app
      ? {
          id: strOf(app.id),
          companyName: strOf(app.companyName),
          positionTitle: strOf(app.positionTitle),
          status: strOf(app.status),
        }
      : null,
    round: round
      ? {
          id: strOf(round.id),
          roundType: strOf(round.roundType),
          scheduledAt: toEpochSeconds(round.scheduledAt),
          status: strOf(round.status),
        }
      : null,
    quotaNote: strOf(r.quotaNote),
  };
}

export function normalizeToolCall(raw: unknown, index = 0): AssistantToolCall {
  const r = asRecord(raw);
  return {
    seq: numOf(r.seq, index),
    name: strOf(r.name),
    arguments: asRecord(r.arguments),
    ok: r.ok === true,
    summary: strOf(r.summary),
    durationMs: numOf(r.durationMs),
    pendingActionId: nullableText(r.pendingActionId),
    preview: normalizePreview(r.preview),
  };
}

export function normalizeToolCalls(raw: unknown): AssistantToolCalls | null {
  if (!raw || typeof raw !== "object") return null;
  const r = asRecord(raw);
  return {
    rounds: numOf(r.rounds),
    calls: recArray(r.calls).map((item, index) => normalizeToolCall(item, index + 1)),
  };
}

export function normalizeAssistantMessage(raw: unknown): AssistantMessage {
  const r = asRecord(raw);
  const role = r.role === "user" ? "user" : "assistant";
  return {
    id: strOf(r.id, `msg-${Math.random().toString(36).slice(2, 10)}`),
    role,
    content: strOf(r.content),
    toolCalls: role === "user" ? null : normalizeToolCalls(r.toolCalls),
    createdAt: toEpochSeconds(r.createdAt) ?? 0,
  };
}

export function normalizeAssistantMessages(raw: unknown): AssistantMessage[] {
  return asArray(raw).map(normalizeAssistantMessage);
}

export function toolCallsOf(message: AssistantMessage): AssistantToolCall[] {
  return message.toolCalls?.calls ?? [];
}

function normalizeConfirmError(value: unknown): ConfirmError | null {
  if (!value || typeof value !== "object") return null;
  const r = asRecord(value);
  const code = strOf(r.code);
  const message = strOf(r.message);
  if (!code && !message) return null;
  return { code, message };
}

export function normalizeActionConfirm(raw: unknown): ActionConfirmView {
  const r = asRecord(raw);
  const result = r.result && typeof r.result === "object" ? asRecord(r.result) : null;
  const error = normalizeConfirmError(r.error) ?? normalizeConfirmError(result?.error);
  return {
    actionId: strOf(r.actionId),
    status: r.status === "EXECUTED" ? "EXECUTED" : "FAILED",
    toolName: strOf(r.toolName),
    result,
    error,
  };
}

/** 确认是否成功：HTTP 200 且 status 为 EXECUTED（或 result.ok === true） */
export function isConfirmSuccess(view: ActionConfirmView): boolean {
  return view.status === "EXECUTED" || view.result?.ok === true;
}

/** 确认失败原因：顶层 error 优先，回退 result.error */
export function confirmErrorText(view: ActionConfirmView): string {
  if (view.error?.message) return view.error.message;
  const nested = asRecord(view.result?.error);
  return strOf(nested.message);
}

export async function createSession(title?: string): Promise<AssistantSession> {
  const text = title?.trim();
  const raw = await post<unknown>("/ai/assistant/sessions", text ? { title: text } : {});
  const session = normalizeSession(raw);
  if (!session) throw new Error("创建会话失败：返回缺少会话 ID");
  return session;
}

export async function listSessions(): Promise<AssistantSession[]> {
  const raw = await get<unknown>("/ai/assistant/sessions");
  return asArray(raw)
    .map(normalizeSession)
    .filter((item): item is AssistantSession => item !== null);
}

export async function fetchMessages(sessionId: string): Promise<AssistantMessage[]> {
  const raw = await get<unknown>(
    `/ai/assistant/sessions/${encodeURIComponent(sessionId)}/messages`,
  );
  return normalizeAssistantMessages(raw);
}

export async function sendMessage(sessionId: string, content: string): Promise<SendMessageResult> {
  const raw = await post<unknown>(
    `/ai/assistant/sessions/${encodeURIComponent(sessionId)}/messages`,
    { requestId: newRequestId(), content },
  );
  const r = asRecord(raw);
  return {
    session: normalizeSession(r.session),
    userMessage: r.userMessage ? normalizeAssistantMessage(r.userMessage) : null,
    assistantMessage: r.assistantMessage ? normalizeAssistantMessage(r.assistantMessage) : null,
  };
}

export async function confirmAction(
  sessionId: string,
  actionId: string,
): Promise<ActionConfirmView> {
  const raw = await post<unknown>(
    `/ai/assistant/sessions/${encodeURIComponent(sessionId)}/actions/${encodeURIComponent(actionId)}/confirm`,
  );
  return normalizeActionConfirm(raw);
}
