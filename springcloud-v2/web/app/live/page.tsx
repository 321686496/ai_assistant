"use client";

import { useEffect, useRef, useState } from "react";
import { useRouter } from "next/navigation";
import { createRecorder, MicRecorder } from "@/lib/audio";
import { asArray, asRecord, get } from "@/lib/api";
import { InterviewWS } from "@/lib/interview-ws";
import { liveStore, useLive, Utterance } from "@/lib/store";
import { useAuth } from "@/lib/auth";
import { showToast } from "../components/Toast";
import { Shell } from "../components/Shell";

interface ScenarioInfo {
  id: string;
  title: string;
  questions: string[];
}

function normalizeScenarios(raw: unknown): ScenarioInfo[] {
  return asArray(raw).map((item) => ({
    id: String(item.id ?? ""),
    title: String(item.title ?? ""),
    questions: Array.isArray(item.questions)
      ? item.questions.map((q) => (typeof q === "string" ? q : String(asRecord(q).q ?? "")))
      : [],
  }));
}

function LiveContent() {
  const router = useRouter();
  const live = useLive((s) => s);
  const { user } = useAuth();
  const wsRef = useRef<InterviewWS | null>(null);
  const recRef = useRef<MicRecorder | null>(null);
  const [elapsed, setElapsed] = useState(0);
  const [starting, setStarting] = useState(false);
  const [scenario, setScenario] = useState<ScenarioInfo | null>(null);
  const [scenarioId] = useState(() => {
    const stored = liveStore.get().scenarioId;
    if (stored) return stored;
    if (typeof window === "undefined") return "";
    return new URLSearchParams(window.location.search).get("scenario") || "";
  });
  const isMock = Boolean(scenarioId);
  // 计划五：从面试准备页/智能体跳入时携带申请与轮次关联（start 命令可选字段）
  const [linked] = useState(() => {
    if (typeof window === "undefined") return { applicationId: "", roundId: "" };
    const params = new URLSearchParams(window.location.search);
    return {
      applicationId: params.get("application") || "",
      roundId: params.get("round") || "",
    };
  });

  // 模拟面试：补拉场景信息（直接刷新 URL 时 store 为空）
  useEffect(() => {
    if (!scenarioId) return;
    get<unknown>("/scenarios")
      .then((raw) => {
        const list = normalizeScenarios(raw);
        const found = list.find((item) => item.id === scenarioId) ?? null;
        setScenario(found);
        if (found) liveStore.patch({ scenarioId: found.id, scenarioTitle: found.title });
      })
      .catch(() => {});
  }, [scenarioId]);

  // 计时器
  useEffect(() => {
    if (!live.startedAt || live.status === "stopped") return;
    const timer = window.setInterval(
      () => setElapsed(Math.floor((Date.now() - (live.startedAt as number)) / 1000)),
      500,
    );
    return () => window.clearInterval(timer);
  }, [live.startedAt, live.status]);

  useEffect(() => {
    return () => {
      // 离开页面即断开（音频已由服务端落盘）
      wsRef.current?.stop();
      wsRef.current = null;
      recRef.current?.stop();
      recRef.current = null;
    };
  }, []);

  async function start() {
    if (starting) return;
    setStarting(true);
    liveStore.patch({ error: null, limitMessage: null });
    const ws = new InterviewWS();
    wsRef.current = ws;
    let sessionReady = false;
    try {
      // 先确认麦克风和录音组件可用，避免权限失败时创建会话并开始计时。
      const rec = await createRecorder((pcm) => {
        if (sessionReady && wsRef.current === ws) ws.sendAudio(pcm);
      });
      if (wsRef.current !== ws) {
        await rec.stop();
        return;
      }
      recRef.current = rec;
      // 连接建立后，仅在没有会话时发送 start；已有会话由 WS 内部发送 attach。
      ws.onOpen = () => {
        if (wsRef.current !== ws || ws.interviewId) return;
        const ts = new Date().toLocaleString("zh-CN", { month: "numeric", day: "numeric", hour: "2-digit", minute: "2-digit" });
        ws.send({
          type: "start",
          title: isMock ? `模拟面试 · ${live.scenarioTitle || scenario?.title || ""} ${ts}` : `面试 ${ts}`,
          scenario_id: scenarioId || undefined,
          application_id: linked.applicationId || undefined,
          round_id: linked.roundId || undefined,
        });
      };
      await new Promise<void>((resolve, reject) => {
        const timer = window.setTimeout(() => reject(new Error("连接超时")), 8000);
        ws.onDown = (msg) => {
          if (msg.type !== "session_started" && msg.type !== "error") return;
          window.clearTimeout(timer);
          ws.onDown = () => {};
          if (msg.type === "session_started") {
            sessionReady = true;
            resolve();
          } else {
            reject(new Error((msg.message as string) || "连接失败"));
          }
        };
        try {
          ws.connect();
        } catch (e) {
          window.clearTimeout(timer);
          reject(e);
        }
      });
    } catch (e) {
      if (wsRef.current !== ws) return;
      ws.dispose();
      wsRef.current = null;
      void recRef.current?.stop();
      recRef.current = null;
      liveStore.patch({ status: "idle" });
      showToast((e as Error).message, true);
    } finally {
      setStarting(false);
    }
  }

  function pauseOrResume() {
    const ws = wsRef.current;
    if (!ws) return;
    if (live.status === "paused") {
      ws.send({ type: "resume" });
      liveStore.patch({ status: "recording" });
    } else {
      ws.send({ type: "pause" });
      liveStore.patch({ status: "paused" });
    }
  }

  function stop() {
    wsRef.current?.stop();
    recRef.current?.stop();
    liveStore.patch({ status: "stopped" });
  }

  function markSpeaker(utterance: Utterance) {
    const next =
      utterance.speaker === "interviewer" ? "me" : utterance.speaker === "me" ? "unknown" : "interviewer";
    wsRef.current?.markSpeaker([utterance.id], next);
  }

  // 结束后跳复盘
  useEffect(() => {
    if (live.status === "stopped" && live.interviewId) {
      const timer = window.setTimeout(() => router.push(`/report/${live.interviewId}`), 900);
      return () => window.clearTimeout(timer);
    }
  }, [live.status, live.interviewId, router]);

  const recording = live.status === "recording" || live.status === "paused";
  const currentQ = live.scenarioQuestions.length > 0
    ? live.scenarioQuestions[live.scenarioQuestions.length - 1]
    : null;
  const qTotal = currentQ?.total ?? 0;
  const qIndex = currentQ?.index ?? 0;
  const qText = currentQ?.text ?? "";
  const qDone = live.scenarioDone !== null;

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

      {linked.applicationId && (
        <p className="hint">已关联求职申请的轮次：本场出题将注入该职位的 JD 考察点与简历风险点，报告会包含命中分析。</p>
      )}

      {live.error && <div className="err">{live.error}</div>}
      {live.limitMessage && (
        <div className="card" style={{ borderColor: "var(--amber)", marginBottom: 12, display: "flex", gap: 12, alignItems: "center" }}>
          <span>{live.limitMessage}</span>
          <button onClick={() => router.push("/billing")}>去升级</button>
        </div>
      )}

      <div className="live-wrap">
        <TranscriptStream utterances={live.utterances} partial={live.partial} onMark={markSpeaker} />
        <div className="live-col">
          {isMock ? (
            <>
              <div className="answer-card">
                <div className="q">
                  {qTotal > 0 ? `第 ${qIndex} / ${qTotal} 题` : "准备出题…"}
                </div>
                {qDone ? (
                  <div className="a ok">全部题目已完成，点击右上角「结束面试」生成复盘报告</div>
                ) : (
                  <>
                    <div className="a" style={{ fontWeight: 600 }}>{qText || "开始后 AI 面试官将给出第一题"}</div>
                    {recording && qText && (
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
                    const state = i + 1 < qIndex || qDone ? "done" : i + 1 === qIndex ? "cur" : "todo";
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
                  {a.done && a.refs.length > 0 && (
                    <div className="refs">
                      {a.refs.map((r, i) => (
                        <span key={i}>{r.heading || r.document || r.title || r.source || "知识库"}</span>
                      ))}
                    </div>
                  )}
                </div>
              ))}
            </>
          )}
        </div>
      </div>
      {user && <div className="hint" style={{ marginTop: 10 }}>当前剩余 {user.quota_minutes} 分钟，面试按实际时长每分钟扣减</div>}
    </div>
  );
}

function statusText(status: string, asrReady: boolean) {
  if (status === "idle") return "就绪";
  if (status === "connecting") return "正在连接服务器…";
  if (status === "paused") return "已暂停（音频不再上传）";
  if (status === "stopped") return "已结束，正在生成复盘…";
  if (status === "error") return "连接异常，正在重试…";
  return asrReady ? "识别中 · 说话即转写" : "ASR 连接中…";
}

function fmtTime(sec: number) {
  const m = Math.floor(sec / 60);
  const s = sec % 60;
  return `${m.toString().padStart(2, "0")}:${s.toString().padStart(2, "0")}`;
}

interface TranscriptStreamProps {
  utterances: Utterance[];
  partial: string;
  onMark: (utterance: Utterance) => void;
}

function TranscriptStream({ utterances, partial, onMark }: TranscriptStreamProps) {
  const boxRef = useRef<HTMLDivElement>(null);
  useEffect(() => {
    boxRef.current?.scrollTo({ top: 1e9, behavior: "smooth" });
  }, [utterances.length, partial]);

  const whoLabel: Record<string, string> = { interviewer: "面试官", me: "我", unknown: "未标注" };
  return (
    <div className="live-col" ref={boxRef}>
      {utterances.length === 0 && !partial && (
        <div className="empty">转写内容会实时出现在这里</div>
      )}
      {utterances.map((u) => (
        <div key={u.id} className={`trans-item ${u.speaker === "me" ? "me" : ""}`}>
          <div className="bubble">
            <div className="who" onClick={() => onMark(u)}>
              {whoLabel[u.speaker] ?? u.speaker}（点击切换）
            </div>
            {u.text}
          </div>
        </div>
      ))}
      {partial && <div className="partial-bubble">{partial}…</div>}
    </div>
  );
}

export default function LivePage() {
  return (
    <Shell>
      <LiveContent />
    </Shell>
  );
}
