export interface User {
  id: string;
  email: string;
  nickname: string;
  role?: string;
  plan: string;
  plan_expires_at: number | null;
  quota_minutes: number;
  report_credits: number;
  resume_parse_credits: number;
  is_admin: boolean;
}

export interface Session {
  token: string;
  user: User;
}

const basePath = process.env.NEXT_PUBLIC_BASE_PATH;
const KEY = basePath ? `${basePath}:auth` : "auth";

export function readSession(): Session | null {
  if (typeof window === "undefined") return null;
  try {
    const raw = window.localStorage.getItem(KEY);
    if (!raw) return null;
    const parsed = JSON.parse(raw) as Session;
    if (!parsed || typeof parsed.token !== "string" || !parsed.token) return null;
    return parsed;
  } catch {
    return null;
  }
}

export function writeSession(session: Session): void {
  if (typeof window === "undefined") return;
  try {
    window.localStorage.setItem(KEY, JSON.stringify(session));
  } catch {
    /* 存储不可用时保持内存态 */
  }
}

export function clearSession(): void {
  if (typeof window === "undefined") return;
  try {
    window.localStorage.removeItem(KEY);
  } catch {
    /* ignore */
  }
}

export function readToken(): string | null {
  return readSession()?.token ?? null;
}
