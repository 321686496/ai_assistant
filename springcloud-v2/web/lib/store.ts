import { useSyncExternalStore } from "react";

export type LiveStatus =
  | "idle"
  | "connecting"
  | "recording"
  | "paused"
  | "stopped"
  | "error";

export type Speaker = "me" | "interviewer" | "unknown";

export interface RagRef {
  document?: string;
  heading?: string;
  source?: string;
  title?: string;
  snippet?: string;
  content?: string;
  score?: number;
}

export interface Utterance {
  id: string;
  seq: number;
  text: string;
  start_ms: number;
  end_ms: number;
  speaker: Speaker;
}

export interface AnswerItem {
  id: string;
  question_text: string;
  text: string;
  refs: RagRef[];
  done: boolean;
}

export interface ScenarioQuestion {
  index: number;
  total: number;
  text: string;
}

export interface LiveState {
  status: LiveStatus;
  interviewId: string | null;
  startedAt: number | null;
  utterances: Utterance[];
  answers: AnswerItem[];
  scenarioQuestions: ScenarioQuestion[];
  scenarioDone: number | null;
  asrReady: boolean;
  error: string | null;
  limitMessage: string | null;
  partial: string;
  scenarioId: string | null;
  scenarioTitle: string | null;
}

const initial: LiveState = {
  status: "idle",
  interviewId: null,
  startedAt: null,
  utterances: [],
  answers: [],
  scenarioQuestions: [],
  scenarioDone: null,
  asrReady: false,
  error: null,
  limitMessage: null,
  partial: "",
  scenarioId: null,
  scenarioTitle: null,
};

let state: LiveState = { ...initial };
const listeners = new Set<() => void>();

function emit(): void {
  listeners.forEach((listener) => listener());
}

export const liveStore = {
  get(): LiveState {
    return state;
  },
  patch(partial: Partial<LiveState>): void {
    state = { ...state, ...partial };
    emit();
  },
  reset(): void {
    state = { ...initial };
    emit();
  },
  resetSession(): void {
    state = {
      ...initial,
      scenarioId: state.scenarioId,
      scenarioTitle: state.scenarioTitle,
    };
    emit();
  },
  addUtterance(utterance: Utterance): void {
    if (state.utterances.some((item) => item.id === utterance.id || item.seq === utterance.seq)) {
      state = {
        ...state,
        utterances: state.utterances.map((item) =>
          item.id === utterance.id || item.seq === utterance.seq ? { ...item, ...utterance } : item,
        ),
      };
    } else {
      state = { ...state, utterances: [...state.utterances, utterance] };
    }
    emit();
  },
  updateUtteranceSpeaker(ids: string[], speaker: Speaker): void {
    const set = new Set(ids);
    state = {
      ...state,
      utterances: state.utterances.map((item) =>
        set.has(item.id) ? { ...item, speaker } : item,
      ),
    };
    emit();
  },
  appendAnswer(id: string, questionText: string, delta: string): void {
    const existing = state.answers.find((item) => item.id === id);
    if (existing) {
      state = {
        ...state,
        answers: state.answers.map((item) =>
          item.id === id ? { ...item, text: item.text + delta } : item,
        ),
      };
    } else {
      state = {
        ...state,
        answers: [...state.answers, { id, question_text: questionText, text: delta, refs: [], done: false }],
      };
    }
    emit();
  },
  finishAnswer(id: string, text: string, refs: RagRef[]): void {
    const existing = state.answers.find((item) => item.id === id);
    if (existing) {
      state = {
        ...state,
        answers: state.answers.map((item) =>
          item.id === id ? { ...item, text: text || item.text, refs, done: true } : item,
        ),
      };
    } else {
      state = {
        ...state,
        answers: [...state.answers, { id, question_text: "", text, refs, done: true }],
      };
    }
    emit();
  },
  subscribe(listener: () => void): () => void {
    listeners.add(listener);
    return () => {
      listeners.delete(listener);
    };
  },
};

export function useLive<T>(selector: (snapshot: LiveState) => T): T {
  return useSyncExternalStore(
    liveStore.subscribe,
    () => selector(state),
    () => selector(initial),
  );
}
