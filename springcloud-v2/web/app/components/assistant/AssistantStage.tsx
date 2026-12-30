"use client";

/**
 * 放大对话形态（全屏）：左侧会话侧栏（新对话 + 历史会话）+ 右侧对话主区。
 * 纯展示组件，状态与动作全部由 AssistantDock 通过 props 注入，与悬浮窗共享同一份会话。
 */
import { useMemo, useRef, useState, type KeyboardEvent } from "react";
import type { ActionConfirmView, AssistantMessage, AssistantSession } from "@/lib/assistant";
import { Composer, EmptyThread, MessageItem, type MessageLiveState } from "./AssistantParts";
import { useIsomorphicLayoutEffect, useStickToBottom } from "./useStickToBottom";

const DAY = 86400;

function sessionGroups(sessions: AssistantSession[]): { label: string; items: AssistantSession[] }[] {
  const now = new Date();
  const todayStart = new Date(now.getFullYear(), now.getMonth(), now.getDate()).getTime() / 1000;
  const groups = [
    { label: "今天", items: [] as AssistantSession[] },
    { label: "昨天", items: [] as AssistantSession[] },
    { label: "近 7 天", items: [] as AssistantSession[] },
    { label: "更早", items: [] as AssistantSession[] },
  ];
  for (const session of sessions) {
    const ts = session.updatedAt || session.createdAt;
    if (ts >= todayStart) groups[0].items.push(session);
    else if (ts >= todayStart - DAY) groups[1].items.push(session);
    else if (ts >= todayStart - 6 * DAY) groups[2].items.push(session);
    else groups[3].items.push(session);
  }
  return groups.filter((group) => group.items.length > 0);
}

function timeLabel(ts: number): string {
  if (!ts) return "";
  const date = new Date(ts * 1000);
  const now = new Date();
  if (date.toDateString() === now.toDateString()) {
    const hh = String(date.getHours()).padStart(2, "0");
    const mm = String(date.getMinutes()).padStart(2, "0");
    return `${hh}:${mm}`;
  }
  return `${date.getMonth() + 1}/${date.getDate()}`;
}

const FOCUSABLE =
  'a[href], button:not([disabled]), textarea:not([disabled]), input:not([disabled]), select:not([disabled]), [tabindex]:not([tabindex="-1"])';

export interface AssistantStageProps {
  messages: AssistantMessage[];
  /** 流式生成中的临时助手消息（无则为 null） */
  liveMessage: AssistantMessage | null;
  liveMeta: MessageLiveState | null;
  sessions: AssistantSession[];
  sessionsLoaded: boolean;
  sessionId: string;
  /** 发送/切换会话等动作变化时强制贴底 */
  scrollResetKey: string;
  sending: boolean;
  historyLoading: boolean;
  input: string;
  confirmingActionId: string;
  confirmResults: Record<string, ActionConfirmView>;
  user: { nickname: string; email: string } | null;
  onInputChange: (value: string) => void;
  onSend: (preset?: string) => void;
  onConfirm: (actionId: string, toolName: string) => void;
  onJump: (href: string) => void;
  onNewSession: () => void;
  onSelectSession: (id: string) => void;
  onMinimize: () => void;
  onClose: () => void;
}

export default function AssistantStage({
  messages,
  liveMessage,
  liveMeta,
  sessions,
  sessionsLoaded,
  sessionId,
  scrollResetKey,
  sending,
  historyLoading,
  input,
  confirmingActionId,
  confirmResults,
  user,
  onInputChange,
  onSend,
  onConfirm,
  onJump,
  onNewSession,
  onSelectSession,
  onMinimize,
  onClose,
}: AssistantStageProps) {
  const rootRef = useRef<HTMLDivElement>(null);
  const { scrollRef, pinned, onScroll, stick, scrollToBottom } =
    useStickToBottom(scrollResetKey);
  const [sidebarOpen, setSidebarOpen] = useState(false);
  // 自增即让输入框重新聚焦：新对话、切换会话、点击推荐问法后都把光标交还输入框
  const [focusTick, setFocusTick] = useState(0);
  const focusComposer = () => setFocusTick((value) => value + 1);

  const groups = useMemo(() => sessionGroups(sessions), [sessions]);

  const activeSession = sessions.find((item) => item.id === sessionId);
  const firstAsk = messages.find((item) => item.role === "user")?.content.trim() ?? "";
  const title = activeSession?.title || (firstAsk ? firstAsk.slice(0, 20) : "新对话");

  // 仅在用户处于底部时跟随新增内容；主动上滑查看历史后不再强行拉回
  useIsomorphicLayoutEffect(() => {
    stick();
  }, [messages, liveMessage, historyLoading, confirmResults, stick]);

  function handleKeyDown(event: KeyboardEvent<HTMLDivElement>) {
    // 窄屏抽屉打开时，Esc 先收起抽屉，不直接还原整个对话
    if (event.key === "Escape" && sidebarOpen && !event.nativeEvent.isComposing) {
      event.stopPropagation();
      setSidebarOpen(false);
      return;
    }
    // 全屏弹层内做简单的 Tab 焦点循环，避免焦点跑到背后的页面上
    if (event.key !== "Tab") return;
    const root = rootRef.current;
    if (!root) return;
    const nodes = Array.from(root.querySelectorAll<HTMLElement>(FOCUSABLE)).filter((el) => {
      const style = window.getComputedStyle(el);
      return style.visibility !== "hidden" && style.display !== "none";
    });
    if (!nodes.length) return;
    const first = nodes[0];
    const last = nodes[nodes.length - 1];
    const current = document.activeElement;
    if (event.shiftKey) {
      if (current === first || !root.contains(current)) {
        event.preventDefault();
        last.focus();
      }
    } else if (current === last) {
      event.preventDefault();
      first.focus();
    }
  }

  function handleNewSession() {
    if (sending) return;
    onNewSession();
    setSidebarOpen(false);
    focusComposer();
  }

  function handleSelectSession(id: string) {
    if (sending) return;
    onSelectSession(id);
    setSidebarOpen(false);
    focusComposer();
  }

  return (
    <div
      className="assistant-stage"
      role="dialog"
      aria-modal="true"
      aria-label="AI 智能体对话"
      ref={rootRef}
      onKeyDown={handleKeyDown}
    >
      <aside className={`assistant-stage-side${sidebarOpen ? " is-open" : ""}`} aria-label="历史会话">
        <div className="assistant-side-head">
          <span className="assistant-brand">
            <span className="assistant-brand-mark" aria-hidden="true">
              AI
            </span>
            <span className="assistant-brand-text">
              <strong>AI 智能体</strong>
              <small>求职与备考助手</small>
            </span>
          </span>
          <button
            type="button"
            className="ghost btn-sm assistant-side-close"
            onClick={() => setSidebarOpen(false)}
            aria-label="收起会话列表"
          >
            <svg
              width="16"
              height="16"
              viewBox="0 0 24 24"
              fill="none"
              stroke="currentColor"
              strokeWidth="2"
              strokeLinecap="round"
              aria-hidden="true"
            >
              <path d="M6 6l12 12M18 6L6 18" />
            </svg>
          </button>
        </div>

        <button type="button" className="assistant-new" onClick={handleNewSession} disabled={sending}>
          <svg
            width="16"
            height="16"
            viewBox="0 0 24 24"
            fill="none"
            stroke="currentColor"
            strokeWidth="2.2"
            strokeLinecap="round"
            aria-hidden="true"
          >
            <path d="M12 5v14M5 12h14" />
          </svg>
          新对话
        </button>

        <nav className="assistant-sessions" aria-label="历史对话列表">
          {!sessionsLoaded && <p className="assistant-side-hint">正在加载历史对话…</p>}
          {sessionsLoaded && sessions.length === 0 && (
            <p className="assistant-side-hint">还没有历史对话，发出第一条消息后会自动保存在这里。</p>
          )}
          {sessionsLoaded &&
            groups.map((group) => (
              <div key={group.label} className="assistant-session-group">
                <p className="assistant-session-label">{group.label}</p>
                {group.items.map((item) => {
                  const active = item.id === sessionId;
                  return (
                    <button
                      key={item.id}
                      type="button"
                      className={`assistant-session${active ? " is-active" : ""}`}
                      aria-current={active ? "true" : undefined}
                      disabled={sending}
                      title={item.title || "新对话"}
                      onClick={() => handleSelectSession(item.id)}
                    >
                      <span className="assistant-session-title">{item.title || "新对话"}</span>
                      <span className="assistant-session-time">
                        {timeLabel(item.updatedAt || item.createdAt)}
                      </span>
                    </button>
                  );
                })}
              </div>
            ))}
        </nav>

        {user && (
          <div className="assistant-side-user">
            <span className="assistant-side-avatar" aria-hidden="true">
              {Array.from(user.nickname.trim() || user.email)[0]?.toUpperCase()}
            </span>
            <span className="assistant-side-userinfo">
              <strong>{user.nickname || "我的账号"}</strong>
              <small>{user.email}</small>
            </span>
          </div>
        )}
      </aside>

      {sidebarOpen && (
        <div className="assistant-side-mask" aria-hidden="true" onClick={() => setSidebarOpen(false)} />
      )}

      <div className="assistant-stage-main">
        <header className="assistant-stage-head">
          <button
            type="button"
            className="ghost btn-sm assistant-menu"
            onClick={() => setSidebarOpen(true)}
            aria-label="打开历史会话"
          >
            <svg
              width="18"
              height="18"
              viewBox="0 0 24 24"
              fill="none"
              stroke="currentColor"
              strokeWidth="1.8"
              strokeLinecap="round"
              aria-hidden="true"
            >
              <path d="M4 7h16M4 12h16M4 17h16" />
            </svg>
          </button>
          <div className="assistant-stage-title">
            <b title={title}>{title}</b>
            <span>求职与备考全能助手</span>
          </div>
          <div className="assistant-stage-actions">
            <button
              type="button"
              className="ghost btn-sm assistant-minimize"
              onClick={onMinimize}
              title="还原为右下角悬浮窗"
            >
              <svg
                width="15"
                height="15"
                viewBox="0 0 24 24"
                fill="none"
                stroke="currentColor"
                strokeWidth="2"
                strokeLinecap="round"
                strokeLinejoin="round"
                aria-hidden="true"
              >
                <path d="M9 4v5H4M15 20v-5h5M20 9h-5V4M4 15h5v5" />
              </svg>
              还原悬浮窗
            </button>
            <button
              type="button"
              className="ghost btn-sm assistant-close"
              onClick={onClose}
              aria-label="关闭 AI 智能体"
              title="关闭"
            >
              <svg
                width="16"
                height="16"
                viewBox="0 0 24 24"
                fill="none"
                stroke="currentColor"
                strokeWidth="2"
                strokeLinecap="round"
                aria-hidden="true"
              >
                <path d="M6 6l12 12M18 6L6 18" />
              </svg>
            </button>
          </div>
        </header>

        <div className="assistant-stage-scroll-wrap">
          <div
            className="assistant-stage-scroll"
            ref={scrollRef}
            onScroll={onScroll}
          >
            <div className="assistant-thread">
              {historyLoading && messages.length === 0 ? (
                <p className="assistant-thread-hint" role="status">
                  正在加载对话…
                </p>
              ) : messages.length === 0 && !sending ? (
                <EmptyThread
                  onPick={(prompt) => {
                    onSend(prompt);
                    focusComposer();
                  }}
                />
              ) : (
                <>
                  {messages.map((message) => (
                    <MessageItem
                      key={message.id}
                      message={message}
                      variant="full"
                      confirmingActionId={confirmingActionId}
                      confirmResults={confirmResults}
                      onConfirm={onConfirm}
                      onJump={onJump}
                    />
                  ))}
                  {liveMessage && liveMeta && (
                    <MessageItem
                      key="live"
                      message={liveMessage}
                      live={liveMeta}
                      variant="full"
                      confirmingActionId={confirmingActionId}
                      confirmResults={confirmResults}
                      onConfirm={onConfirm}
                      onJump={onJump}
                    />
                  )}
                </>
              )}
            </div>
          </div>
          {!pinned && (
            <button
              type="button"
              className="assistant-jump-bottom"
              onClick={scrollToBottom}
              aria-label="回到最新消息"
            >
              <svg
                width="14"
                height="14"
                viewBox="0 0 24 24"
                fill="none"
                stroke="currentColor"
                strokeWidth="2.2"
                strokeLinecap="round"
                strokeLinejoin="round"
                aria-hidden="true"
              >
                <path d="M12 5v14M5 12l7 7 7-7" />
              </svg>
              回到最新
              {sending ? " · 生成中" : ""}
            </button>
          )}
        </div>

        <div className="assistant-stage-composer">
          <div className="assistant-composer-inner">
            <Composer
              variant="full"
              value={input}
              onChange={onInputChange}
              onSend={onSend}
              sending={sending}
              focusTick={focusTick}
            />
            <p className="assistant-composer-hint">
              Enter 发送 · Shift+Enter 换行 · 涉及配额的操作会先弹出确认卡片
            </p>
          </div>
        </div>
      </div>
    </div>
  );
}
