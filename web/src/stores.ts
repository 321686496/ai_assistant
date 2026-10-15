import { create } from "zustand";

export interface User {
  id: string;
  email: string;
  nickname: string;
  plan: string;
  plan_expires_at: number | null;
  quota_minutes: number;
  report_credits: number;
  is_admin: boolean;
}

interface AuthState {
  token: string | null;
  user: User | null;
  setAuth: (token: string, user: User) => void;
  setUser: (user: User) => void;
  logout: () => void;
}

const saved = localStorage.getItem("auth");
const initial = saved ? (JSON.parse(saved) as { token: string; user: User }) : null;

export const useAuth = create<AuthState>((set) => ({
  token: initial?.token ?? null,
  user: initial?.user ?? null,
  setAuth: (token, user) => {
    localStorage.setItem("auth", JSON.stringify({ token, user }));
    set({ token, user });
  },
  setUser: (user) => {
    const token = useAuth.getState().token;
    if (token) localStorage.setItem("auth", JSON.stringify({ token, user }));
    set({ user });
  },
  logout: () => {
    localStorage.removeItem("auth");
    set({ token: null, user: null });
  },
}));

export interface Utterance {
  id: string;
  seq: number;
  text: string;
  start_ms: number;
  end_ms: number;
  speaker: "interviewer" | "me" | "unknown";
}

export interface AnswerItem {
  id: string;
  question_text: string;
  text: string;
  rag_refs: { heading?: string; source?: number; document?: string; chunk_id?: number; score?: number }[];
  done: boolean;
}

interface LiveState {
  utterances: Utterance[];
  answers: AnswerItem[];
  partial: string;
  status: "idle" | "connecting" | "recording" | "paused" | "ended";
  interviewId: string | null;
  asrReady: boolean;
  startedAt: number | null;
  error: string | null;
  needUpgrade: string | null;
  // 模拟面试：scenarioId 非空即模拟模式
  scenarioId: string;
  scenarioTitle: string;
  qIndex: number;
  qTotal: number;
  qText: string;
  qDone: boolean;
  reset: () => void;
  patch: (p: Partial<LiveState>) => void;
}

export const useLive = create<LiveState>((set) => ({
  utterances: [],
  answers: [],
  partial: "",
  status: "idle",
  interviewId: null,
  asrReady: false,
  startedAt: null,
  error: null,
  needUpgrade: null,
  scenarioId: "",
  scenarioTitle: "",
  qIndex: 0,
  qTotal: 0,
  qText: "",
  qDone: false,
  reset: () =>
    set({
      utterances: [], answers: [], partial: "", status: "idle",
      interviewId: null, asrReady: false, startedAt: null, error: null, needUpgrade: null,
      scenarioId: "", scenarioTitle: "", qIndex: 0, qTotal: 0, qText: "", qDone: false,
    }),
  patch: (p) => set(p),
}));
