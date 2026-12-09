"use client";

import { FormEvent, useState } from "react";
import Link from "next/link";
import { useRouter } from "next/navigation";
import { normalizeAuth, post } from "@/lib/api";
import { useAuth } from "@/lib/auth";
import { Logo } from "../components/Logo";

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
        <h2>面试官话音落下，<br />参考答案已经就绪。</h2>
        <ul className="auth-feats">
          <li>实时转写，参考回答即时呈现</li>
          <li>模拟面试，AI 面试官逐题演练</li>
          <li>复盘报告，评分与错误点对照</li>
        </ul>
      </aside>
      <main className="auth-main">
        <form className="card auth-card" onSubmit={submit}>
          <h1>登录</h1>
          <div className="sub">面试实时参考回答 · 复盘评分 · 知识库</div>
          <div className="field">
            <input type="email" placeholder="邮箱" value={email} onChange={(e) => setEmail(e.target.value)} required />
          </div>
          <div className="field">
            <input type="password" placeholder="密码" value={password} onChange={(e) => setPassword(e.target.value)} required />
          </div>
          <div className="err">{err}</div>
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
