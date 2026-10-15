/**
 * 面试实时 WebSocket 封装：
 * - 音频二进制帧 + JSON 控制消息
 * - 断线指数退避重连 + attach 续传
 * - 消息分发到 zustand live store
 */
import { useLive, useAuth, Utterance } from "../stores";

type Handler = (msg: Record<string, unknown>) => void;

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

  connect() {
    const token = useAuth.getState().token;
    if (!token) return;
    const live = useLive.getState();
    live.patch({ status: live.interviewId ? "recording" : "connecting" });
    const proto = location.protocol === "https:" ? "wss" : "ws";
    const ws = new WebSocket(`${proto}://${location.host}/ws/interview?token=${token}`);
    ws.binaryType = "arraybuffer";
    this.ws = ws;

    ws.onopen = () => {
      this.retry = 0;
      if (this.interviewId) {
        this.send({ type: "attach", interview_id: this.interviewId, last_utterance_seq: this.lastSeq });
      }
      this.pingTimer = window.setInterval(() => this.send({ type: "ping" }), 10000);
      // 冲队列里积压的音频
      const q = this.audioQueue.splice(0);
      for (const buf of q) this.sendAudio(buf);
      this.onOpen();
    };

    ws.onmessage = (ev) => {
      if (typeof ev.data !== "string") return;
      const msg = JSON.parse(ev.data) as Record<string, unknown>;
      this.handle(msg);
    };

    ws.onclose = () => {
      if (this.pingTimer) window.clearInterval(this.pingTimer);
      if (this.closedByUser) return;
      const live = useLive.getState();
      if (live.status === "ended" || live.status === "idle") return;
      // 指数退避重连（服务端会话保活 30s）
      const delay = Math.min(8000, 500 * 2 ** this.retry++);
      window.setTimeout(() => {
        if (!this.closedByUser && useLive.getState().status !== "ended" && useLive.getState().status !== "idle") {
          this.connect();
        }
      }, delay);
    };

    ws.onerror = () => ws.close();
  }

  private handle(msg: Record<string, unknown>) {
    const live = useLive.getState();
    const t = msg.type as string;
    switch (t) {
      case "session_started": {
        this.interviewId = msg.interview_id as string;
        live.patch({
          interviewId: this.interviewId,
          asrReady: msg.asr_ready as boolean,
          status: "recording",
          startedAt: live.startedAt ?? Date.now(),
          error: "", // ASR 断线重连成功后清除错误提示
        });
        break;
      }
      case "asr_partial":
        live.patch({ partial: msg.text as string });
        break;
      case "utterance": {
        this.lastSeq = Math.max(this.lastSeq, msg.seq as number);
        live.patch({
          partial: "",
          utterances: [
            ...live.utterances.filter((u) => u.id !== msg.utterance_id),
            {
              id: msg.utterance_id as string,
              seq: msg.seq as number,
              text: msg.text as string,
              start_ms: msg.start_ms as number,
              end_ms: msg.end_ms as number,
              speaker: ((msg.speaker as string) || "unknown") as Utterance["speaker"],
            },
          ],
        });
        break;
      }
      case "answer_start": {
        live.patch({
          answers: [
            ...live.answers,
            {
              id: msg.answer_id as string,
              question_text: msg.question_text as string,
              text: "",
              rag_refs: [],
              done: false,
            },
          ],
        });
        break;
      }
      case "answer_delta": {
        const answers = live.answers.map((a) =>
          a.id === msg.answer_id ? { ...a, text: a.text + (msg.delta as string) } : a
        );
        live.patch({ answers });
        break;
      }
      case "answer_done": {
        const answers = live.answers.map((a) =>
          a.id === msg.answer_id
            ? { ...a, text: msg.answer_text as string, rag_refs: (msg.rag_refs as []) || [], done: true }
            : a
        );
        live.patch({ answers });
        break;
      }
      case "scenario_question":
        live.patch({
          qIndex: msg.index as number,
          qTotal: msg.total as number,
          qText: msg.text as string,
          qDone: false,
        });
        break;
      case "scenario_done":
        live.patch({ qDone: true, qIndex: msg.total as number, qText: "" });
        break;
      case "stopped":
        live.patch({ status: "ended" });
        break;
      case "error": {
        const code = msg.code as string;
        if (code === "quota_exhausted" || code === "insufficient_credits") {
          live.patch({ needUpgrade: msg.message as string });
        } else {
          live.patch({ error: `${msg.message ?? "未知错误"}` });
        }
        break;
      }
      default:
        break;
    }
    this.onDown(msg);
  }

  send(obj: Record<string, unknown>) {
    if (this.ws?.readyState === WebSocket.OPEN) {
      this.ws.send(JSON.stringify(obj));
    }
  }

  sendAudio(buffer: ArrayBuffer) {
    if (this.ws?.readyState === WebSocket.OPEN) {
      this.ws.send(buffer);
    } else if (this.audioQueue.length < 600) {
      this.audioQueue.push(buffer); // 约 60 秒缓冲
    }
  }

  stop() {
    this.send({ type: "stop" });
    this.closedByUser = true;
    const done = () => {
      this.ws?.close();
      this.ws = null;
    };
    window.setTimeout(done, 800); // 给 stopped 消息留时间
  }
}
