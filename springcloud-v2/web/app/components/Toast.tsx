"use client";

import { useEffect, useState } from "react";

interface ToastData {
  msg: string;
  err?: boolean;
}

export function showToast(msg: string, err = false): void {
  if (typeof window === "undefined") return;
  window.dispatchEvent(new CustomEvent<ToastData>("app-toast", { detail: { msg, err } }));
}

export function ToastHost() {
  const [toast, setToast] = useState<ToastData | null>(null);

  useEffect(() => {
    let timer: number | null = null;
    const handler = (event: Event) => {
      const detail = (event as CustomEvent<ToastData>).detail;
      setToast(detail);
      if (timer) window.clearTimeout(timer);
      timer = window.setTimeout(() => setToast(null), 3200);
    };
    window.addEventListener("app-toast", handler);
    return () => {
      window.removeEventListener("app-toast", handler);
      if (timer) window.clearTimeout(timer);
    };
  }, []);

  if (!toast) return null;
  return <div className={`toast ${toast.err ? "error" : ""}`}>{toast.msg}</div>;
}
