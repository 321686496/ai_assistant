/**
 * 求职管道 + 刷题前端共享类型与工具。
 * 消费合同：career-service 计划一 Produces 第 4 节；AI 产出 JSON 计划二 Produces §2.1–§2.5；
 * question-service 计划三 Produces 第 4/6 节。AI 字段一律宽容解析（缺失/类型不符 → 空值，不抛错）。
 */
import { asArray, asRecord, post, toEpochSeconds } from "./api";

// ---------- 通用工具 ----------

export function strOf(value: unknown, fallback = ""): string {
  return typeof value === "string" ? value : fallback;
}

export function numOf(value: unknown, fallback = 0): number {
  const parsed = typeof value === "number" ? value : Number(value);
  return Number.isFinite(parsed) ? parsed : fallback;
}

export function boolOf(value: unknown): boolean {
  return value === true;
}

export function strArray(value: unknown): string[] {
  return Array.isArray(value) ? value.filter((item): item is string => typeof item === "string") : [];
}

export function recArray(value: unknown): Record<string, unknown>[] {
  return Array.isArray(value) ? value.map(asRecord) : [];
}

/** 后端 Instant（ISO-8601 字符串）→ 本地时间显示 */
export function isoTime(value: unknown): string {
  const epoch = toEpochSeconds(value);
  return epoch ? new Date(epoch * 1000).toLocaleString("zh-CN", { hour12: false }) : "—";
}

/** datetime-local 输入值 → ISO-8601（Instant 反序列化格式）；空/非法返回 undefined */
export function localInputToIso(value: string): string | undefined {
  if (!value) return undefined;
  const parsed = new Date(value);
  return Number.isNaN(parsed.getTime()) ? undefined : parsed.toISOString();
}

/** datetime-local 默认值（当前时间） */
export function nowLocalInput(): string {
  const d = new Date();
  const pad = (n: number) => String(n).padStart(2, "0");
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(d.getMinutes())}`;
}

/** AI 生成类 POST 的幂等 requestId */
export function newRequestId(): string {
  if (typeof crypto !== "undefined" && crypto.randomUUID) return crypto.randomUUID();
  return `req-${Date.now()}-${Math.random().toString(36).slice(2, 12)}`;
}

// ---------- 申请状态机（计划一 Task 6 规则的前端镜像） ----------

export type ApplicationStatus =
  | "WISHLIST" | "APPLIED" | "INTERVIEWING" | "OFFER" | "ACCEPTED" | "REJECTED" | "CLOSED";

export const APP_STATUSES: ApplicationStatus[] = [
  "WISHLIST", "APPLIED", "INTERVIEWING", "OFFER", "ACCEPTED", "REJECTED", "CLOSED",
];

export const APP_STATUS_LABEL: Record<ApplicationStatus, string> = {
  WISHLIST: "意向",
  APPLIED: "已投递",
  INTERVIEWING: "面试中",
  OFFER: "Offer",
  ACCEPTED: "已接受",
  REJECTED: "未通过",
  CLOSED: "已关闭",
};

/** badge 色调（空串=默认灰） */
export const APP_STATUS_TONE: Record<ApplicationStatus, string> = {
  WISHLIST: "",
  APPLIED: "amber",
  INTERVIEWING: "amber",
  OFFER: "green",
  ACCEPTED: "green",
  REJECTED: "red",
  CLOSED: "",
};

const MAIN_CHAIN: ApplicationStatus[] = ["WISHLIST", "APPLIED", "INTERVIEWING", "OFFER", "ACCEPTED"];

/** 合法流转目标：主链向前跳级 + REJECTED/CLOSED；terminal 返回空 */
export function nextStatuses(current: ApplicationStatus): ApplicationStatus[] {
  const idx = MAIN_CHAIN.indexOf(current);
  if (idx < 0) return [];
  return [...MAIN_CHAIN.slice(idx + 1), "REJECTED" as const, "CLOSED" as const];
}

export function isAppStatus(value: unknown): value is ApplicationStatus {
  return APP_STATUSES.includes(value as ApplicationStatus);
}

// ---------- career 类型与归一化 ----------

export interface CompanyView {
  id: string; name: string; industry: string; size: string; website: string; notes: string;
  global: boolean; createdAt: number;
}

export function normalizeCompanyName(value: string): string {
  return value.trim().toLowerCase();
}

// 公共公司用作模板；职位和申请仍然关联用户自己的公司记录。
export async function ensurePersonalCompany(name: string, match?: CompanyView): Promise<CompanyView> {
  if (match && !match.global) return match;
  const raw = await post<unknown>("/career/companies", {
    name: match?.name || name.trim(),
    industry: match?.industry || undefined,
    size: match?.size || undefined,
    website: match?.website || undefined,
  });
  const [company] = normalizeCompanies([raw]);
  if (!company?.id) throw new Error("公司未保存，请重试");
  return company;
}

export interface PositionAnalysis {
  positionTitle: string | null;
  responsibilities: string[];
  requirements: { text: string; priority: string }[];
  techStack: { name: string; mustHave: boolean }[];
  focusPoints: string[];
  salaryClues: { range: string | null; months: string | null; note: string | null } | null;
  matchScore: number | null;
  gaps: { requirement: string; status: string; suggestion: string }[];
  summary: string;
}

export interface PositionView {
  id: string; companyId: string; title: string; jdText: string;
  analysis: PositionAnalysis | null; sourceUrl: string; status: string; createdAt: number;
}

export interface ResumeProfile {
  summary: string;
  education: { school: string; major: string; degree: string; start: string; end: string }[];
  experiences: { company: string; title: string; start: string; end: string; highlights: string[] }[];
  projects: { name: string; role: string; description: string; techStack: string[]; metrics: string[] }[];
  skills: { name: string; level: string; evidence: string }[];
  highlights: string[];
  riskPoints: string[];
}

export interface ResumeView {
  id: string; version: number; filename: string; fileType: string;
  profile: ResumeProfile | null; status: string;
  /** 实时解析阶段：EXTRACTING / ANALYZING / READY / AI_FAILED / FAILED */
  stage: string;
  /** 抽取原文（仅详情接口返回；列表为空字符串） */
  rawText: string; rawTextTruncated: boolean;
  error: string; createdAt: number; updatedAt: number;
}

export interface ApplicationView {
  id: string; companyId: string; positionId: string; resumeId: string;
  status: ApplicationStatus; expectedSalary: string; notes: string;
  appliedAt: number; createdAt: number; updatedAt: number;
}

export interface RoundBriefing {
  companyOverview: string[];
  predictedQuestions: { question: string; source: string; tip: string }[];
  selfIntroPoints: string[];
  weaknessMitigation: { weakness: string; strategy: string }[];
  questionsToAsk: string[];
  summary: string;
}

export interface RoundView {
  id: string; applicationId: string; roundType: string; scheduledAt: number;
  locationOrLink: string; status: string; briefing: RoundBriefing | null; notes: string;
}

export interface OfferView {
  id: string; applicationId: string; baseSalary: string; bonus: string; equity: string;
  benefits: string; location: string; receivedAt: number; deadlineAt: number; status: string;
}

export interface OfferCompareAnalysis {
  verdict: string;
  offers: { offerId: string; label: string; total: number; compensation: number; growth: number; stability: number; workLifeBalance: number; risk: number }[];
  comparison: { dimension: string; values: { offerId: string; value: string }[]; best: string }[];
  risks: { offerId: string; risk: string; severity: string }[];
  advice: string[];
}

export interface ChecklistItem { phase: string; item: string; detail: string; priority: string; }
export interface GoalStage { theme: string; items: string[]; successCriteria: string[]; }
export type GoalKey = "30" | "60" | "90";
export type Goals = Record<GoalKey, GoalStage>;
export const GOAL_KEYS: GoalKey[] = ["30", "60", "90"];

export interface OnboardingPlanView {
  id: string; applicationId: string; checklist: ChecklistItem[] | null; goals: Goals | null;
  generatedAt: number; updatedAt: number;
}

function epochOf(value: unknown): number {
  return toEpochSeconds(value) ?? 0;
}

export function normalizeCompany(raw: unknown): CompanyView {
  const r = asRecord(raw);
  return {
    id: strOf(r.id), name: strOf(r.name), industry: strOf(r.industry), size: strOf(r.size),
    website: strOf(r.website), notes: strOf(r.notes), global: boolOf(r.global), createdAt: epochOf(r.createdAt),
  };
}

export function normalizeCompanies(raw: unknown): CompanyView[] {
  return asArray(raw).map(normalizeCompany);
}

export function parsePositionAnalysis(value: unknown): PositionAnalysis | null {
  if (!value || typeof value !== "object") return null;
  const r = asRecord(value);
  const responsibilities = strArray(r.responsibilities);
  const requirements = recArray(r.requirements).map((item) => ({
    text: strOf(item.text), priority: strOf(item.priority, "加分"),
  }));
  const summary = strOf(r.summary);
  // 全空视为未生成（AI 占位降级或异常输出）
  if (!responsibilities.length && !requirements.length && !summary && !strArray(r.focusPoints).length) return null;
  const salary = asRecord(r.salaryClues);
  const matchScore = r.matchScore === null || r.matchScore === undefined ? null : numOf(r.matchScore, -1);
  return {
    positionTitle: strOf(r.positionTitle) || null,
    responsibilities,
    requirements,
    techStack: recArray(r.techStack).map((item) => ({ name: strOf(item.name), mustHave: boolOf(item.mustHave) })),
    focusPoints: strArray(r.focusPoints),
    salaryClues: {
      range: strOf(salary.range) || null,
      months: strOf(salary.months) || null,
      note: strOf(salary.note) || null,
    },
    matchScore: matchScore !== null && matchScore >= 0 ? matchScore : null,
    gaps: recArray(r.gaps).map((item) => ({
      requirement: strOf(item.requirement), status: strOf(item.status, "缺失"), suggestion: strOf(item.suggestion),
    })),
    summary,
  };
}

export function normalizePosition(raw: unknown): PositionView {
  const r = asRecord(raw);
  return {
    id: strOf(r.id), companyId: strOf(r.companyId), title: strOf(r.title), jdText: strOf(r.jdText),
    analysis: parsePositionAnalysis(r.analysis), sourceUrl: strOf(r.sourceUrl),
    status: strOf(r.status, "OPEN"), createdAt: epochOf(r.createdAt),
  };
}

export function normalizePositions(raw: unknown): PositionView[] {
  return asArray(raw).map(normalizePosition);
}

export function parseResumeProfile(value: unknown): ResumeProfile | null {
  if (!value || typeof value !== "object") return null;
  const r = asRecord(value);
  const education = recArray(r.education).map((item) => ({
    school: strOf(item.school), major: strOf(item.major), degree: strOf(item.degree),
    start: strOf(item.start), end: strOf(item.end),
  }));
  const skills = recArray(r.skills).map((item) => ({
    name: strOf(item.name), level: strOf(item.level, "了解"), evidence: strOf(item.evidence),
  }));
  const highlights = strArray(r.highlights);
  const riskPoints = strArray(r.riskPoints);
  if (!education.length && !skills.length && !highlights.length && !riskPoints.length && !recArray(r.experiences).length && !recArray(r.projects).length) return null;
  return {
    summary: strOf(r.summary),
    education,
    experiences: recArray(r.experiences).map((item) => ({
      company: strOf(item.company), title: strOf(item.title), start: strOf(item.start), end: strOf(item.end),
      highlights: strArray(item.highlights),
    })),
    projects: recArray(r.projects).map((item) => ({
      name: strOf(item.name), role: strOf(item.role), description: strOf(item.description),
      techStack: strArray(item.techStack), metrics: strArray(item.metrics),
    })),
    skills,
    highlights,
    riskPoints,
  };
}

export function normalizeResume(raw: unknown): ResumeView {
  const r = asRecord(raw);
  const status = strOf(r.status, "PROCESSING");
  const profile = parseResumeProfile(r.profile);
  const rawText = strOf(r.rawText);
  const error = strOf(r.error);
  const createdAt = epochOf(r.createdAt);
  // 旧版后端不返回 stage 时按状态与原文推导，保证前端实时阶段展示兼容
  const stage = strOf(r.stage) || (
    status === "READY" ? (profile ? "READY" : error ? "AI_FAILED" : "READY")
      : status === "FAILED" ? "FAILED"
        : rawText.trim() ? "ANALYZING" : "EXTRACTING"
  );
  return {
    id: strOf(r.id), version: numOf(r.version, 1), filename: strOf(r.filename, "未命名简历"),
    fileType: strOf(r.fileType), profile, status, stage,
    rawText, rawTextTruncated: boolOf(r.rawTextTruncated),
    error, createdAt, updatedAt: epochOf(r.updatedAt) || createdAt,
  };
}

export function normalizeResumes(raw: unknown): ResumeView[] {
  return asArray(raw).map(normalizeResume);
}

export function normalizeApplication(raw: unknown): ApplicationView {
  const r = asRecord(raw);
  const status = r.status;
  return {
    id: strOf(r.id), companyId: strOf(r.companyId), positionId: strOf(r.positionId), resumeId: strOf(r.resumeId),
    status: isAppStatus(status) ? status : "WISHLIST", expectedSalary: strOf(r.expectedSalary),
    notes: strOf(r.notes), appliedAt: epochOf(r.appliedAt), createdAt: epochOf(r.createdAt), updatedAt: epochOf(r.updatedAt),
  };
}

export function normalizeApplications(raw: unknown): ApplicationView[] {
  return asArray(raw).map(normalizeApplication);
}

export function parseRoundBriefing(value: unknown): RoundBriefing | null {
  if (!value || typeof value !== "object") return null;
  const r = asRecord(value);
  const predicted = recArray(r.predictedQuestions).map((item) => ({
    question: strOf(item.question), source: strOf(item.source, "通用"), tip: strOf(item.tip),
  }));
  const summary = strOf(r.summary);
  if (!predicted.length && !summary && !strArray(r.selfIntroPoints).length && !strArray(r.companyOverview).length) return null;
  return {
    companyOverview: strArray(r.companyOverview),
    predictedQuestions: predicted,
    selfIntroPoints: strArray(r.selfIntroPoints),
    weaknessMitigation: recArray(r.weaknessMitigation).map((item) => ({
      weakness: strOf(item.weakness), strategy: strOf(item.strategy),
    })),
    questionsToAsk: strArray(r.questionsToAsk),
    summary,
  };
}

export function normalizeRound(raw: unknown): RoundView {
  const r = asRecord(raw);
  return {
    id: strOf(r.id), applicationId: strOf(r.applicationId), roundType: strOf(r.roundType, "未标注轮次"),
    scheduledAt: epochOf(r.scheduledAt), locationOrLink: strOf(r.locationOrLink),
    status: strOf(r.status, "PLANNED"), briefing: parseRoundBriefing(r.briefing), notes: strOf(r.notes),
  };
}

export function normalizeRounds(raw: unknown): RoundView[] {
  return asArray(raw).map(normalizeRound);
}

export function normalizeOffer(raw: unknown): OfferView {
  const r = asRecord(raw);
  return {
    id: strOf(r.id), applicationId: strOf(r.applicationId), baseSalary: strOf(r.baseSalary),
    bonus: strOf(r.bonus), equity: strOf(r.equity), benefits: strOf(r.benefits), location: strOf(r.location),
    receivedAt: epochOf(r.receivedAt), deadlineAt: epochOf(r.deadlineAt), status: strOf(r.status, "RECEIVED"),
  };
}

export function normalizeOffers(raw: unknown): OfferView[] {
  return asArray(raw).map(normalizeOffer);
}

export function parseOfferCompareAnalysis(value: unknown): OfferCompareAnalysis | null {
  if (!value || typeof value !== "object") return null;
  const r = asRecord(value);
  const offers = recArray(r.offers).map((item) => ({
    offerId: strOf(item.offerId), label: strOf(item.label), total: numOf(item.total),
    compensation: numOf(item.compensation), growth: numOf(item.growth), stability: numOf(item.stability),
    workLifeBalance: numOf(item.workLifeBalance), risk: numOf(item.risk),
  }));
  const verdict = strOf(r.verdict);
  if (!offers.length && !verdict) return null;
  return {
    verdict,
    offers,
    comparison: recArray(r.comparison).map((item) => ({
      dimension: strOf(item.dimension),
      values: recArray(item.values).map((v) => ({ offerId: strOf(v.offerId), value: strOf(v.value) })),
      best: strOf(item.best),
    })),
    risks: recArray(r.risks).map((item) => ({
      offerId: strOf(item.offerId), risk: strOf(item.risk), severity: strOf(item.severity, "中"),
    })),
    advice: strArray(r.advice),
  };
}

function parseChecklist(value: unknown): ChecklistItem[] | null {
  if (!Array.isArray(value)) return null;
  return recArray(value).map((item) => ({
    phase: strOf(item.phase, "第一个月"), item: strOf(item.item), detail: strOf(item.detail),
    priority: strOf(item.priority, "建议"),
  }));
}

function parseGoals(value: unknown): Goals | null {
  if (!value || typeof value !== "object") return null;
  const r = asRecord(value);
  const parseStage = (raw: unknown): GoalStage => {
    const s = asRecord(raw);
    return { theme: strOf(s.theme), items: strArray(s.items), successCriteria: strArray(s.successCriteria) };
  };
  const hasAny = GOAL_KEYS.some((key) => r[key] && typeof r[key] === "object");
  if (!hasAny) return null;
  return { "30": parseStage(r["30"]), "60": parseStage(r["60"]), "90": parseStage(r["90"]) };
}

export function normalizeOnboardingPlan(raw: unknown): OnboardingPlanView | null {
  if (!raw || typeof raw !== "object") return null;
  const r = asRecord(raw);
  if (!strOf(r.id)) return null;
  return {
    id: strOf(r.id), applicationId: strOf(r.applicationId),
    checklist: parseChecklist(r.checklist), goals: parseGoals(r.goals),
    generatedAt: epochOf(r.generatedAt), updatedAt: epochOf(r.updatedAt),
  };
}

// ---------- question 类型与归一化 ----------

export type QuestionType = "CONCEPT" | "CODING" | "SYSTEM_DESIGN" | "PROJECT" | "BEHAVIOR";
export type Difficulty = "EASY" | "MEDIUM" | "HARD";
export type SelfRating = "MASTERED" | "FUZZY" | "FAILED";
export type GradingMode = "IMMEDIATE" | "AFTER_FINISH";
export type PracticeSource = "BANK_RECOMMEND" | "AI_GENERATED" | "MANUAL";

export const QUESTION_TYPES: QuestionType[] = ["CONCEPT", "CODING", "SYSTEM_DESIGN", "PROJECT", "BEHAVIOR"];
export const QUESTION_TYPE_LABEL: Record<QuestionType, string> = {
  CONCEPT: "概念", CODING: "编程", SYSTEM_DESIGN: "系统设计", PROJECT: "项目", BEHAVIOR: "行为面",
};
export const DIFFICULTIES: Difficulty[] = ["EASY", "MEDIUM", "HARD"];
export const DIFFICULTY_LABEL: Record<Difficulty, string> = { EASY: "简单", MEDIUM: "中等", HARD: "困难" };
export const SELF_RATING_LABEL: Record<SelfRating, string> = {
  MASTERED: "已掌握", FUZZY: "模糊", FAILED: "未掌握",
};
export const PRACTICE_SOURCE_LABEL: Record<PracticeSource, string> = {
  BANK_RECOMMEND: "题库推荐", AI_GENERATED: "AI 生题", MANUAL: "手动组卷",
};
export const VERDICT_LABEL: Record<string, string> = { GOOD: "良好", PARTIAL: "部分达成", POOR: "不及格" };

export interface QuestionView {
  id: string; title: string; content: string; type: string; category: string; difficulty: string;
  tags: string[]; referenceAnswer: string | null; source: string; status: string;
  createdAt: number; updatedAt: number;
}

export interface AiFeedback {
  score: number; verdict: string; strengths: string[]; gaps: string[];
  referenceComparison: string; suggestions: string[]; keyPoints: string[];
}

export interface PracticeRecordView {
  id: string; sessionId: string; questionId: string | null;
  generatedQuestion: { title: string; content: string; type: string; difficulty: string; tags: string[]; referenceAnswer: string | null } | null;
  title: string; content: string; type: string; difficulty: string; tags: string[];
  referenceAnswer: string | null; userAnswer: string; selfRating: SelfRating | null;
  aiFeedback: AiFeedback | null; answered: boolean; answeredAt: number; adopted: boolean; gradingStatus: string;
}

export interface PracticeSessionView {
  id: string; source: PracticeSource; status: string; gradingMode: GradingMode;
  context: Record<string, unknown> | null; createdAt: number; finishedAt: number | null;
  records: PracticeRecordView[] | null;
}

export interface AnswerResultView { record: PracticeRecordView; feedbackGenerated: boolean; error: string | null; }

export interface ReviewView {
  wrongRecords: PracticeRecordView[];
  categoryAccuracy: { category: string; total: number; mastered: number; accuracy: number }[];
  sourceBreakdown: { source: string; total: number; mastered: number; fuzzy: number; failed: number }[];
  weakTags: { tag: string; count: number }[];
}

export function parseAiFeedback(value: unknown): AiFeedback | null {
  if (!value || typeof value !== "object") return null;
  const r = asRecord(value);
  const score = numOf(r.score, -1);
  return {
    score: score >= 0 && score <= 100 ? score : 0,
    verdict: strOf(r.verdict, "PARTIAL"),
    strengths: strArray(r.strengths),
    gaps: strArray(r.gaps),
    referenceComparison: strOf(r.referenceComparison),
    suggestions: strArray(r.suggestions),
    keyPoints: strArray(r.keyPoints),
  };
}

export function normalizeQuestion(raw: unknown): QuestionView {
  const r = asRecord(raw);
  return {
    id: strOf(r.id), title: strOf(r.title, "未命名题目"), content: strOf(r.content),
    type: strOf(r.type, "CONCEPT"), category: strOf(r.category), difficulty: strOf(r.difficulty, "MEDIUM"),
    tags: strArray(r.tags), referenceAnswer: typeof r.referenceAnswer === "string" ? r.referenceAnswer : null,
    source: strOf(r.source, "MANUAL"), status: strOf(r.status, "DRAFT"),
    createdAt: epochOf(r.createdAt), updatedAt: epochOf(r.updatedAt),
  };
}

export function normalizeQuestions(raw: unknown): QuestionView[] {
  return asArray(raw).map(normalizeQuestion);
}

export function normalizePracticeRecord(raw: unknown): PracticeRecordView {
  const r = asRecord(raw);
  const gq = asRecord(r.generatedQuestion);
  const generated = r.generatedQuestion && typeof r.generatedQuestion === "object"
    ? {
        title: strOf(gq.title), content: strOf(gq.content), type: strOf(gq.type, "CONCEPT"),
        difficulty: strOf(gq.difficulty, "MEDIUM"), tags: strArray(gq.tags),
        referenceAnswer: typeof gq.referenceAnswer === "string" ? gq.referenceAnswer : null,
      }
    : null;
  const rating = r.selfRating;
  return {
    id: strOf(r.id), sessionId: strOf(r.sessionId),
    questionId: typeof r.questionId === "string" && r.questionId ? r.questionId : null,
    generatedQuestion: generated,
    title: strOf(r.title, generated?.title || "未命名题目"), content: strOf(r.content, generated?.content || ""),
    type: strOf(r.type, generated?.type || "CONCEPT"), difficulty: strOf(r.difficulty, generated?.difficulty || "MEDIUM"),
    tags: r.tags !== undefined ? strArray(r.tags) : (generated?.tags ?? []),
    referenceAnswer: typeof r.referenceAnswer === "string" ? r.referenceAnswer : null,
    userAnswer: strOf(r.userAnswer), selfRating: rating === "MASTERED" || rating === "FUZZY" || rating === "FAILED" ? rating : null,
    aiFeedback: parseAiFeedback(r.aiFeedback), answered: boolOf(r.answered),
    answeredAt: epochOf(r.answeredAt), adopted: boolOf(r.adopted),
    gradingStatus: strOf(r.gradingStatus, r.aiFeedback ? "GRADED" : r.answered ? "NOT_GRADED" : "UNANSWERED"),
  };
}

export function normalizePracticeRecords(raw: unknown): PracticeRecordView[] {
  return asArray(raw).map(normalizePracticeRecord);
}

export function normalizePracticeSession(raw: unknown): PracticeSessionView {
  const r = asRecord(raw);
  const source = r.source;
  return {
    id: strOf(r.id),
    source: source === "AI_GENERATED" || source === "MANUAL" ? source : "BANK_RECOMMEND",
    status: strOf(r.status, "ONGOING"),
    gradingMode: r.gradingMode === "AFTER_FINISH" ? "AFTER_FINISH" : "IMMEDIATE",
    context: r.context && typeof r.context === "object" ? asRecord(r.context) : null,
    createdAt: epochOf(r.createdAt), finishedAt: toEpochSeconds(r.finishedAt),
    records: r.records === null || r.records === undefined ? null : normalizePracticeRecords(r.records),
  };
}

export function normalizePracticeSessions(raw: unknown): PracticeSessionView[] {
  return asArray(raw).map(normalizePracticeSession);
}

export function normalizeAnswerResult(raw: unknown): AnswerResultView {
  const r = asRecord(raw);
  return {
    record: normalizePracticeRecord(r.record), feedbackGenerated: boolOf(r.feedbackGenerated),
    error: typeof r.error === "string" && r.error ? r.error : null,
  };
}

export function normalizeReview(raw: unknown): ReviewView {
  const r = asRecord(raw);
  return {
    wrongRecords: normalizePracticeRecords(r.wrongRecords),
    categoryAccuracy: recArray(r.categoryAccuracy).map((item) => ({
      category: strOf(item.category, "未分类"), total: numOf(item.total), mastered: numOf(item.mastered),
      accuracy: numOf(item.accuracy),
    })),
    sourceBreakdown: recArray(r.sourceBreakdown).map((item) => ({
      source: strOf(item.source, "BANK_RECOMMEND"), total: numOf(item.total),
      mastered: numOf(item.mastered), fuzzy: numOf(item.fuzzy), failed: numOf(item.failed),
    })),
    weakTags: recArray(r.weakTags).map((item) => ({ tag: strOf(item.tag), count: numOf(item.count) })),
  };
}
