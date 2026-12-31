import { clearSession, readToken, User } from "./session";

// 允许显式传入空字符串，表示与页面同源，由反向代理转发到网关
const RAW_BASE =
  process.env.NEXT_PUBLIC_API_BASE ??
  process.env.NEXT_PUBLIC_API_BASE_URL ??
  (process.env.NEXT_PUBLIC_BASE_PATH ? "" : "http://localhost:8080");
const BASE = RAW_BASE.replace(/\/+$/, "") || (process.env.NEXT_PUBLIC_BASE_PATH ?? "");

const PREFIX = "/api/v2";

export class ApiError extends Error {
  status: number;

  constructor(status: number, message: string) {
    super(message);
    this.name = "ApiError";
    this.status = status;
  }
}

type UnauthorizedHandler = () => void;
let unauthorizedHandler: UnauthorizedHandler | null = null;

export function onUnauthorized(handler: UnauthorizedHandler): () => void {
  unauthorizedHandler = handler;
  return () => {
    if (unauthorizedHandler === handler) unauthorizedHandler = null;
  };
}

function notifyUnauthorized(): void {
  clearSession();
  if (unauthorizedHandler) {
    try {
      unauthorizedHandler();
    } catch {
      /* ignore */
    }
  }
}

/** 供自定义 fetch 链路（如 SSE 流式请求）在收到 401 时复用全局登出与跳转登录处理 */
export function handleUnauthorized(): void {
  notifyUnauthorized();
}

/** 凭证校验类接口：401 是"账号或密码不正确"，不是会话过期 */
function isCredentialPath(path: string): boolean {
  return path === "/auth/login" || path === "/auth/register";
}

function extractError(payload: unknown, status: number): string {
  if (payload && typeof payload === "object") {
    const body = payload as Record<string, unknown>;
    const error = body.error;
    if (error && typeof error === "object") {
      const message = (error as Record<string, unknown>).message;
      if (typeof message === "string" && message) return message;
    }
    for (const key of ["message", "detail", "error"]) {
      const value = body[key];
      if (typeof value === "string" && value) return value;
    }
  }
  return `请求失败 (${status})`;
}

async function request<T>(path: string, init: RequestInit = {}): Promise<T> {
  const headers = new Headers(init.headers);
  const isForm = typeof FormData !== "undefined" && init.body instanceof FormData;
  if (!isForm && init.body !== undefined && !headers.has("Content-Type")) {
    headers.set("Content-Type", "application/json");
  }
  const token = readToken();
  if (token) headers.set("Authorization", `Bearer ${token}`);
  headers.set("Accept", "application/json");

  let res: Response;
  try {
    res = await fetch(`${BASE}${PREFIX}${path}`, { ...init, headers });
  } catch {
    throw new ApiError(0, "网络异常，请检查服务是否可用");
  }

  const text = await res.text();
  let payload: unknown = null;
  if (text) {
    try {
      payload = JSON.parse(text);
    } catch {
      payload = text;
    }
  }

  if (res.status === 401) {
    // 登录/注册接口的 401 表示账号或密码不正确，不能按会话过期处理
    if (isCredentialPath(path)) {
      throw new ApiError(401, extractError(payload, 401));
    }
    notifyUnauthorized();
    throw new ApiError(401, "登录已过期，请重新登录");
  }

  if (!res.ok) {
    throw new ApiError(res.status, extractError(payload, res.status));
  }
  if (payload && typeof payload === "object" && "success" in payload) {
    const body = payload as Record<string, unknown>;
    if (body.success === false) {
      throw new ApiError(res.status, extractError(payload, res.status));
    }
    if ("data" in body) return body.data as T;
  }
  return payload as T;
}

export function apiBase(): string {
  return BASE;
}

export function wsUrl(token: string): string {
  // 同源部署时按当前页面协议与域名拼接 WebSocket 地址
  let base = BASE;
  if ((base === "" || base.startsWith("/")) && typeof window !== "undefined") {
    const scheme = window.location.protocol === "https:" ? "wss" : "ws";
    base = `${scheme}://${window.location.host}${base}`;
  } else {
    base = base.replace(/^http/, "ws");
  }
  return `${base}/ws/interview?token=${encodeURIComponent(token)}`;
}

export function get<T>(path: string): Promise<T> {
  return request<T>(path, { method: "GET", cache: "no-store" });
}

export function post<T>(path: string, body?: unknown): Promise<T> {
  const payload =
    body === undefined || (typeof FormData !== "undefined" && body instanceof FormData)
      ? (body as BodyInit | undefined)
      : JSON.stringify(body);
  return request<T>(path, { method: "POST", body: payload });
}

export function patch<T>(path: string, body?: unknown): Promise<T> {
  return request<T>(path, {
    method: "PATCH",
    body: body === undefined ? undefined : JSON.stringify(body),
  });
}

export function put<T>(path: string, body?: unknown): Promise<T> {
  return request<T>(path, {
    method: "PUT",
    body: body === undefined ? undefined : JSON.stringify(body),
  });
}

export function del<T>(path: string): Promise<T> {
  return request<T>(path, { method: "DELETE" });
}

/** 带认证的原始请求，用于下载音频等二进制资源 */
export async function authFetch(path: string): Promise<Response> {
  const headers = new Headers();
  const token = readToken();
  if (token) headers.set("Authorization", `Bearer ${token}`);
  let res: Response;
  try {
    res = await fetch(`${BASE}${PREFIX}${path}`, { headers });
  } catch {
    throw new ApiError(0, "网络异常，请检查服务是否可用");
  }
  if (res.status === 401) {
    notifyUnauthorized();
    throw new ApiError(401, "登录已过期，请重新登录");
  }
  if (!res.ok) throw new ApiError(res.status, `下载失败 (${res.status})`);
  return res;
}

type Raw = Record<string, unknown>;

export function asRecord(value: unknown): Raw {
  return value && typeof value === "object" ? (value as Raw) : {};
}

export function asArray(value: unknown): Raw[] {
  return Array.isArray(value) ? value.map(asRecord) : [];
}

function str(value: unknown, fallback = ""): string {
  return typeof value === "string" ? value : fallback;
}

function num(value: unknown, fallback = 0): number {
  const parsed = typeof value === "number" ? value : Number(value);
  return Number.isFinite(parsed) ? parsed : fallback;
}

export function toEpochSeconds(value: unknown): number | null {
  if (value === null || value === undefined || value === "") return null;
  if (typeof value === "number") {
    if (!Number.isFinite(value) || value <= 0) return null;
    return value > 1e12 ? Math.floor(value / 1000) : Math.floor(value);
  }
  if (typeof value === "string") {
    const trimmed = value.trim();
    if (/^\d+$/.test(trimmed)) return toEpochSeconds(Number(trimmed));
    const parsed = Date.parse(trimmed);
    return Number.isNaN(parsed) ? null : Math.floor(parsed / 1000);
  }
  return null;
}

export function normalizeUser(raw: unknown): User {
  const u = asRecord(raw);
  const role = str(u.role, "");
  const adminFlag = Boolean(u.is_admin ?? u.admin ?? (role === "ADMIN" || role === "admin"));
  return {
    id: str(u.id),
    email: str(u.email),
    nickname: str(u.nickname),
    role,
    plan: str(u.plan, "free"),
    plan_expires_at: toEpochSeconds(u.plan_expires_at ?? u.planExpiresAt),
    quota_minutes: num(u.quota_minutes ?? u.quotaMinutes),
    report_credits: num(u.report_credits ?? u.reportCredits),
    resume_parse_credits: num(u.resume_parse_credits ?? u.resumeParseCredits),
    is_admin: adminFlag,
  };
}

export interface AuthPayload {
  token: string;
  user: User;
}

export function normalizeAuth(raw: unknown): AuthPayload {
  const body = asRecord(raw);
  return {
    token: str(body.token) || str(body.accessToken) || str(body.access_token),
    user: normalizeUser(body.user),
  };
}
