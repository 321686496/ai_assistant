"use client";

import { FormEvent, useState } from "react";
import Link from "next/link";
import { useRouter } from "next/navigation";
import { normalizeAuth, post } from "@/lib/api";
import { useAuth } from "@/lib/auth";
import { Logo } from "../components/Logo";
import { ThemeToggle } from "../components/Providers";

export default function LoginPage() {
  const router = useRouter();
  const { setAuth } = useAuth();
  const [email, setEmail] = useState("");
  const [password, setPassword] = useState("");
  const [err, setErr] = useState("");
  const [busy, setBusy] = useState(false);

  async function submit(e: FormEvent) {
    e.preventDefault();
    setErr("");
    setBusy(true);
    try {
      const raw = await post<unknown>("/auth/login", { email, password });
      const auth = normalizeAuth(raw);
      if (!auth.token) throw new Error("登录响应缺少 token");
      setAuth(auth.token, auth.user);
      const next = new URLSearchParams(window.location.search).get("next");
      router.push(next === "billing" ? "/billing" : "/home");
    } catch (e) {
      setErr((e as Error).message);
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="auth-split">
      <aside className="auth-panel">
        <Link href="/" className="brand">
          <Logo />
          <span>AI 面试助手</span>
        </Link>
        <h2>面试官话音落下，<br />参考答案已经就绪。</h2>
        <ul className="auth-feats">
          <li>实时转写，参考回答即时呈现</li>
          <li>模拟面试，AI 面试官逐题演练</li>
          <li>复盘报告，评分与错误点对照</li>
        </ul>
      </aside>
      <main className="auth-main">
        <div className="standalone-controls">
          <Link href="/" className="brand auth-mobile-brand"><Logo />AI 面试助手</Link>
          <ThemeToggle />
        </div>
        <form className="card auth-card" onSubmit={submit}>
          <h1>登录</h1>
          <p className="sub">登录后进入面试工作台。</p>
          <label className="field">
            邮箱
            <input type="email" autoComplete="email" value={email} onChange={(e) => setEmail(e.target.value)} required />
          </label>
          <label className="field">
            密码
            <input type="password" autoComplete="current-password" value={password} onChange={(e) => setPassword(e.target.value)} required />
          </label>
          {err && <p className="err" role="alert">{err}</p>}
          <button style={{ width: "100%" }} disabled={busy}>{busy ? "登录中…" : "登录"}</button>
          <div className="row">
            <span>还没有账号？</span>
            <Link href="/register">立即注册</Link>
          </div>
        </form>
      </main>
    </div>
  );
}
