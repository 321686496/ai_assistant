import { FormEvent, useState } from "react";
import { Link, useNavigate } from "react-router-dom";
import { post } from "../api/client";
import { useAuth, User } from "../stores";

export default function Login() {
  const nav = useNavigate();
  const setAuth = useAuth((s) => s.setAuth);
  const [email, setEmail] = useState("");
  const [password, setPassword] = useState("");
  const [err, setErr] = useState("");
  const [busy, setBusy] = useState(false);

  async function submit(e: FormEvent) {
    e.preventDefault();
    setErr("");
    setBusy(true);
    try {
      const r = await post<{ token: string; user: User }>("/api/auth/login", { email, password });
      setAuth(r.token, r.user);
      nav("/home");
    } catch (e) {
      setErr((e as Error).message);
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="auth-wrap">
      <form className="card auth-card" onSubmit={submit}>
        <h1>AI 面试助手</h1>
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
          <Link to="/register">立即注册</Link>
        </div>
      </form>
    </div>
  );
}
