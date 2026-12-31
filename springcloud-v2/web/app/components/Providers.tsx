"use client";

import { useEffect } from "react";
import { usePathname } from "next/navigation";
import { AuthProvider } from "@/lib/auth";
import AssistantDock from "./AssistantDock";
import { ToastHost } from "./Toast";

function ScrollToTop() {
  const pathname = usePathname();
  useEffect(() => {
    if (pathname === "/" && window.location.hash) return;
    window.scrollTo(0, 0);
  }, [pathname]);
  return null;
}

export function ThemeToggle() {
  function toggleTheme() {
    const root = document.documentElement;
    const next = root.dataset.theme === "dark" ? "light" : "dark";
    root.dataset.theme = next;
    try { localStorage.setItem("interview-theme", next); } catch {}
  }

  return (
    <button type="button" className="ghost theme-toggle" onClick={toggleTheme}>
      <span className="theme-to-dark">深色模式</span>
      <span className="theme-to-light">浅色模式</span>
    </button>
  );
}

export function Providers({ children }: { children: React.ReactNode }) {
  useEffect(() => {
    try {
      const saved = localStorage.getItem("interview-theme");
      if (saved === "dark" || saved === "light") document.documentElement.dataset.theme = saved;
    } catch {}
  }, []);

  return (
    <AuthProvider>
      <ScrollToTop />
      {children}
      <AssistantDock />
      <ToastHost />
    </AuthProvider>
  );
}
