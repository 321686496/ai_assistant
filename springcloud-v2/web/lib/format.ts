export function fmtDate(seconds: number | null): string {
  if (!seconds) return "—";
  const d = new Date(seconds * 1000);
  const pad = (n: number) => String(n).padStart(2, "0");
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}`;
}

export function fmtDuration(totalSeconds: number): string {
  const s = Math.max(0, Math.round(totalSeconds || 0));
  const m = Math.floor(s / 60);
  const rest = s % 60;
  return `${String(m).padStart(2, "0")}:${String(rest).padStart(2, "0")}`;
}

export function fmtMoney(cents: number): string {
  return `¥${(Math.max(0, cents) / 100).toFixed(2)}`;
}

export function fmtFileSize(bytes: number): string {
  if (!bytes) return "—";
  if (bytes < 1024) return `${bytes} B`;
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`;
  return `${(bytes / 1024 / 1024).toFixed(2)} MB`;
}

export function planLabel(plan: string): string {
  const map: Record<string, string> = {
    free: "免费版",
    pro: "专业版",
    max: "旗舰版",
    pro_monthly: "专业版（月付）",
    pro_yearly: "专业版（年付）",
    team: "团队版",
  };
  return map[plan] || plan;
}

export function statusLabel(status: string): string {
  const map: Record<string, string> = {
    pending: "生成中",
    ready: "已就绪",
    failed: "生成失败",
    none: "未生成",
    generating: "生成中",
    recording: "录制中",
    connecting: "连接中",
    paused: "已暂停",
    stopped: "已结束",
    ended: "已结束",
    error: "连接异常",
    paid: "已支付",
    pending_payment: "待支付",
    cancelled: "已取消",
  };
  return map[String(status).toLowerCase()] || status || "—";
}

export function errText(err: unknown): string {
  if (err instanceof Error && err.message) return err.message;
  if (typeof err === "string" && err) return err;
  return "操作失败，请稍后重试";
}

/** 首字母头像文字 */
export function initials(value: string): string {
  const text = (value || "").trim();
  if (!text) return "U";
  return text.slice(0, 1).toUpperCase();
}
