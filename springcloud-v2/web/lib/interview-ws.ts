/**
 * 面试实时 WebSocket 封装：
 * - 音频二进制帧 + JSON 控制消息
 * - 断线指数退避重连 + attach 续传
 * - 事件写入 live store，sessionStorage 保存 interview_id / last_seq
 */
import { wsUrl } from "./api";
import { readToken } from "./session";
import { liveStore, RagRef, Speaker } from "./store";

type Handler = (msg: Record<string, unknown>) => void;

const basePath = process.env.NEXT_PUBLIC_BASE_PATH;
const sessionKey = (key: string) => basePath ? `${basePath}:${key}` : key;
const KEY_INTERVIEW = sessionKey("interview_id");
const KEY_SEQ = sessionKey("last_seq");
const KEY_STARTED = sessionKey("started_at");

export function clearLiveSession(): void {
  if (typeof window === "undefined") return;
  window.sessionStorage.removeItem(KEY_INTERVIEW);
  window.sessionStorage.removeItem(KEY_SEQ);
  window.sessionStorage.removeItem(KEY_STARTED);
}

export class InterviewWS {
  private ws: WebSocket | null = null;
  private audioQueue: ArrayBuffer[] = [];
  private lastSeq = 0;
  private retry = 0;
  private closedByUser = false;
  private pingTimer: number | null = null;
  onDown: Handler = () => {};
  onOpen: () => void = () => {};
  interviewId: string | null = null;

  constructor() {
    if (typeof window !== "undefined") {
      this.interviewId = window.sessionStorage.getItem(KEY_INTERVIEW);
      this.lastSeq = Number(window.sessionStorage.getItem(KEY_SEQ) || 0) || 0;
    }
  }

  connect(): void {
    const token = readToken();
    if (!token) return;
    const live = liveStore.get();
    liveStore.patch({ status: live.interviewId ? "recording" : "connecting" });

    const ws = new WebSocket(wsUrl(token));
    ws.binaryType = "arraybuffer";
    this.ws = ws;

    ws.onopen = () => {
      this.retry = 0;
      if (this.interviewId) {
        this.send({ type: "attach", interview_id: this.interviewId, last_utterance_seq: this.lastSeq });
      }
      this.pingTimer = window.setInterval(() => this.send({ type: "ping" }), 10000);
      const queue = this.audioQueue.splice(0);
      for (const buf of queue) this.sendAudio(buf);
      this.onOpen();
    };

    ws.onmessage = (ev) => {
      if (typeof ev.data !== "string") return;
      let msg: Record<string, unknown>;
      try {
        msg = JSON.parse(ev.data) as Record<string, unknown>;
      } catch {
        return;
      }
      this.handle(msg);
    };

    ws.onclose = () => {
      if (this.pingTimer) window.clearInterval(this.pingTimer);
      this.pingTimer = null;
      if (this.closedByUser) return;
      const live = liveStore.get();
      if (live.status === "stopped" || live.status === "idle") return;
      const delay = Math.min(8000, 500 * 2 ** this.retry++);
      window.setTimeout(() => {
        if (!this.closedByUser) {
          const current = liveStore.get().status;
          if (current !== "stopped" && current !== "idle") this.connect();
        }
      }, delay);
    };

    ws.onerror = () => ws.close();
  }

  private handle(msg: Record<string, unknown>): void {
    const type = msg.type as string;
    switch (type) {
      case "session_started": {
        this.interviewId = msg.interview_id as string;
        const startedAt = liveStore.get().startedAt ?? Date.now();
        liveStore.patch({
          interviewId: this.interviewId,
          asrReady: Boolean(msg.asr_ready),
          status: "recording",
          startedAt,
          error: null,
        });
        if (typeof window !== "undefined" && this.interviewId) {
          window.sessionStorage.setItem(KEY_INTERVIEW, this.interviewId);
          window.sessionStorage.setItem(KEY_STARTED, String(startedAt));
        }
        break;
      }
      case "asr_partial":
        liveStore.patch({ partial: (msg.text as string) || "" });
        break;
      case "utterance": {
        const seq = Number(msg.seq) || 0;
        this.lastSeq = Math.max(this.lastSeq, seq);
        if (typeof window !== "undefined") {
          window.sessionStorage.setItem(KEY_SEQ, String(this.lastSeq));
        }
        liveStore.patch({ partial: "" });
        liveStore.addUtterance({
          id: String(msg.utterance_id ?? `u-${seq}`),
          seq,
          text: (msg.text as string) || "",
          start_ms: Number(msg.start_ms) || 0,
          end_ms: Number(msg.end_ms) || 0,
          speaker: ((msg.speaker as Speaker) || "unknown") as Speaker,
        });
        break;
      }
      case "answer_start":
        liveStore.appendAnswer(
          String(msg.answer_id ?? ""),
          (msg.question_text as string) || "",
          "",
        );
        break;
      case "answer_delta":
        liveStore.appendAnswer(String(msg.answer_id ?? ""), "", (msg.delta as string) || "");
        break;
      case "answer_done":
        liveStore.finishAnswer(
          String(msg.answer_id ?? ""),
          (msg.answer_text as string) || "",
          Array.isArray(msg.rag_refs) ? (msg.rag_refs as RagRef[]) : [],
        );
        break;
      case "scenario_question": {
        const index = Number(msg.index) || 0;
        const total = Number(msg.total) || 0;
        const text = (msg.text as string) || "";
        const existing = liveStore.get().scenarioQuestions.filter((item) => item.index !== index);
        liveStore.patch({
          scenarioQuestions: [...existing, { index, total, text }].sort((a, b) => a.index - b.index),
        });
        break;
      }
      case "scenario_done": {
        const total = Number(msg.total) || 0;
        liveStore.patch({ scenarioDone: total });
        break;
      }
      case "stopped": {
        liveStore.patch({ status: "stopped" });
        clearLiveSession();
        break;
      }
      case "error": {
        const code = (msg.code as string) || "";
        const message = (msg.message as string) || "未知错误";
        if (code === "quota_exhausted" || code === "insufficient_credits") {
          liveStore.patch({ limitMessage: message });
        } else {
          liveStore.patch({ error: message });
        }
        break;
      }
      default:
        break;
    }
    this.onDown(msg);
  }

  send(obj: Record<string, unknown>): void {
    if (this.ws?.readyState === WebSocket.OPEN) {
      this.ws.send(JSON.stringify(obj));
    }
  }

  sendAudio(buffer: ArrayBuffer): void {
    if (this.ws?.readyState === WebSocket.OPEN) {
      this.ws.send(buffer);
    } else if (this.audioQueue.length < 600) {
      this.audioQueue.push(buffer);
    }
  }

  markSpeaker(utteranceIds: string[], speaker: Speaker): void {
    this.send({ type: "mark_speaker", utterance_ids: utteranceIds, speaker });
    liveStore.updateUtteranceSpeaker(utteranceIds, speaker);
  }

  stop(): void {
    this.send({ type: "stop" });
    this.closedByUser = true;
    window.setTimeout(() => {
      this.ws?.close();
      this.ws = null;
    }, 800);
  }

  dispose(): void {
    this.closedByUser = true;
    if (this.pingTimer) window.clearInterval(this.pingTimer);
    this.pingTimer = null;
    try {
      this.ws?.close();
    } catch {
      /* ignore */
    }
    this.ws = null;
  }
}
