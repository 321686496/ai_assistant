"use client";

import { FormEvent, useState } from "react";
import Link from "next/link";
import { useRouter } from "next/navigation";
import { normalizeAuth, post } from "@/lib/api";
import { useAuth } from "@/lib/auth";
import { Logo } from "../components/Logo";
import { ThemeToggle } from "../components/Providers";

export default function RegisterPage() {
  const router = useRouter();
  const { setAuth } = useAuth();
  const [email, setEmail] = useState("");
  const [nickname, setNickname] = useState("");
  const [password, setPassword] = useState("");
  const [err, setErr] = useState("");
  const [busy, setBusy] = useState(false);

  async function submit(e: FormEvent) {
    e.preventDefault();
    setErr("");
    if (password.length < 8) {
      setErr("密码至少 8 位");
      return;
    }
    setBusy(true);
    try {
      const raw = await post<unknown>("/auth/register", { email, password, nickname });
      const auth = normalizeAuth(raw);
      if (!auth.token) throw new Error("注册响应缺少 token");
      setAuth(auth.token, auth.user);
      router.push("/home");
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
        <h2>下一场面试，<br />带上一个 AI 副驾。</h2>
        <ul className="auth-feats">
          <li>注册即赠送免费面试时长与复盘次数</li>
          <li>浏览器打开即用，无需安装</li>
          <li>可上传自己的资料完善知识库</li>
        </ul>
      </aside>
      <main className="auth-main">
        <div className="standalone-controls">
          <Link href="/" className="brand auth-mobile-brand"><Logo />AI 面试助手</Link>
          <ThemeToggle />
        </div>
        <form className="card auth-card" onSubmit={submit}>
          <h1>创建账号</h1>
          <p className="sub">注册即赠送免费面试时长与复盘次数。</p>
          <label className="field">
            邮箱
            <input type="email" autoComplete="email" value={email} onChange={(e) => setEmail(e.target.value)} required />
          </label>
          <label className="field">
            昵称（可选）
            <input autoComplete="nickname" value={nickname} onChange={(e) => setNickname(e.target.value)} />
          </label>
          <label className="field">
            密码（至少 8 位）
            <input type="password" autoComplete="new-password" value={password} onChange={(e) => setPassword(e.target.value)} required />
          </label>
          {err && <p className="err" role="alert">{err}</p>}
          <button style={{ width: "100%" }} disabled={busy}>{busy ? "注册中…" : "注册"}</button>
          <div className="row">
            <span>已有账号？</span>
            <Link href="/login">直接登录</Link>
          </div>
        </form>
      </main>
    </div>
  );
}
