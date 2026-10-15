import { FormEvent, useState } from "react";
import { Link, useNavigate } from "react-router-dom";
import { post } from "../api/client";
import { useAuth, User } from "../stores";

export default function Register() {
  const nav = useNavigate();
  const setAuth = useAuth((s) => s.setAuth);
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
      const r = await post<{ token: string; user: User }>("/api/auth/register", { email, password, nickname });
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
        <h1>注册</h1>
        <div className="sub">注册即赠送免费面试时长与复盘次数</div>
        <div className="field">
          <input type="email" placeholder="邮箱" value={email} onChange={(e) => setEmail(e.target.value)} required />
        </div>
        <div className="field">
          <input placeholder="昵称（可选）" value={nickname} onChange={(e) => setNickname(e.target.value)} />
        </div>
        <div className="field">
          <input type="password" placeholder="密码（至少 8 位）" value={password} onChange={(e) => setPassword(e.target.value)} required />
        </div>
        <div className="err">{err}</div>
        <button style={{ width: "100%" }} disabled={busy}>{busy ? "注册中…" : "注册"}</button>
        <div className="row">
          <span>已有账号？</span>
          <Link to="/login">直接登录</Link>
        </div>
      </form>
    </div>
  );
}
