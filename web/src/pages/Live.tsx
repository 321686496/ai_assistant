import { forwardRef, useEffect, useImperativeHandle, useRef, useState } from "react";
import { useNavigate, useSearchParams } from "react-router-dom";
import { InterviewWS } from "../api/interview_ws";
import { get } from "../api/client";
import { createRecorder, MicRecorder } from "../audio/recorder";
import { showToast } from "../App";
import { useLive, useAuth } from "../stores";

interface ScenarioInfo {
  id: string;
  title: string;
  questions: string[];
}

export default function Live() {
  const nav = useNavigate();
  const [params] = useSearchParams();
  const live = useLive();
  const me = useAuth((s) => s.user);
  const wsRef = useRef<InterviewWS | null>(null);
  const recRef = useRef<MicRecorder | null>(null);
  const [elapsed, setElapsed] = useState(0);
  const [starting, setStarting] = useState(false);
  const [scenario, setScenario] = useState<ScenarioInfo | null>(null);

  const scenarioId = live.scenarioId || params.get("scenario") || "";
  const isMock = Boolean(scenarioId);

  // 模拟面试：补拉场景信息（直接刷新 URL 时 store 为空）
  useEffect(() => {
    if (!scenarioId) return;
    get<ScenarioInfo[]>("/api/scenarios")
      .then((list) => {
        const sc = list.find((s) => s.id === scenarioId) ?? null;
        setScenario(sc);
        if (sc) useLive.getState().patch({ scenarioId: sc.id, scenarioTitle: sc.title });
      })
      .catch(() => {});
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [scenarioId]);

  // 计时器
  useEffect(() => {
    if (!live.startedAt || live.status === "ended") return;
    const t = window.setInterval(() => setElapsed(Math.floor((Date.now() - live.startedAt!) / 1000)), 500);
    return () => window.clearInterval(t);
  }, [live.startedAt, live.status]);

  useEffect(() => {
    return () => {
      // 离开页面即断开（音频已由服务端落盘）
      wsRef.current?.stop();
      recRef.current?.stop();
    };
  }, []);

  async function start() {
    setStarting(true);
    try {
      const ws = new InterviewWS();
      wsRef.current = ws;
      // 连接建立后立刻发 start（服务端收到 start 才回 session_started）
      ws.onOpen = () => {
        const ts = new Date().toLocaleString("zh-CN", { month: "numeric", day: "numeric", hour: "2-digit", minute: "2-digit" });
        ws.send({
          type: "start",
          title: isMock ? `模拟面试 · ${live.scenarioTitle || scenario?.title || ""} ${ts}` : `面试 ${ts}`,
          scenario_id: scenarioId ?? "",
        });
      };
      ws.connect();
      await new Promise<void>((resolve, reject) => {
        const timer = window.setTimeout(() => reject(new Error("连接超时")), 8000);
        ws.onDown = (msg) => {
          if (msg.type === "session_started") { window.clearTimeout(timer); resolve(); }
          if (msg.type === "error") { window.clearTimeout(timer); reject(new Error(msg.message as string)); }
        };
      });
      const rec = await createRecorder((pcm) => ws.sendAudio(pcm));
      recRef.current = rec;
    } catch (e) {
      showToast((e as Error).message, true);
      wsRef.current?.stop();
    } finally {
      setStarting(false);
    }
  }

  function pauseOrResume() {
    const ws = wsRef.current;
    if (!ws) return;
    if (live.status === "paused") {
      ws.send({ type: "resume" });
      live.patch({ status: "recording" });
    } else {
      ws.send({ type: "pause" });
      live.patch({ status: "paused" });
    }
  }

  function stop() {
    wsRef.current?.stop();
    recRef.current?.stop();
    live.patch({ status: "ended" });
  }

  function markSpeaker(id: string, current: string) {
    const next = current === "interviewer" ? "me" : current === "me" ? "unknown" : "interviewer";
    live.patch({
      utterances: live.utterances.map((u) => (u.id === id ? { ...u, speaker: next as "interviewer" | "me" | "unknown" } : u)),
    });
    wsRef.current?.send({ type: "mark_speaker", utterance_ids: [id], speaker: next });
  }

  // 结束后跳复盘
  useEffect(() => {
    if (live.status === "ended" && live.interviewId) {
      const t = window.setTimeout(() => nav(`/report/${live.interviewId}`), 900);
      return () => window.clearTimeout(t);
    }
  }, [live.status, live.interviewId, nav]);

  const recording = live.status === "recording" || live.status === "paused";

  return (
    <div className="page">
      <div className="live-toolbar">
        {recording && live.status === "recording" ? <span className="rec-dot" /> : <span style={{ width: 10 }} />}
        <span className="timer">{fmtTime(elapsed)}</span>
        <span className="hint">{statusText(live.status, live.asrReady)}</span>
        <div style={{ flex: 1 }} />
        {!recording && (
          <button onClick={start} disabled={starting}>{starting ? "连接中…" : "开始录音"}</button>
        )}
        {recording && !isMock && (
          <button className="ghost" onClick={() => wsRef.current?.send({ type: "ask_now" })}>手动出答</button>
        )}
        {recording && (
          <>
            <button className="ghost" onClick={pauseOrResume}>{live.status === "paused" ? "继续" : "暂停"}</button>
            <button className="danger" onClick={stop}>结束面试</button>
          </>
        )}
      </div>

      {isMock && recording && (
        <div className="mock-banner">
          模拟面试「<b>{live.scenarioTitle || scenario?.title || ""}</b>」 · AI 面试官按题目逐题提问，你语音作答，答完点「下一题」
        </div>
      )}

      {live.error && <div className="err">{live.error}</div>}
      {live.needUpgrade && (
        <div className="card" style={{ borderColor: "rgba(244,183,64,0.5)", marginBottom: 12, display: "flex", gap: 12, alignItems: "center" }}>
          <span>{live.needUpgrade}</span>
          <button onClick={() => nav("/billing")}>去升级</button>
        </div>
      )}

      <div className="live-wrap">
        <TranscriptStream
          utterances={live.utterances}
          partial={live.partial}
          onMark={markSpeaker}
        />
        <div className="live-col">
          {isMock ? (
            <>
              <div className="answer-card">
                <div className="q">
                  {live.qTotal > 0 ? `第 ${live.qIndex} / ${live.qTotal} 题` : "准备出题…"}
                </div>
                {live.qDone ? (
                  <div className="a ok">全部题目已完成，点击右上角「结束面试」生成复盘报告</div>
                ) : (
                  <>
                    <div className="a" style={{ fontWeight: 600 }}>{live.qText || "开始后 AI 面试官将给出第一题"}</div>
                    {recording && live.qText && (
                      <button style={{ marginTop: 14 }} onClick={() => wsRef.current?.send({ type: "scenario_next" })}>
                        回答完毕，下一题 →
                      </button>
                    )}
                  </>
                )}
              </div>
              {scenario && (
                <div className="card">
                  <div className="hint" style={{ marginBottom: 6 }}>题目总览（点击题号查看进度）</div>
                  {scenario.questions.map((q, i) => {
                    const state = i + 1 < live.qIndex || live.qDone ? "done" : i + 1 === live.qIndex ? "cur" : "todo";
                    return (
                      <div key={i} className="list-item" style={{ padding: "8px 0", opacity: state === "todo" ? 0.55 : 1 }}>
                        <span style={{ width: 40, flexShrink: 0, display: "inline-flex", alignItems: "center", gap: 7 }}>
                          <i className={`qdot ${state}`} />{i + 1}
                        </span>
                        <span style={{ fontSize: "0.88rem" }}>{q}</span>
                      </div>
                    );
                  })}
                </div>
              )}
            </>
          ) : (
            <>
              {live.answers.length === 0 && (
                <div className="empty card" style={{ border: 0 }}>
                  面试官提问后会在这里出现参考回答
                  <div className="hint" style={{ marginTop: 8 }}>建议佩戴耳机，避免扬声器回声干扰识别</div>
                </div>
              )}
              {[...live.answers].reverse().map((a) => (
                <div className="answer-card" key={a.id}>
                  <div className="q">问：{a.question_text}</div>
                  <div className={`a ${!a.done ? "cursor-blink" : ""}`}>{a.text}</div>
                  {a.done && a.rag_refs.length > 0 && (
                    <div className="refs">
                      {a.rag_refs.map((r, i) => (
                        <span key={i}>{r.heading || r.document || "知识库"}</span>
                      ))}
                    </div>
                  )}
                </div>
              ))}
            </>
          )}
        </div>
      </div>
      {me && <div className="hint" style={{ marginTop: 10 }}>当前剩余 {me.quota_minutes} 分钟，面试按实际时长每分钟扣减</div>}
    </div>
  );
}

function statusText(status: string, asrReady: boolean) {
  if (status === "idle") return "就绪";
  if (status === "connecting") return "正在连接服务器…";
  if (status === "paused") return "已暂停（音频不再上传）";
  if (status === "ended") return "已结束，正在生成复盘…";
  return asrReady ? "识别中 · 说话即转写" : "ASR 连接中…";
}

function fmtTime(sec: number) {
  const m = Math.floor(sec / 60);
  const s = sec % 60;
  return `${m.toString().padStart(2, "0")}:${s.toString().padStart(2, "0")}`;
}

interface TranscriptStreamProps {
  utterances: { id: string; text: string; speaker: string }[];
  partial: string;
  onMark: (id: string, current: string) => void;
}

const TranscriptStream = forwardRef(function TranscriptStream(
  props: TranscriptStreamProps,
  ref
) {
  const boxRef = useRef<HTMLDivElement>(null);
  useImperativeHandle(ref, () => ({ scrollToBottom: () => boxRef.current?.scrollTo({ top: 1e9 }) }));
  useEffect(() => {
    boxRef.current?.scrollTo({ top: 1e9, behavior: "smooth" });
  }, [props.utterances.length, props.partial]);

  const whoLabel: Record<string, string> = { interviewer: "面试官", me: "我", unknown: "未标注" };
  return (
    <div className="live-col" ref={boxRef}>
      {props.utterances.length === 0 && !props.partial && (
        <div className="empty">转写内容会实时出现在这里</div>
      )}
      {props.utterances.map((u) => (
        <div key={u.id} className={`trans-item ${u.speaker === "me" ? "me" : ""}`}>
          <div className="bubble">
            <div className="who" onClick={() => props.onMark(u.id, u.speaker)}>
              {whoLabel[u.speaker] ?? u.speaker}（点击切换）
            </div>
            {u.text}
          </div>
        </div>
      ))}
      {props.partial && <div className="partial-bubble">{props.partial}…</div>}
    </div>
  );
});
