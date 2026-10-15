import { Navigate, NavLink, Route, Routes, useNavigate } from "react-router-dom";
import { useEffect, useState } from "react";
import { useAuth } from "./stores";
import Login from "./pages/Login";
import Register from "./pages/Register";
import Home from "./pages/Home";
import Live from "./pages/Live";
import Report from "./pages/Report";
import Kb from "./pages/Kb";
import Billing from "./pages/Billing";
import Account from "./pages/Account";
import Admin from "./pages/Admin";

function Shell({ children }: { children: React.ReactNode }) {
  const { user, logout } = useAuth();
  const nav = useNavigate();
  return (
    <>
      <header className="topbar">
        <div className="brand" onClick={() => nav("/home")} style={{ cursor: "pointer" }}>
          🎙 AI 面试助手
        </div>
        <nav>
          <NavLink to="/home">首页</NavLink>
          <NavLink to="/kb">知识库</NavLink>
          <NavLink to="/billing">会员</NavLink>
          <NavLink to="/account">账号</NavLink>
          {user?.is_admin && <NavLink to="/admin">管理后台</NavLink>}
          <button className="ghost" onClick={() => { logout(); nav("/login"); }}>退出</button>
        </nav>
      </header>
      {user && (
        <div style={{ background: "var(--bg-soft)", fontSize: "0.82rem", color: "var(--text-dim)", padding: "6px 22px" }}>
          剩余面试时长 <b style={{ color: "var(--text)" }}>{user.quota_minutes}</b> 分钟 · 复盘分析 <b style={{ color: "var(--text)" }}>{user.report_credits}</b> 次
          {user.plan !== "free" && <> · 当前方案 <b style={{ color: "var(--accent)" }}>{user.plan}</b></>}
        </div>
      )}
      {children}
    </>
  );
}

function Guard({ children }: { children: React.ReactNode }) {
  const token = useAuth((s) => s.token);
  if (!token) return <Navigate to="/login" replace />;
  return <Shell>{children}</Shell>;
}

export default function App() {
  const [toast, setToast] = useState<{ msg: string; err?: boolean } | null>(null);
  useEffect(() => {
    const handler = (e: Event) => {
      const d = (e as CustomEvent).detail as { msg: string; err?: boolean };
      setToast(d);
      window.setTimeout(() => setToast(null), 3200);
    };
    window.addEventListener("app-toast", handler);
    return () => window.removeEventListener("app-toast", handler);
  }, []);

  return (
    <>
      <Routes>
        <Route path="/login" element={<Login />} />
        <Route path="/register" element={<Register />} />
        <Route path="/" element={<Navigate to="/home" replace />} />
        <Route path="/home" element={<Guard><Home /></Guard>} />
        <Route path="/live" element={<Guard><Live /></Guard>} />
        <Route path="/report/:id" element={<Guard><Report /></Guard>} />
        <Route path="/kb" element={<Guard><Kb /></Guard>} />
        <Route path="/billing" element={<Guard><Billing /></Guard>} />
        <Route path="/account" element={<Guard><Account /></Guard>} />
        <Route path="/admin" element={<Guard><Admin /></Guard>} />
        <Route path="*" element={<Navigate to="/home" replace />} />
      </Routes>
      {toast && <div className={`toast ${toast.err ? "error" : ""}`}>{toast.msg}</div>}
    </>
  );
}

export function showToast(msg: string, err = false) {
  window.dispatchEvent(new CustomEvent("app-toast", { detail: { msg, err } }));
}
