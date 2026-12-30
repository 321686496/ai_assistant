"use client";

/**
 * 全局智能体的共享展示组件：思考过程、参考资料、工具分组、消息项、输入框、空状态。
 * 悬浮窗（dock）与放大对话（full）复用同一套组件，只通过 variant 切换版式。
 */
import { memo, useEffect, useRef, useState, type KeyboardEvent } from "react";
import { APP_STATUS_LABEL, isAppStatus, isoTime } from "@/lib/career";
import {
  ActionConfirmView,
  AssistantMessage,
  AssistantReference,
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

const THINK_ICON = "M9 18h6M10 21h4M12 3a6.5 6.5 0 0 0-3.7 11.8c.7.5 1.2 1.4 1.2 2.2h5c0-.8.5-1.7 1.2-2.2A6.5 6.5 0 0 0 12 3Z";
const CHEVRON_ICON = "M6 9l6 6 6-6";
const TOOL_ICON = "M14.7 6.3a4 4 0 0 0-5.4 5.4L3 18l3 3 6.3-6.3a4 4 0 0 0 5.4-5.4l-2.6 2.6-2.4-2.4 2.6-2.6Z";
const DOC_ICON = "M6 3h9l4 4v14H6zM9 12h6M9 16h6M9 8h3";

function textOf(value: unknown): string {
  if (value === null || value === undefined) return "";
  const text = String(value);
  return text === "null" ? "" : text;
}

function appStatusLabel(status: string): string {
  return isAppStatus(status) ? APP_STATUS_LABEL[status] : status;
}

function formatDuration(ms: number): string {
  const seconds = ms / 1000;
  return seconds < 10 ? `${seconds.toFixed(1)} 秒` : `${Math.round(seconds)} 秒`;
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

/** 流式生成中的实时信息：开始时间（用于计时）与当前正在执行的工具 */
export interface MessageLiveState {
  startedAt: number;
  runningName: string | null;
}

function useElapsed(startedAt: number, active: boolean): number {
  const [now, setNow] = useState(() => Date.now());
  useEffect(() => {
    if (!active) return;
    setNow(Date.now());
    const timer = window.setInterval(() => setNow(Date.now()), 200);
    return () => window.clearInterval(timer);
  }, [active, startedAt]);
  return active ? Math.max(0, now - startedAt) : 0;
}

/**
 * 思考过程：流式时展示实时计时与已生成的推理内容（正文开始后自动收起），
 * 历史消息展示落库的推理内容与工具步骤；无推理内容且无工具时整个区块不渲染。
 */
function ThinkingBlock({
  thinking,
  calls,
  live,
  hasContent,
  variant,
}: {
  thinking: string;
  calls: AssistantToolCall[];
  live?: MessageLiveState;
  hasContent: boolean;
  variant: "dock" | "full";
}) {
  const elapsed = useElapsed(live?.startedAt ?? 0, Boolean(live));
  const [manual, setManual] = useState<boolean | null>(null);
  const trimmed = thinking.trim();
  const hasThinking = trimmed.length > 0;
  const hasSteps = calls.length > 0;
  if (!live && !hasThinking && !hasSteps) return null;

  const waiting = Boolean(live) && !hasContent;
  // 生成中默认展开思考过程；正文开始输出后自动收起（用户手动切换后以手动为准）
  const open = manual ?? waiting;

  const totalMs = live ? elapsed : calls.reduce((sum, call) => sum + (call.durationMs || 0), 0);
  let label: string;
  if (live) {
    label = hasThinking
      ? hasContent
        ? "已深度思考"
        : "正在深度思考"
      : hasContent
        ? "已思考"
        : "正在思考";
  } else {
    label = hasThinking ? "已深度思考" : "思考过程";
  }
  const metaParts: string[] = [];
  if (totalMs >= 100) metaParts.push(`用时 ${formatDuration(totalMs)}`);
  if (!live && hasSteps) metaParts.push(`${calls.length} 个工具`);

  return (
    <div
      className={`assistant-think${open ? " is-open" : ""}${waiting ? " is-live" : ""} assistant-think-${variant}`}
    >
      <button
        type="button"
        className="assistant-think-head"
        aria-expanded={open}
        onClick={() => setManual(!open)}
      >
        {waiting ? (
          <span className="assistant-thinking-dots" aria-hidden="true">
            <i />
            <i />
            <i />
          </span>
        ) : (
          <svg
            className="assistant-think-icon"
            width="15"
            height="15"
            viewBox="0 0 24 24"
            fill="none"
            stroke="currentColor"
            strokeWidth="1.7"
            strokeLinecap="round"
            strokeLinejoin="round"
            aria-hidden="true"
          >
            <path d={THINK_ICON} />
          </svg>
        )}
        <span className="assistant-think-label">{label}</span>
        {metaParts.length > 0 && (
          <span className="assistant-think-meta">{metaParts.join(" · ")}</span>
        )}
        <svg
          className="assistant-think-chevron"
          width="14"
          height="14"
          viewBox="0 0 24 24"
          fill="none"
          stroke="currentColor"
          strokeWidth="2"
          strokeLinecap="round"
          strokeLinejoin="round"
          aria-hidden="true"
        >
          <path d={CHEVRON_ICON} />
        </svg>
      </button>
      {open && (
        <div className="assistant-think-body">
          {hasThinking && <p className="assistant-think-text">{trimmed}</p>}
          {hasSteps && (
            <ol className="assistant-steps">
              {calls.map((call) => (
                <li key={call.seq} className={call.ok ? "" : "is-fail"}>
                  <span className="assistant-step-dot" aria-hidden="true">
                    {call.ok ? "✓" : "!"}
                  </span>
                  <span className="assistant-step-name">{TOOL_LABEL[call.name] ?? call.name}</span>
                  {call.durationMs > 0 && (
                    <span className="assistant-step-meta">{formatDuration(call.durationMs)}</span>
                  )}
                </li>
              ))}
              {live?.runningName && (
                <li className="is-running">
                  <span className="assistant-step-dot assistant-step-spin" aria-hidden="true" />
                  <span className="assistant-step-name">
                    正在调用 {TOOL_LABEL[live.runningName] ?? live.runningName}
                  </span>
                </li>
              )}
              {(hasContent || !live) && (
                <li className="is-done">
                  <span className="assistant-step-dot" aria-hidden="true">
                    ✓
                  </span>
                  <span className="assistant-step-name">整理并生成回答</span>
                </li>
              )}
            </ol>
          )}
          {waiting && !hasThinking && !hasSteps && (
            <p className="assistant-think-wait">正在理解你的问题，请稍候…</p>
          )}
        </div>
      )}
    </div>
  );
}

/** 合并所有工具调用携带的知识库参考资料并去重 */
function collectReferences(calls: AssistantToolCall[]): AssistantReference[] {
  const seen = new Set<string>();
  const list: AssistantReference[] = [];
  for (const call of calls) {
    for (const ref of call.references) {
      const key = `${ref.documentId || ref.title}|${ref.heading}`;
      if (seen.has(key)) continue;
      seen.add(key);
      list.push(ref);
      if (list.length >= 8) return list;
    }
  }
  return list;
}

function ReferencesBlock({
  references,
  variant,
}: {
  references: AssistantReference[];
  variant: "dock" | "full";
}) {
  if (!references.length) return null;
  return (
    <div className={`assistant-refs assistant-refs-${variant}`}>
      <p className="assistant-refs-title">
        <svg
          width="14"
          height="14"
          viewBox="0 0 24 24"
          fill="none"
          stroke="currentColor"
          strokeWidth="1.8"
          strokeLinecap="round"
          strokeLinejoin="round"
          aria-hidden="true"
        >
          <path d={DOC_ICON} />
        </svg>
        参考内容
        <span>· {references.length}</span>
      </p>
      <div className="assistant-ref-list">
        {references.map((ref, index) => (
          <div key={`${ref.documentId || ref.title}-${index}`} className="assistant-ref">
            <div className="assistant-ref-head">
              <span className="assistant-ref-index">{index + 1}</span>
              <strong className="assistant-ref-name">{ref.title || "未命名资料"}</strong>
              {ref.score > 0 && (
                <span className="assistant-ref-score">{Math.round(ref.score * 100)}%</span>
              )}
            </div>
            {ref.heading && <span className="assistant-ref-heading">{ref.heading}</span>}
            {ref.snippet && <p className="assistant-ref-snippet">{ref.snippet}</p>}
          </div>
        ))}
      </div>
    </div>
  );
}

/**
 * 工具使用区：待确认动作卡片始终直接展示（确认入口不能被折叠隐藏）；
 * 其余工具调用收进「已使用工具」折叠组，生成中或带后续跳转动作时默认展开。
 */
function ToolGroup({
  calls,
  runningName,
  live,
  variant,
  confirmingActionId,
  confirmResults,
  onConfirm,
  onJump,
}: {
  calls: AssistantToolCall[];
  runningName: string | null;
  live: boolean;
  variant: "dock" | "full";
  confirmingActionId: string;
  confirmResults: Record<string, ActionConfirmView>;
  onConfirm: (actionId: string, toolName: string) => void;
  onJump: (href: string) => void;
}) {
  const pending = calls.filter((call) => call.pendingActionId);
  const others = calls.filter((call) => !call.pendingActionId);
  const hasAction = others.some((call) => TOOL_TARGET[call.name]);
  const [open, setOpen] = useState<boolean>(() => live || hasAction);
  const showGroup = others.length > 0 || Boolean(runningName);
  const renderCard = (call: AssistantToolCall) => (
    <ToolCallCard
      key={`${call.seq}-${call.name}`}
      call={call}
      confirming={confirmingActionId === call.pendingActionId}
      result={call.pendingActionId ? confirmResults[call.pendingActionId] : undefined}
      onConfirm={onConfirm}
      onJump={onJump}
    />
  );
  return (
    <>
      {pending.map(renderCard)}
      {showGroup && (
        <div
          className={`assistant-tool-group assistant-tool-group-${variant}${open ? " is-open" : ""}`}
        >
          <button
            type="button"
            className="assistant-tool-toggle"
            aria-expanded={open}
            onClick={() => setOpen(!open)}
          >
            {runningName ? (
              <span className="assistant-send-spin" aria-hidden="true" />
            ) : (
              <svg
                width="14"
                height="14"
                viewBox="0 0 24 24"
                fill="none"
                stroke="currentColor"
                strokeWidth="1.8"
                strokeLinecap="round"
                strokeLinejoin="round"
                aria-hidden="true"
              >
                <path d={TOOL_ICON} />
              </svg>
            )}
            <span className="assistant-tool-toggle-text">
              {runningName
                ? `正在使用工具：${TOOL_LABEL[runningName] ?? runningName}`
                : `已使用工具 · ${others.length}`}
            </span>
            <svg
              className="assistant-think-chevron"
              width="14"
              height="14"
              viewBox="0 0 24 24"
              fill="none"
              stroke="currentColor"
              strokeWidth="2"
              strokeLinecap="round"
              strokeLinejoin="round"
              aria-hidden="true"
            >
              <path d={CHEVRON_ICON} />
            </svg>
          </button>
          {open && <div className="assistant-tool-list">{others.map(renderCard)}</div>}
        </div>
      )}
    </>
  );
}

export interface MessageItemProps {
  message: AssistantMessage;
  variant: "dock" | "full";
  /** 流式生成中的临时消息才有值 */
  live?: MessageLiveState;
  confirmingActionId: string;
  confirmResults: Record<string, ActionConfirmView>;
  onConfirm: (actionId: string, toolName: string) => void;
  onJump: (href: string) => void;
}

export const MessageItem = memo(function MessageItem({
  message,
  variant,
  live,
  confirmingActionId,
  confirmResults,
  onConfirm,
  onJump,
}: MessageItemProps) {
  const calls = toolCallsOf(message);
  const thinking = message.toolCalls?.thinking ?? "";
  const references = collectReferences(calls);
  const hasContent = message.content.trim().length > 0;
  const isLive = Boolean(live);
  const runningName = live?.runningName ?? null;

  if (variant === "dock") {
    return (
      <div
        className={`assistant-msg${message.role === "user" ? " me" : ""}${isLive ? " is-live" : ""}`}
      >
        {message.role === "assistant" && (
          <ThinkingBlock
            thinking={thinking}
            calls={calls}
            live={live}
            hasContent={hasContent}
            variant="dock"
          />
        )}
        {message.content &&
          (message.role === "user" ? (
            <p className="assistant-copy">{message.content}</p>
          ) : (
            <RichText content={message.content} />
          ))}
        {message.role === "assistant" && !isLive && message.status === "STREAMING" && (
          <p className="assistant-streaming-hint">正在生成中，内容会自动同步…</p>
        )}
        {message.role === "assistant" && <ReferencesBlock references={references} variant="dock" />}
        {message.role === "assistant" && (
          <ToolGroup
            calls={calls}
            runningName={runningName}
            live={isLive}
            variant="dock"
            confirmingActionId={confirmingActionId}
            confirmResults={confirmResults}
            onConfirm={onConfirm}
            onJump={onJump}
          />
        )}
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
      <div className={`assistant-ai-body${isLive ? " is-streaming" : ""}`}>
        <ThinkingBlock
          thinking={thinking}
          calls={calls}
          live={live}
          hasContent={hasContent}
          variant="full"
        />
        {hasContent && <RichText content={message.content} />}
        {!isLive && message.status === "STREAMING" && (
          <p className="assistant-streaming-hint">正在生成中，刷新后会自动同步最新内容…</p>
        )}
        <ReferencesBlock references={references} variant="full" />
        <ToolGroup
          calls={calls}
          runningName={runningName}
          live={isLive}
          variant="full"
          confirmingActionId={confirmingActionId}
          confirmResults={confirmResults}
          onConfirm={onConfirm}
          onJump={onJump}
        />
      </div>
    </div>
  );
});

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
  focusTick = 0,
}: {
  variant: "dock" | "full";
  value: string;
  onChange: (value: string) => void;
  onSend: (preset?: string) => void;
  sending: boolean;
  /** 数值变化即重新聚焦输入框（新对话、切换会话、点击推荐问法后调用） */
  focusTick?: number;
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

  // 打开面板、新对话、切换会话后自动聚焦输入框，光标落到末尾
  useEffect(() => {
    const el = textareaRef.current;
    if (!el) return;
    el.focus();
    const end = el.value.length;
    try {
      el.setSelectionRange(end, end);
    } catch {
      /* ignore */
    }
  }, [focusTick]);

  const canSend = !sending && value.trim().length > 0;

  function handleKeyDown(event: KeyboardEvent<HTMLTextAreaElement>) {
    if (event.key !== "Enter" || event.shiftKey) return;
    // 中文输入法组词时的回车只用于上屏，不触发发送
    if (event.nativeEvent.isComposing || event.keyCode === 229) return;
    event.preventDefault();
    if (canSend) onSend();
  }

  function submit() {
    onSend();
    // 点击发送按钮后把焦点交还输入框，方便连续提问
    textareaRef.current?.focus();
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
        <button type="button" onClick={submit} disabled={!canSend}>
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
        onClick={submit}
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
