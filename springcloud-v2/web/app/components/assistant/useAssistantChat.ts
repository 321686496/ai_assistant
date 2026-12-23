"use client";

/**
 * 全局智能体的会话状态：当前会话、消息列表、发送/确认动作、历史会话列表。
 * 悬浮窗（dock）与放大对话（full）共用同一份状态，切换形态时对话不中断。
 */
import { useCallback, useEffect, useRef, useState } from "react";
import { ApiError } from "@/lib/api";
import {
  ActionConfirmView,
  AssistantMessage,
  AssistantSession,
  confirmAction,
  confirmErrorText,
  createSession,
  fetchMessages,
  isConfirmSuccess,
  listSessions,
  sendMessage,
} from "@/lib/assistant";
import { errText } from "@/lib/format";
import { showToast } from "../Toast";

const SESSION_KEY = "assistant-session";

function textOf(value: unknown): string {
  if (value === null || value === undefined) return "";
  const text = String(value);
  return text === "null" ? "" : text;
}

export interface AssistantChatOptions {
  /** 面板是否打开（悬浮窗或放大形态）；关闭时不拉取历史 */
  active: boolean;
  /** 是否维护历史会话列表（放大形态的侧栏需要） */
  trackSessions: boolean;
}

export function useAssistantChat({ active, trackSessions }: AssistantChatOptions) {
  const [sessionId, setSessionId] = useState("");
  const [messages, setMessages] = useState<AssistantMessage[]>([]);
  const [sessions, setSessions] = useState<AssistantSession[]>([]);
  const [sessionsLoaded, setSessionsLoaded] = useState(false);
  const [historyLoading, setHistoryLoading] = useState(false);
  const [input, setInput] = useState("");
  const [sending, setSending] = useState(false);
  const [confirmingActionId, setConfirmingActionId] = useState("");
  const [confirmResults, setConfirmResults] = useState<Record<string, ActionConfirmView>>({});
  // 新建会话时跳过首次历史拉取，避免并发请求回写覆盖刚发出的消息
  const skipFetchRef = useRef("");

  useEffect(() => {
    try {
      setSessionId(window.localStorage.getItem(SESSION_KEY) ?? "");
    } catch {
      /* 存储不可用时仅保留内存态 */
    }
  }, []);

  const forgetSession = useCallback(() => {
    try {
      window.localStorage.removeItem(SESSION_KEY);
    } catch {
      /* ignore */
    }
    setSessionId("");
    setMessages([]);
  }, []);

  useEffect(() => {
    if (!active || !sessionId) {
      setHistoryLoading(false);
      return;
    }
    if (skipFetchRef.current === sessionId) {
      skipFetchRef.current = "";
      setHistoryLoading(false);
      return;
    }
    let cancelled = false;
    setHistoryLoading(true);
    fetchMessages(sessionId)
      .then((list) => {
        if (cancelled) return;
        setMessages(list);
        setHistoryLoading(false);
      })
      .catch((e: unknown) => {
        if (cancelled) return;
        setHistoryLoading(false);
        if (e instanceof ApiError && e.status === 404) {
          forgetSession();
          return;
        }
        showToast(errText(e), true);
      });
    return () => {
      cancelled = true;
    };
  }, [active, sessionId, forgetSession]);

  const refreshSessions = useCallback(async () => {
    try {
      setSessions(await listSessions());
    } catch {
      /* 侧栏历史加载失败不打断当前对话 */
    } finally {
      setSessionsLoaded(true);
    }
  }, []);

  useEffect(() => {
    if (!trackSessions) return;
    void refreshSessions();
  }, [trackSessions, refreshSessions]);

  const upsertSession = useCallback((session: AssistantSession) => {
    setSessions((prev) => [session, ...prev.filter((item) => item.id !== session.id)]);
  }, []);

  const send = useCallback(
    async (preset?: string) => {
      const text = (preset ?? input).trim();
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
        let sid = sessionId;
        if (!sid) {
          const created = await createSession();
          try {
            window.localStorage.setItem(SESSION_KEY, created.id);
          } catch {
            /* ignore */
          }
          skipFetchRef.current = created.id;
          setSessionId(created.id);
          sid = created.id;
        }
        const data = await sendMessage(sid, text);
        setMessages((prev) => {
          const next = prev.filter((item) => item.id !== localId);
          if (data.userMessage) next.push(data.userMessage);
          if (data.assistantMessage) next.push(data.assistantMessage);
          return next;
        });
        if (data.session) upsertSession(data.session);
        if (trackSessions) void refreshSessions();
      } catch (e) {
        setMessages((prev) => prev.filter((item) => item.id !== localId));
        // 发送失败时把原文还给输入框，避免用户重新打字
        setInput((prev) => prev || text);
        showToast(errText(e), true);
      } finally {
        setSending(false);
      }
    },
    [input, sending, sessionId, trackSessions, refreshSessions, upsertSession],
  );

  const confirm = useCallback(
    async (actionId: string, toolName: string) => {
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
    },
    [sessionId, confirmingActionId],
  );

  const newSession = useCallback(() => {
    if (sending) return;
    skipFetchRef.current = "";
    setInput("");
    setConfirmResults({});
    forgetSession();
  }, [sending, forgetSession]);

  const selectSession = useCallback(
    (id: string) => {
      if (sending || !id || id === sessionId) return;
      skipFetchRef.current = "";
      setMessages([]);
      setSessionId(id);
      try {
        window.localStorage.setItem(SESSION_KEY, id);
      } catch {
        /* ignore */
      }
    },
    [sending, sessionId],
  );

  return {
    sessionId,
    messages,
    sessions,
    sessionsLoaded,
    historyLoading,
    input,
    setInput,
    sending,
    confirmingActionId,
    confirmResults,
    send,
    confirm,
    newSession,
    selectSession,
    refreshSessions,
  };
}
