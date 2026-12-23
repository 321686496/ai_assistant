"use client";

/**
 * 全局智能体的共享展示组件：工具卡片、确认卡片、消息项、输入框、思考态、空状态。
 * 悬浮窗（dock）与放大对话（full）复用同一套组件，只通过 variant 切换版式。
 */
import { useEffect, useRef, type KeyboardEvent } from "react";
import { APP_STATUS_LABEL, isAppStatus, isoTime } from "@/lib/career";
import {
  ActionConfirmView,
  AssistantMessage,
  AssistantToolCall,
  MockInterviewPreview,
  TOOL_LABEL,
  confirmErrorText,
  isConfirmSuccess,
  toolCallsOf,
} from "@/lib/assistant";
import { RichText } from "./RichText";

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

/** 放大形态空状态里的推荐问法（点击直接发送） */
export const SUGGESTIONS: { title: string; desc: string; prompt: string; icon: string }[] = [
  {
    title: "梳理求职进度",
    desc: "看看哪些申请和面试需要尽快跟进",
    prompt: "帮我梳理一下目前的求职进度，哪些申请和面试需要我尽快跟进？",
    icon: "M4 20V10M10 20V4M16 20v-7M2 20h20",
  },
  {
    title: "推荐练习题",
    desc: "结合简历与求职方向挑几道题",
    prompt: "根据我的简历和求职方向，推荐几道现在适合练的题目",
    icon: "M4 6l2 2 4-4M13 6h7M4 13l2 2 4-4M13 13h7M4 20l2 2 4-4M13 20h7",
  },
  {
    title: "生成面试前情提要",
    desc: "为下一场面试准备背景与要点",
    prompt: "帮我为下一场面试生成前情提要",
    icon: "M6 3h9l4 4v14H6zM9 12h6M9 16h6M9 8h3",
  },
  {
    title: "创建模拟面试",
    desc: "按目标岗位生成一场模拟面试",
    prompt: "帮我创建一场模拟面试",
    icon: "M12 3a3 3 0 0 1 3 3v5a3 3 0 0 1-6 0V6a3 3 0 0 1 3-3ZM5 11a7 7 0 0 0 14 0M12 18v3M8 21h8",
  },
];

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

export function ToolCallCard({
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
        {call.durationMs > 0 && <span className="assistant-tool-meta">{call.durationMs}ms</span>}
      </div>
      {call.summary && (
        <p className={!pendingId && !call.ok ? "assistant-error" : "hint"}>{call.summary}</p>
      )}
      {pendingId && (
        <div className="assistant-pending">
          <p className="assistant-pending-title">
            {result ? "动作执行结果" : "待确认动作（确认后才会执行）"}
          </p>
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

export interface MessageItemProps {
  message: AssistantMessage;
  variant: "dock" | "full";
  confirmingActionId: string;
  confirmResults: Record<string, ActionConfirmView>;
  onConfirm: (actionId: string, toolName: string) => void;
  onJump: (href: string) => void;
}

export function MessageItem({
  message,
  variant,
  confirmingActionId,
  confirmResults,
  onConfirm,
  onJump,
}: MessageItemProps) {
  const calls = toolCallsOf(message);
  const toolCards = calls.map((call) => (
    <ToolCallCard
      key={`${message.id}-${call.seq}`}
      call={call}
      confirming={confirmingActionId === call.pendingActionId}
      result={call.pendingActionId ? confirmResults[call.pendingActionId] : undefined}
      onConfirm={onConfirm}
      onJump={onJump}
    />
  ));

  if (variant === "dock") {
    return (
      <div className={`assistant-msg${message.role === "user" ? " me" : ""}`}>
        {message.content &&
          (message.role === "user" ? (
            <p className="assistant-copy">{message.content}</p>
          ) : (
            <RichText content={message.content} />
          ))}
        {toolCards}
      </div>
    );
  }

  if (message.role === "user") {
    return (
      <div className="assistant-turn assistant-turn-user">
        <div className="assistant-user-bubble">{message.content}</div>
      </div>
    );
  }

  return (
    <div className="assistant-turn assistant-turn-ai">
      <span className="assistant-ai-avatar" aria-hidden="true">
        AI
      </span>
      <div className="assistant-ai-body">
        {message.content && <RichText content={message.content} />}
        {toolCards}
      </div>
    </div>
  );
}

export function ThinkingIndicator({ avatar = false }: { avatar?: boolean }) {
  const dots = (
    <span className="assistant-thinking" role="status" aria-live="polite">
      <span className="assistant-thinking-dots" aria-hidden="true">
        <i />
        <i />
        <i />
      </span>
      <span>正在思考</span>
    </span>
  );
  if (!avatar) return dots;
  return (
    <div className="assistant-turn assistant-turn-ai">
      <span className="assistant-ai-avatar" aria-hidden="true">
        AI
      </span>
      <div className="assistant-ai-body">{dots}</div>
    </div>
  );
}

export function EmptyThread({ onPick }: { onPick: (prompt: string) => void }) {
  return (
    <div className="assistant-empty">
      <span className="assistant-empty-mark" aria-hidden="true">
        AI
      </span>
      <h3>有什么可以帮你？</h3>
      <p className="assistant-empty-sub">
        我可以检索知识库、查询岗位与申请进度、生成练习题组，也能帮你创建模拟面试、生成面试前情提要。
      </p>
      <div className="assistant-suggest">
        {SUGGESTIONS.map((item) => (
          <button
            key={item.title}
            type="button"
            className="assistant-suggest-card"
            onClick={() => onPick(item.prompt)}
          >
            <span className="assistant-suggest-icon" aria-hidden="true">
              <svg
                width="18"
                height="18"
                viewBox="0 0 24 24"
                fill="none"
                stroke="currentColor"
                strokeWidth="1.7"
                strokeLinecap="round"
                strokeLinejoin="round"
              >
                <path d={item.icon} />
              </svg>
            </span>
            <span className="assistant-suggest-text">
              <strong>{item.title}</strong>
              <small>{item.desc}</small>
            </span>
          </button>
        ))}
      </div>
    </div>
  );
}

export function Composer({
  variant,
  value,
  onChange,
  onSend,
  sending,
  autoFocus = false,
}: {
  variant: "dock" | "full";
  value: string;
  onChange: (value: string) => void;
  onSend: (preset?: string) => void;
  sending: boolean;
  autoFocus?: boolean;
}) {
  const textareaRef = useRef<HTMLTextAreaElement>(null);
  const maxHeight = variant === "full" ? 200 : 120;
  const minHeight = variant === "full" ? 42 : 46;

  // 随内容自适应高度，超过上限后内部滚动
  useEffect(() => {
    const el = textareaRef.current;
    if (!el) return;
    el.style.height = "auto";
    el.style.height = `${Math.max(minHeight, Math.min(el.scrollHeight, maxHeight))}px`;
    el.style.overflowY = el.scrollHeight > maxHeight ? "auto" : "hidden";
  }, [value, maxHeight, minHeight]);

  useEffect(() => {
    if (autoFocus) textareaRef.current?.focus();
  }, [autoFocus]);

  const canSend = !sending && value.trim().length > 0;

  function handleKeyDown(event: KeyboardEvent<HTMLTextAreaElement>) {
    if (event.key !== "Enter" || event.shiftKey) return;
    // 中文输入法组词时的回车只用于上屏，不触发发送
    if (event.nativeEvent.isComposing || event.keyCode === 229) return;
    event.preventDefault();
    if (canSend) onSend();
  }

  if (variant === "dock") {
    return (
      <footer className="assistant-input">
        <textarea
          ref={textareaRef}
          rows={1}
          value={value}
          placeholder="输入问题，Enter 发送，Shift+Enter 换行"
          aria-label="输入问题"
          onChange={(e) => onChange(e.target.value)}
          onKeyDown={handleKeyDown}
        />
        <button type="button" onClick={() => onSend()} disabled={!canSend}>
          {sending ? "…" : "发送"}
        </button>
      </footer>
    );
  }

  return (
    <div className="assistant-composer-box">
      <textarea
        ref={textareaRef}
        rows={1}
        value={value}
        placeholder="向 AI 智能体提问，例如：帮我梳理求职进度"
        aria-label="输入问题"
        onChange={(e) => onChange(e.target.value)}
        onKeyDown={handleKeyDown}
      />
      <button
        type="button"
        className="assistant-send"
        onClick={() => onSend()}
        disabled={!canSend}
        aria-label={sending ? "正在回复" : "发送"}
        title="发送"
      >
        {sending ? (
          <span className="assistant-send-spin" aria-hidden="true" />
        ) : (
          <svg
            width="18"
            height="18"
            viewBox="0 0 24 24"
            fill="none"
            stroke="currentColor"
            strokeWidth="2.2"
            strokeLinecap="round"
            strokeLinejoin="round"
            aria-hidden="true"
          >
            <path d="M12 19V5M5 12l7-7 7 7" />
          </svg>
        )}
      </button>
    </div>
  );
}
