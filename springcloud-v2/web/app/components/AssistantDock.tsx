"use client";

/**
 * 全局 AI 智能体悬浮入口：右下角 FAB + 对话浮层。
 * 数据层按计划四 assistant 定稿合同（lib/assistant.ts）：
 * - 发送返回 SendMessageView{session, userMessage, assistantMessage}；
 * - assistant 消息 toolCalls 为对象 { rounds, calls[] }，逐条渲染工具卡片；
 * - pendingActionId 非空表示待确认动作（create_mock_interview），展示预览并调用确认端点；
 * - 确认失败仍为 HTTP 200，按 status / result.ok 判定成败并在卡片内联展示。
 */
import { useEffect, useRef, useState } from "react";
import { useRouter } from "next/navigation";
import { ApiError } from "@/lib/api";
import { useAuth } from "@/lib/auth";
import { APP_STATUS_LABEL, isAppStatus, isoTime } from "@/lib/career";
import { errText } from "@/lib/format";
import {
  ActionConfirmView,
  AssistantMessage,
  AssistantToolCall,
  MockInterviewPreview,
  TOOL_LABEL,
  confirmAction,
  confirmErrorText,
  createSession,
  fetchMessages,
  isConfirmSuccess,
  sendMessage,
  toolCallsOf,
} from "@/lib/assistant";
import { showToast } from "./Toast";

const SESSION_KEY = "assistant-session";

const ROUND_STATUS_LABEL: Record<string, string> = {
  PLANNED: "待进行",
  COMPLETED: "已完成",
  CANCELLED: "已取消",
};

/** 执行成功后的后续跳转入口（按定稿字段适配：generate_briefing 读 args.applicationId） */
const TOOL_TARGET: Record<
  string,
  { href: (args: Record<string, unknown>, summary?: string) => string; label: string }
> = {
  generate_question_set: {
    href: (args, summary) => {
      // 后端 recordCall 只透出 arguments 与 summary；sessionId 由工具拼在 summary 的
      // "已生成 N 道题并创建刷题会话（sessionId=xxx）" 中，arguments 里没有该字段。
      const fromArgs = typeof args.sessionId === "string" ? args.sessionId : "";
      const fromSummary = /sessionId=([0-9a-fA-F-]{36})/.exec(summary || "")?.[1] ?? "";
      const sessionId = fromArgs || fromSummary;
      return `/practice${sessionId ? `?session=${encodeURIComponent(sessionId)}` : ""}`;
    },
    label: "去刷题",
  },
  recommend_questions: { href: () => "/practice", label: "去刷题" },
  create_mock_interview: { href: () => "/live", label: "去面试" },
  generate_briefing: {
    href: (args) => {
      const applicationId = typeof args.applicationId === "string" ? args.applicationId : "";
      return `/interview-prep${applicationId ? `?application=${encodeURIComponent(applicationId)}` : ""}`;
    },
    label: "查看轮次",
  },
};

function textOf(value: unknown): string {
  if (value === null || value === undefined) return "";
  const text = String(value);
  return text === "null" ? "" : text;
}

function appStatusLabel(status: string): string {
  return isAppStatus(status) ? APP_STATUS_LABEL[status] : status;
}

function PreviewBlock({ preview }: { preview: MockInterviewPreview }) {
  const lines: string[] = [`面试标题：${preview.interviewTitle || "模拟面试"}`];
  if (preview.scenarioId) lines.push(`面试场景：${preview.scenarioId}`);
  if (preview.application) {
    const app = preview.application;
    const name = [app.companyName, app.positionTitle].filter(Boolean).join(" · ") || "-";
    const status = app.status ? `（${appStatusLabel(app.status)}）` : "";
    lines.push(`关联申请：${name}${status}`);
  }
  if (preview.round) {
    const round = preview.round;
    const parts = [
      round.roundType,
      ROUND_STATUS_LABEL[round.status] ?? round.status,
      round.scheduledAt ? isoTime(round.scheduledAt) : "",
    ].filter(Boolean);
    lines.push(`关联轮次：${parts.length ? parts.join(" · ") : "-"}`);
  }
  if (preview.quotaNote) lines.push(preview.quotaNote);
  return (
    <div className="assistant-preview">
      {lines.map((line, index) => (
        <p key={index} className="hint">
          {line}
        </p>
      ))}
    </div>
  );
}

function ConfirmResultBlock({
  view,
  onJump,
}: {
  view: ActionConfirmView;
  onJump: (href: string) => void;
}) {
  const ok = isConfirmSuccess(view);
  const result = view.result ?? {};
  const lines: string[] = [];
  if (ok) {
    const title = textOf(result.title);
    const interviewId = textOf(result.interviewId);
    if (title || interviewId) {
      lines.push(`面试：${title || "模拟面试"}${interviewId ? `（ID：${interviewId}）` : ""}`);
    }
    const status = textOf(result.status);
    if (status) lines.push(`状态：${status}`);
    const nextStep = textOf(result.nextStep);
    if (nextStep) lines.push(nextStep);
    if (!lines.length) lines.push("执行成功");
  } else {
    lines.push(confirmErrorText(view) || "执行失败");
  }
  const canEnterLive = ok && Boolean(textOf(result.interviewId));
  const toolLabel = TOOL_LABEL[view.toolName] ?? view.toolName;
  return (
    <div className="assistant-confirm-result">
      <p className={ok ? "assistant-ok" : "assistant-error"}>
        {ok ? "已执行" : "执行失败"}
        {toolLabel ? `（${toolLabel}）` : ""}
      </p>
      {lines.map((line, index) => (
        <p key={index} className="hint">
          {line}
        </p>
      ))}
      {canEnterLive && (
        <div className="assistant-tool-actions">
          <button type="button" className="btn-sm" onClick={() => onJump("/live")}>
            去面试
          </button>
        </div>
      )}
    </div>
  );
}

function ToolCallCard({
  call,
  confirming,
  result,
  onConfirm,
  onJump,
}: {
  call: AssistantToolCall;
  confirming: boolean;
  result?: ActionConfirmView;
  onConfirm: (actionId: string, toolName: string) => void;
  onJump: (href: string) => void;
}) {
  const pendingId = call.pendingActionId;
  const target = TOOL_TARGET[call.name];
  return (
    <div className="assistant-tool">
      <div className="assistant-tool-head">
        <span className="badge">{TOOL_LABEL[call.name] ?? (call.name || "工具调用")}</span>
        {pendingId ? (
          <span className="badge amber">待确认</span>
        ) : call.ok ? (
          <span className="badge green">已执行</span>
        ) : (
          <span className="badge red">失败</span>
        )}
        {call.durationMs > 0 && (
          <span className="assistant-tool-meta">{call.durationMs}ms</span>
        )}
      </div>
      {call.summary && (
        <p className={!pendingId && !call.ok ? "assistant-error" : "hint"}>{call.summary}</p>
      )}
      {pendingId && (
        <div className="assistant-pending">
          <p className="assistant-pending-title">待确认动作（确认后才会执行）</p>
          {call.preview && <PreviewBlock preview={call.preview} />}
          {result ? (
            <ConfirmResultBlock view={result} onJump={onJump} />
          ) : (
            <button
              type="button"
              className="btn-sm assistant-confirm"
              disabled={confirming}
              onClick={() => onConfirm(pendingId, call.name)}
            >
              {confirming ? "执行中…" : "确认执行"}
            </button>
          )}
        </div>
      )}
      {!pendingId && call.ok && target && (
        <div className="assistant-tool-actions">
          <button
            type="button"
            className="ghost btn-sm"
            onClick={() => onJump(target.href(call.arguments, call.summary))}
          >
            {target.label}
          </button>
        </div>
      )}
    </div>
  );
}

export default function AssistantDock() {
  const { token } = useAuth();
  const router = useRouter();
  const [open, setOpen] = useState(false);
  const [sessionId, setSessionId] = useState("");
  const [messages, setMessages] = useState<AssistantMessage[]>([]);
  const [input, setInput] = useState("");
  const [sending, setSending] = useState(false);
  const [confirmingActionId, setConfirmingActionId] = useState("");
  const [confirmResults, setConfirmResults] = useState<Record<string, ActionConfirmView>>({});
  const bottomRef = useRef<HTMLDivElement>(null);
  // 新建会话时跳过首次历史拉取，避免并发请求回写覆盖刚发出的消息
  const skipFetchRef = useRef("");

  useEffect(() => {
    try {
      setSessionId(window.localStorage.getItem(SESSION_KEY) ?? "");
    } catch {
      /* 存储不可用时仅保留内存态 */
    }
  }, []);

  useEffect(() => {
    if (!token || !open || !sessionId) return;
    if (skipFetchRef.current === sessionId) {
      skipFetchRef.current = "";
      return;
    }
    let cancelled = false;
    fetchMessages(sessionId)
      .then((list) => {
        if (!cancelled) setMessages(list);
      })
      .catch((e: unknown) => {
        if (cancelled) return;
        if (e instanceof ApiError && e.status === 404) {
          try {
            window.localStorage.removeItem(SESSION_KEY);
          } catch {
            /* ignore */
          }
          setSessionId("");
          setMessages([]);
          return;
        }
        showToast(errText(e), true);
      });
    return () => {
      cancelled = true;
    };
  }, [token, open, sessionId]);

  useEffect(() => {
    if (open) bottomRef.current?.scrollIntoView({ behavior: "smooth" });
  }, [messages, open, sending]);

  if (!token) return null;

  async function ensureSession(): Promise<string> {
    if (sessionId) return sessionId;
    const created = await createSession();
    try {
      window.localStorage.setItem(SESSION_KEY, created.id);
    } catch {
      /* ignore */
    }
    skipFetchRef.current = created.id;
    setSessionId(created.id);
    return created.id;
  }

  async function send() {
    const text = input.trim();
    if (!text || sending) return;
    setSending(true);
    setInput("");
    const localId = `local-${Date.now()}`;
    setMessages((prev) => [
      ...prev,
      {
        id: localId,
        role: "user",
        content: text,
        toolCalls: null,
        createdAt: Math.floor(Date.now() / 1000),
      },
    ]);
    try {
      const sid = await ensureSession();
      const data = await sendMessage(sid, text);
      setMessages((prev) => {
        const next = prev.filter((item) => item.id !== localId);
        if (data.userMessage) next.push(data.userMessage);
        if (data.assistantMessage) next.push(data.assistantMessage);
        return next;
      });
    } catch (e) {
      setMessages((prev) => prev.filter((item) => item.id !== localId));
      showToast(errText(e), true);
    } finally {
      setSending(false);
    }
  }

  async function confirm(actionId: string, toolName: string) {
    if (!sessionId || confirmingActionId) return;
    setConfirmingActionId(actionId);
    try {
      const view = await confirmAction(sessionId, actionId);
      setConfirmResults((prev) => ({ ...prev, [actionId]: view }));
      if (isConfirmSuccess(view)) {
        const title = textOf(view.result?.title);
        showToast(title ? `已创建模拟面试：${title}` : "执行成功");
      } else {
        showToast(`执行失败：${confirmErrorText(view) || "未知错误"}`, true);
      }
    } catch (e) {
      const message = errText(e);
      showToast(message, true);
      // 业务状态码（如 409 已处理 / 404 动作不存在）：卡片内联失败并收起按钮；网络异常允许重试
      if (e instanceof ApiError && e.status !== 0) {
        const error = { code: `HTTP_${e.status}`, message };
        setConfirmResults((prev) => ({
          ...prev,
          [actionId]: {
            actionId,
            status: "FAILED",
            toolName,
            result: { ok: false, error },
            error,
          },
        }));
      }
    } finally {
      setConfirmingActionId("");
    }
  }

  function newSession() {
    if (sending) return;
    skipFetchRef.current = "";
    setSessionId("");
    setMessages([]);
    setInput("");
    setConfirmResults({});
    try {
      window.localStorage.removeItem(SESSION_KEY);
    } catch {
      /* ignore */
    }
  }

  return (
    <>
      {!open && (
        <button
          type="button"
          className="assistant-fab"
          onClick={() => setOpen(true)}
          aria-label="打开 AI 智能体"
        >
          AI
        </button>
      )}
      {open && (
        <section className="card assistant-panel" aria-label="AI 智能体对话">
          <header className="assistant-head">
            <b>AI 智能体</b>
            <div className="assistant-tool-actions">
              <button type="button" className="ghost btn-sm" onClick={newSession}>
                新会话
              </button>
              <button type="button" className="ghost btn-sm" onClick={() => setOpen(false)}>
                收起
              </button>
            </div>
          </header>
          <div className="assistant-messages">
            {messages.length === 0 && !sending && (
              <p className="hint">
                可以问我求职流程与系统用法，或让我检索知识库、生成题组、创建模拟面试、生成面试前情提要。涉及配额的操作会先给出确认卡片。
              </p>
            )}
            {messages.map((m) => (
              <div
                key={m.id}
                className={`assistant-msg${m.role === "user" ? " me" : ""}`}
              >
                {m.content && <p className="assistant-copy">{m.content}</p>}
                {toolCallsOf(m).map((call) => (
                  <ToolCallCard
                    key={`${m.id}-${call.seq}`}
                    call={call}
                    confirming={confirmingActionId === call.pendingActionId}
                    result={call.pendingActionId ? confirmResults[call.pendingActionId] : undefined}
                    onConfirm={confirm}
                    onJump={(href) => router.push(href)}
                  />
                ))}
              </div>
            ))}
            {sending && (
              <p className="hint" role="status">
                思考中…
              </p>
            )}
            <div ref={bottomRef} />
          </div>
          <footer className="assistant-input">
            <textarea
              rows={2}
              value={input}
              placeholder="输入问题，Enter 发送，Shift+Enter 换行"
              onChange={(e) => setInput(e.target.value)}
              onKeyDown={(e) => {
                if (e.key === "Enter" && !e.shiftKey) {
                  e.preventDefault();
                  void send();
                }
              }}
            />
            <button type="button" onClick={() => void send()} disabled={sending || !input.trim()}>
              {sending ? "…" : "发送"}
            </button>
          </footer>
        </section>
      )}
    </>
  );
}
