"use client";

/**
 * 对话流的「贴底跟随」滚动：
 * - 用户停在底部时，AI 流式输出会持续跟随最新内容；
 * - 用户主动向上滚动查看历史后，立即解除跟随，后续 token 不再抢占视口；
 * - 切换会话、发出新消息或点击「回到最新」时重新贴底。
 */
import { useCallback, useEffect, useLayoutEffect, useRef, useState } from "react";

/** 客户端用 useLayoutEffect 避免内容闪烁，SSR 期间退化为 useEffect 以免产生警告 */
export const useIsomorphicLayoutEffect =
  typeof window !== "undefined" ? useLayoutEffect : useEffect;

const DEFAULT_THRESHOLD = 48;

export function useStickToBottom(resetKey: string, threshold = DEFAULT_THRESHOLD) {
  const scrollRef = useRef<HTMLDivElement>(null);
  const pinnedRef = useRef(true);
  const [pinned, setPinned] = useState(true);
  const prevResetRef = useRef(resetKey);

  const updatePinned = useCallback((value: boolean) => {
    if (pinnedRef.current !== value) {
      pinnedRef.current = value;
      setPinned(value);
    }
  }, []);

  /** 内容更新后调用；force=true 用于主动回到底部（切换会话/发送/点击按钮） */
  const stick = useCallback(
    (force = false) => {
      const el = scrollRef.current;
      if (!el) return;
      if (force || pinnedRef.current) {
        el.scrollTop = el.scrollHeight;
        updatePinned(true);
      }
    },
    [updatePinned],
  );

  const onScroll = useCallback(() => {
    const el = scrollRef.current;
    if (!el) return;
    const distance = el.scrollHeight - el.scrollTop - el.clientHeight;
    updatePinned(distance <= threshold);
  }, [threshold, updatePinned]);

  useIsomorphicLayoutEffect(() => {
    if (prevResetRef.current !== resetKey) {
      prevResetRef.current = resetKey;
      stick(true);
    }
  }, [resetKey, stick]);

  const scrollToBottom = useCallback(() => {
    const el = scrollRef.current;
    if (!el) return;
    pinnedRef.current = true;
    setPinned(true);
    el.scrollTo({ top: el.scrollHeight, behavior: "smooth" });
  }, []);

  return { scrollRef, pinned, onScroll, stick, scrollToBottom };
}
