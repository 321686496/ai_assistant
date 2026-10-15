/**
 * 应用入口与路由结构：
 * - 公开区：/（对外首页）、/login、/register
 * - 客户端：工作台 / 实时面试 / 复盘 / 知识库 / 会员 / 账号（Guard + ClientShell）
 * - 管理后台：/admin（Guard + 后台内部自带控制台布局）
 */
import { Link, Navigate, NavLink, Route, Routes, useLocation, useNavigate } from "react-router-dom";
import { useEffect, useState } from "react";
import { useAuth } from "./stores";
import Login from "./pages/Login";
import Register from "./pages/Register";
import Landing from "./pages/Landing";
import Home from "./pages/Home";
import Live from "./pages/Live";
import Report from "./pages/Report";
import Kb from "./pages/Kb";
import Billing from "./pages/Billing";
import Account from "./pages/Account";
import Admin from "./pages/Admin";

/** 品牌标志（声波符号） */
export function Logo({ size = 26 }: { size?: number }) {
  return (
    <svg width={size} height={size} viewBox="0 0 32 32" fill="none" aria-hidden="true">
      <rect x="1" y="1" width="30" height="30" rx="9" fill="var(--accent)" fillOpacity="0.16" stroke="var(--accent)" strokeOpacity="0.5" />
      <rect x="9" y="12" width="2.6" height="8" rx="1.3" fill="var(--accent)" />
      <rect x="14.7" y="8" width="2.6" height="16" rx="1.3" fill="var(--accent)" />
      <rect x="20.4" y="13.5" width="2.6" height="5" rx="1.3" fill="var(--accent)" />
    </svg>
  );
}

/** 客户端壳层：顶栏导航 + 配额胶囊 */
function ClientShell({ children }: { children: React.ReactNode }) {
  const { user, logout } = useAuth();
  const nav = useNavigate();
  return (
    <div className="shell">
      <header className="topbar">
        <Link to="/home" className="brand">
          <Logo />
          <span>AI 面试助手</span>
        </Link>
        <nav>
          <NavLink to="/home">工作台</NavLink>
          <NavLink to="/kb">知识库</NavLink>
          <NavLink to="/billing">会员</NavLink>
          <NavLink to="/account">账号</NavLink>
          {user?.is_admin && <NavLink to="/admin">管理后台</NavLink>}
        </nav>
        <div className="top-right">
          {user && (
            <div className="quota-chip" title="剩余面试时长 / 复盘次数">
              <span className="num">{user.quota_minutes}</span> 分钟
              <i className="sep" />
              <span className="num">{user.report_credits}</span> 次复盘
              {user.plan !== "free" && (
                <>
                  <i className="sep" />
                  <span className="badge">{user.plan}</span>
                </>
              )}
            </div>
          )}
          <button className="ghost btn-sm" onClick={() => { logout(); nav("/login"); }}>退出</button>
        </div>
      </header>
      {children}
    </div>
  );
}

/** 登录守卫 */
function Guard({ children }: { children: React.ReactNode }) {
  const token = useAuth((s) => s.token);
  if (!token) return <Navigate to="/login" replace />;
  return <ClientShell>{children}</ClientShell>;
}

/** 未登录访问兜底路由：已登录去工作台，否则回首页 */
function Fallback() {
  const token = useAuth((s) => s.token);
  return <Navigate to={token ? "/home" : "/"} replace />;
}

export default function App() {
  const [toast, setToast] = useState<{ msg: string; err?: boolean } | null>(null);
  const loc = useLocation();
  useEffect(() => {
    const handler = (e: Event) => {
      const d = (e as CustomEvent).detail as { msg: string; err?: boolean };
      setToast(d);
      window.setTimeout(() => setToast(null), 3200);
    };
    window.addEventListener("app-toast", handler);
    return () => window.removeEventListener("app-toast", handler);
  }, []);
  useEffect(() => {
    // 路由切换回到顶部（管理后台侧边栏为 sticky 布局，避免残留滚动位置）
    window.scrollTo(0, 0);
  }, [loc.pathname]);

  return (
    <>
      <Routes>
        <Route path="/" element={<Landing />} />
        <Route path="/login" element={<Login />} />
        <Route path="/register" element={<Register />} />
        <Route path="/home" element={<Guard><Home /></Guard>} />
        <Route path="/live" element={<Guard><Live /></Guard>} />
        <Route path="/report/:id" element={<Guard><Report /></Guard>} />
        <Route path="/kb" element={<Guard><Kb /></Guard>} />
        <Route path="/billing" element={<Guard><Billing /></Guard>} />
        <Route path="/account" element={<Guard><Account /></Guard>} />
        <Route path="/admin" element={<Guard><Admin /></Guard>} />
        <Route path="*" element={<Fallback />} />
      </Routes>
      {toast && <div className={`toast ${toast.err ? "error" : ""}`}>{toast.msg}</div>}
    </>
  );
}

export function showToast(msg: string, err = false) {
  window.dispatchEvent(new CustomEvent("app-toast", { detail: { msg, err } }));
}
