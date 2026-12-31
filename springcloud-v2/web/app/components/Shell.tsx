"use client";

import Link from "next/link";
import { usePathname, useRouter } from "next/navigation";
import { useEffect, useState } from "react";
import { useAuth } from "@/lib/auth";
import { useAdminAccess } from "@/lib/admin-access";
import { planLabel } from "@/lib/format";
import { Logo } from "./Logo";
import { ThemeToggle } from "./Providers";

const NAV = [
  { href: "/home", label: "工作台", icon: "M3 3h7v7H3zM14 3h7v7h-7zM3 14h7v7H3zM14 14h7v7h-7z" },
  { href: "/prepare", label: "面试备考", icon: "M4 4h16v12H9l-5 4zM8 8h8M8 12h5" },
  { href: "/kb", label: "知识库", icon: "M12 6c-3-2-6-2-9-1v14c3-1 6-1 9 1 3-2 6-2 9-1V5c-3-1-6-1-9 1v14" },
  { href: "/billing", label: "会员", icon: "M3 6h18v13H3zM3 10h18M7 15h4" },
  { href: "/account", label: "账号", icon: "M16 8a4 4 0 1 1-8 0 4 4 0 0 1 8 0ZM4 21a8 8 0 0 1 16 0" },
];
// 计划五：求职管道导航组
const CAREER_NAV = [
  { href: "/pipeline", label: "求职管道", icon: "M4 4h6v6H4zM14 4h6v6h-6zM4 14h6v6H4zM14 14h6v6h-6zM10 7h4M7 10v4M17 10v4M10 17h4" },
  { href: "/positions", label: "职位", icon: "M5 4h14v16l-7-4-7 4zM9 9h6M9 12h4" },
  { href: "/resumes", label: "简历", icon: "M6 3h9l4 4v14H6zM9 9h6M9 13h6M9 17h4" },
  { href: "/interview-prep", label: "面试准备", icon: "M12 3a9 9 0 1 0 9 9M12 3v9l6 4" },
  { href: "/offers", label: "Offer", icon: "M3 10l9-6 9 6-9 6zM7 12v5c0 1 2 3 5 3s5-2 5-3v-5" },
  { href: "/onboarding", label: "入职计划", icon: "M4 5h16v15H4zM4 9h16M9 13l2 2 4-4" },
];
// 计划五：刷题导航组
const PRACTICE_NAV = [
  { href: "/practice", label: "刷题", icon: "M5 4h14v5H5zM5 13h6v7H5zM13 13h6v7h-6zM8 9.5h.01M16 9.5h.01" },
  { href: "/review", label: "错题复盘", icon: "M12 3a9 9 0 1 0 9 9M12 3v9l-5 3" },
];
const ADMIN = { href: "/admin", label: "管理后台", icon: "M12 3 3 7v5c0 4 4 8 9 10 5-2 9-6 9-10V7zM8 12l3 3 5-6" };

export function Shell({ children }: { children: React.ReactNode }) {
  const { user, token, ready, logout } = useAuth();
  const { access } = useAdminAccess(token);
  const pathname = usePathname();
  const router = useRouter();
  const [menuOpen, setMenuOpen] = useState(false);
  const focused = pathname === "/live";
  const current = pathname.startsWith("/report/") ? "/home" : pathname;
  const allNav = [...NAV, ...CAREER_NAV, ...PRACTICE_NAV, ADMIN];

  useEffect(() => {
    if (ready && !token) router.replace("/login");
  }, [ready, token, router]);

  if (!ready || !token) return null;

  return (
    <div className={`shell${focused ? " shell-focus" : ""}`}>
      {!focused && (
        <aside className="workspace-side">
          <div className="workspace-brand-row">
            <Link href="/home" className="brand" onClick={() => setMenuOpen(false)}><Logo size={32} />AI 面试助手</Link>
            <button type="button" className="ghost workspace-menu" aria-expanded={menuOpen} aria-controls="workspace-nav" onClick={() => setMenuOpen(!menuOpen)}>
              {menuOpen ? "收起导航" : "展开导航"}
            </button>
          </div>
          <nav id="workspace-nav" className={`workspace-nav${menuOpen ? " is-open" : ""}`} aria-label="工作区导航">
            {NAV.map((item) => (
              <Link key={item.href} href={item.href} aria-current={current === item.href ? (pathname === item.href ? "page" : "location") : undefined} onClick={() => setMenuOpen(false)}>
                <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.6" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true"><path d={item.icon} /></svg>
                {item.label}
              </Link>
            ))}
            <span className="workspace-nav-label">求职管道</span>
            {CAREER_NAV.map((item) => (
              <Link key={item.href} href={item.href} aria-current={current === item.href ? (pathname === item.href ? "page" : "location") : undefined} onClick={() => setMenuOpen(false)}>
                <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.6" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true"><path d={item.icon} /></svg>
                {item.label}
              </Link>
            ))}
            <span className="workspace-nav-label">刷题复盘</span>
            {PRACTICE_NAV.map((item) => (
              <Link key={item.href} href={item.href} aria-current={current === item.href ? (pathname === item.href ? "page" : "location") : undefined} onClick={() => setMenuOpen(false)}>
                <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.6" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true"><path d={item.icon} /></svg>
                {item.label}
              </Link>
            ))}
            {!!access?.permissions.length && (
              <Link href={ADMIN.href} aria-current={current === ADMIN.href ? "page" : undefined} onClick={() => setMenuOpen(false)}>
                <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.6" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true"><path d={ADMIN.icon} /></svg>
                {ADMIN.label}
              </Link>
            )}
          </nav>
          {user && (
            <Link href="/account" className="workspace-profile">
              <span className="workspace-avatar" aria-hidden="true">{Array.from(user.nickname.trim() || user.email)[0]?.toUpperCase()}</span>
              <span><strong>{user.nickname || "我的账号"}</strong><small>{user.email}</small></span>
            </Link>
          )}
        </aside>
      )}
      <div className="workspace-body">
        <header className="topbar">
          {focused ? <Link href="/home" className="brand"><Logo />返回工作台</Link> : <span className="workspace-location">{pathname.startsWith("/report/") ? "面试复盘" : allNav.find((item) => item.href === pathname)?.label}</span>}
          <div className="top-right">
            {user && (
              <Link href="/billing" className="quota-chip" title="剩余面试时长、复盘次数与简历解析次数">
                <span className="num">{user.quota_minutes}</span> 分钟
                <i className="sep" />
                <span className="num">{user.report_credits}</span> 次复盘
                <i className="sep" />
                <span className="num">{user.resume_parse_credits}</span> 次解析
                {user.plan !== "free" && <span className="badge">{planLabel(user.plan)}</span>}
              </Link>
            )}
            <ThemeToggle />
            <button className="ghost btn-sm" onClick={() => { logout(); router.push("/login"); }}>退出</button>
          </div>
        </header>
        {children}
      </div>
    </div>
  );
}
