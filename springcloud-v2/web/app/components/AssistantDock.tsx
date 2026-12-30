"use client";

/**
 * 全局 AI 智能体入口：右下角 FAB + 悬浮窗（dock）+ 放大对话（full，类似主流 AI 对话站点的全屏形态）。
 * 两种形态共用 useAssistantChat 的会话状态（lib/assistant.ts 定稿合同），放大/还原时对话不中断。
 * - 发送返回 SendMessageView{session, userMessage, assistantMessage}；
 * - assistant 消息 toolCalls 为对象 { rounds, calls[] }，逐条渲染工具卡片；
 * - pendingActionId 非空表示待确认动作（create_mock_interview），展示预览并调用确认端点；
 * - 确认失败仍为 HTTP 200，按 status / result.ok 判定成败并在卡片内联展示。
 */
import { useCallback, useEffect, useState } from "react";
import { useRouter } from "next/navigation";
import { useAuth } from "@/lib/auth";
import AssistantStage from "./assistant/AssistantStage";
import { Composer, MessageItem } from "./assistant/AssistantParts";
import { useAssistantChat } from "./assistant/useAssistantChat";
import { useIsomorphicLayoutEffect, useStickToBottom } from "./assistant/useStickToBottom";

type Mode = "closed" | "dock" | "full";
const MODE_KEY = "assistant-mode";

export default function AssistantDock() {
  const { token, user } = useAuth();
  const router = useRouter();
  const [mode, setMode] = useState<Mode>("closed");
  // 记住上次使用的形态（悬浮窗 / 放大），FAB 再次打开时沿用；初始仅在客户端读取，关闭态下不影响首屏渲染
  const [preferred, setPreferred] = useState<Exclude<Mode, "closed">>(() => {
    if (typeof window === "undefined") return "dock";
    try {
      return window.localStorage.getItem(MODE_KEY) === "full" ? "full" : "dock";
    } catch {
      return "dock";
    }
  });
  // 自增即让悬浮窗输入框重新聚焦（新会话后）
  const [focusTick, setFocusTick] = useState(0);
  // 发送/切换会话时强制贴底，与流式内容跟随解耦
  const [scrollTick, setScrollTick] = useState(0);

  const chat = useAssistantChat({ active: mode !== "closed", trackSessions: mode === "full" });
  const scrollResetKey = `${mode}|${chat.sessionId}|${scrollTick}`;
  const { scrollRef, pinned, onScroll, stick, scrollToBottom } =
    useStickToBottom(scrollResetKey);

  const handleSend = useCallback(
    (preset?: string) => {
      setScrollTick((value) => value + 1);
      void chat.send(preset);
    },
    [chat.send],
  );

  useEffect(() => {
    try {
      window.localStorage.setItem(MODE_KEY, preferred);
    } catch {
      /* ignore */
    }
  }, [preferred]);

  useEffect(() => {
    if (!token) setMode("closed");
  }, [token]);

  const openFromFab = useCallback(() => setMode(preferred), [preferred]);
  const expand = useCallback(() => {
    setPreferred("full");
    setMode("full");
  }, []);
  const minimize = useCallback(() => {
    setPreferred("dock");
    setMode("dock");
  }, []);
  const close = useCallback(() => setMode("closed"), []);

  // 放大形态：锁住页面滚动 + Esc 还原为悬浮窗
  useEffect(() => {
    if (mode !== "full") return;
    const previous = document.body.style.overflow;
    document.body.style.overflow = "hidden";
    return () => {
      document.body.style.overflow = previous;
    };
  }, [mode]);

  useEffect(() => {
    if (mode !== "full") return;
    function onKeyDown(event: KeyboardEvent) {
      if (event.key !== "Escape" || event.isComposing) return;
      event.preventDefault();
      minimize();
    }
    window.addEventListener("keydown", onKeyDown);
    return () => window.removeEventListener("keydown", onKeyDown);
  }, [mode, minimize]);

  // 仅在贴底时跟随流式输出；用户上滑看历史时保持当前位置
  useIsomorphicLayoutEffect(() => {
    if (mode === "dock") stick();
  }, [mode, chat.messages, chat.liveMessage, chat.confirmResults, stick]);

  // 放大形态下点击跳转后还原为悬浮窗，避免全屏弹层挡住目标页面
  const jump = useCallback(
    (href: string) => {
      router.push(href);
      if (mode === "full") minimize();
    },
    [router, mode, minimize],
  );

  if (!token) return null;

  return (
    <>
      {mode === "closed" && (
        <button
          type="button"
          className="assistant-fab"
          onClick={openFromFab}
          aria-label="打开 AI 智能体"
        >
          AI
        </button>
      )}

      {mode === "dock" && (
        <section className="card assistant-panel" aria-label="AI 智能体对话">
          <header className="assistant-head">
            <b>AI 智能体</b>
            <div className="assistant-tool-actions">
              <button
                type="button"
                className="ghost btn-sm assistant-expand"
                onClick={expand}
                title="放大对话"
                aria-label="放大对话"
              >
                <svg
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
                  <path d="M9 4v5H4M15 20v-5h5M20 9h-5V4M4 15h5v5" />
                </svg>
                放大
              </button>
              <button
                type="button"
                className="ghost btn-sm"
                onClick={() => {
                  if (chat.sending) return;
                  chat.newSession();
                  setFocusTick((value) => value + 1);
                  setScrollTick((value) => value + 1);
                }}
                disabled={chat.sending}
              >
                新会话
              </button>
              <button type="button" className="ghost btn-sm" onClick={close}>
                收起
              </button>
            </div>
          </header>
          <div className="assistant-messages-wrap">
            <div className="assistant-messages" ref={scrollRef} onScroll={onScroll}>
              {chat.historyLoading && chat.messages.length === 0 ? (
                <p className="hint" role="status">
                  正在加载对话…
                </p>
              ) : chat.messages.length === 0 && !chat.sending ? (
                <p className="hint">
                  可以问我求职流程与系统用法，或让我检索知识库、生成题组、创建模拟面试、生成面试前情提要。涉及配额的操作会先给出确认卡片。
                </p>
              ) : null}
              {chat.messages.map((message) => (
                <MessageItem
                  key={message.id}
                  message={message}
                  variant="dock"
                  confirmingActionId={chat.confirmingActionId}
                  confirmResults={chat.confirmResults}
                  onConfirm={chat.confirm}
                  onJump={jump}
                />
              ))}
              {chat.liveMessage && chat.liveMeta && (
                <MessageItem
                  key="live"
                  message={chat.liveMessage}
                  live={chat.liveMeta}
                  variant="dock"
                  confirmingActionId={chat.confirmingActionId}
                  confirmResults={chat.confirmResults}
                  onConfirm={chat.confirm}
                  onJump={jump}
                />
              )}
            </div>
            {!pinned && (
              <button
                type="button"
                className="assistant-jump-bottom"
                onClick={scrollToBottom}
                aria-label="回到最新消息"
              >
                <svg
                  width="13"
                  height="13"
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
                回到最新{chat.sending ? " · 生成中" : ""}
              </button>
            )}
          </div>
          <Composer
            variant="dock"
            value={chat.input}
            onChange={chat.setInput}
            onSend={handleSend}
            sending={chat.sending}
            focusTick={focusTick}
          />
        </section>
      )}

      {mode === "full" && (
        <AssistantStage
          messages={chat.messages}
          liveMessage={chat.liveMessage}
          liveMeta={chat.liveMeta}
          sessions={chat.sessions}
          sessionsLoaded={chat.sessionsLoaded}
          sessionId={chat.sessionId}
          scrollResetKey={scrollResetKey}
          sending={chat.sending}
          historyLoading={chat.historyLoading}
          input={chat.input}
          confirmingActionId={chat.confirmingActionId}
          confirmResults={chat.confirmResults}
          user={user ? { nickname: user.nickname, email: user.email } : null}
          onInputChange={chat.setInput}
          onSend={handleSend}
          onConfirm={chat.confirm}
          onJump={jump}
          onNewSession={() => {
            setScrollTick((value) => value + 1);
            chat.newSession();
          }}
          onSelectSession={(id) => {
            setScrollTick((value) => value + 1);
            chat.selectSession(id);
          }}
          onMinimize={minimize}
          onClose={close}
        />
      )}
    </>
  );
}
