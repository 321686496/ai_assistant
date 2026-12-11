"use client";

import Link from "next/link";
import { usePathname, useRouter } from "next/navigation";
import { useEffect } from "react";
import { useAuth } from "@/lib/auth";
import { Logo } from "./Logo";

const NAV = [
  { href: "/home", label: "工作台" },
  { href: "/prepare", label: "面试备考" },
  { href: "/kb", label: "知识库" },
  { href: "/billing", label: "会员" },
  { href: "/account", label: "账号" },
];

export function Shell({ children }: { children: React.ReactNode }) {
  const { user, token, ready, logout } = useAuth();
  const pathname = usePathname();
  const router = useRouter();

  useEffect(() => {
    if (ready && !token) router.replace("/login");
  }, [ready, token, router]);

  if (!ready || !token) return null;

  return (
    <div className="shell">
      <header className="topbar">
        <Link href="/home" className="brand">
          <Logo />
          <span>AI 面试助手</span>
        </Link>
        <nav>
          {NAV.map((item) => (
            <Link key={item.href} href={item.href} className={pathname === item.href ? "active" : ""}>
              {item.label}
            </Link>
          ))}
          {user?.is_admin && (
            <Link href="/admin" className={pathname.startsWith("/admin") ? "active" : ""}>
              管理后台
            </Link>
          )}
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
          <button
            className="ghost btn-sm"
            onClick={() => {
              logout();
              router.push("/login");
            }}
          >
            退出
          </button>
        </div>
      </header>
      {children}
    </div>
  );
}
