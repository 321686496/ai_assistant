# 计划⑥：Flutter Mobile 五个精简页实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 在现有 Flutter App（`springcloud-v2/mobile`，Dart 2.19.6 / 鸿蒙定制 Flutter 3.7.12）上新增求职管道 5 个精简页——管道列表（申请状态徽章 + 只读详情 + 合法状态流转）、轮次日程（按申请查看轮次与 AI 前情提要）、Offer 列表（聚合查看 + 多选 AI 对比）、刷题（推荐/AI 生题 → 逐题作答 → AI 批改 → 自评标注）、问 AI（精简对话 + 工具调用摘要 + 高危动作确认），并在首页面试 Tab 加 5 个入口；完整编辑能力（建公司/职位/简历、录轮次/Offer、错题本、题库管理）全部留在 Web（计划⑤）。

**Architecture:** 完全沿用现有 App 模式：`provider` + `ChangeNotifier`（`AuthState`）提供登录态，`AuthState.api`（`lib/core/api.dart` 的 `ApiClient`）统一携带 JWT 并解包 `{success,data,error}` 响应（后端 `ApiResponse` 包装对页面透明；对不包 `ApiResponse` 的裸响应同样兼容）；页面全部为 `StatefulWidget` + `_loading/_error/_items` 三态 + `RefreshIndicator`，导航用 `Navigator.push(MaterialPageRoute)` 命令式路由（不引入命名路由/GoRouter）。新增 1 个共享 UI 文件（时间格式化、状态徽章、AI JSON 宽容渲染）供各页复用；**不新增任何 pubspec 依赖**。AI 产出字段（`briefing`/`analysis`/`aiFeedback`/`toolCalls`）一律按"可空 + 宽容渲染"处理，生成失败显示后端 error 文案并可重试，不阻塞页面。

**Tech Stack:** Dart 2.19.6 / Flutter 3.7.12（鸿蒙定制版，仅支持 Dart 2.19 兼容插件）/ provider ^6.0.5 / http ^0.13.6 / intl ^0.18.1 / flutter_lints ^2.0.0

**Spec:** `docs/superpowers/specs/2026-12-15-career-pipeline-design.md` 第 6 节（assistant 临时合同基准）、第 7 节（Flutter 5 页范围）、第 9 节（AI 失败/409 降级）
**依赖前置：** 计划① `2026-12-15-01-infra-career-service.md`（career API 与状态机）与计划③ `2026-12-15-03-question-service.md`（刷题 API）已完成并部署；计划④ `2026-12-15-04-ai-assistant.md` **撰写时尚未存在**，问 AI 页以规格第 6 节 + 现有 prepare 会话模式推定临时合同，**以计划④ Produces 为最终合同**（见下文 Consumes 第 3 节）。

## Global Constraints

- **Dart 2.19 硬约束**：本机为鸿蒙定制 Flutter 3.7.12（Dart 2.19.6）。禁用 Dart 3 语法（records、patterns、switch 表达式、class modifiers）；`super.key`（Dart 2.17+）与 `context.mounted`（Flutter 3.7+）可用，现有代码已在用。**禁止升级/新增 pubspec 依赖**（现有插件均为 Dart 2.19 兼容旧版，见 pubspec.yaml 注释）。
- **analyze 即验证**：每个 Task 的机器验证 = `npm run mobile:analyze`（cwd `springcloud-v2`，脚本实为 `flutter analyze mobile`）**零 error、零 warning、零 info**。不虚构 Flutter test 框架；行为验证靠每 Task 的手工验证清单（需本地后端联调）。
- **统一响应已解包**：`ApiClient._parse` 把 `{success,data,error}` 解包后返回 `data` 本身；错误统一抛 `ApiException(status, message)`。页面拿到的数据直接按合同 JSON 形状消费；`ApiException.isQuota`（402）提示配额，409（`ILLEGAL_TRANSITION`/`SESSION_FINISHED`/`RECORD_ANSWERED`）直接展示后端 message。
- **JSON 严格按合同 schema**：字段名一律 camelCase（计划①③合同第 4 节）；`Instant` 时间为 ISO-8601 UTC 字符串，一律经共享 `parseInstant/instantText` 转 `toLocal()` 展示（兼容 epoch 秒旧格式，对齐现有页面写法）。
- **AI 字段可空宽容**：`briefing`/`analysis`/`aiFeedback`/`toolCalls`/`pendingConfirm` 允许 null 或任意结构，用共享 `JsonBlock` 宽容渲染；`generated=false`/`feedbackGenerated=false` 时展示后端 `error` 文案（"生成失败可重试"），不崩溃不阻塞。
- **状态机只在客户端做"显示层过滤"**：流转按钮按 `canTransitionTo` 语义只展示合法目标；最终校验在后端（非法流转 409）。客户端映射表必须与计划① `ApplicationStatus`/`RoundStatus`/`OfferStatus` 的 `canTransitionTo` 逐值对照（见各 Task Interfaces）。
- **Mobile 范围红线**：不录入/编辑 Company/Position/Resume/Offer/轮次（Web 专属）；不做错题本/复盘统计页；不吸引用户做 admin 类操作。只读 + 最小动作（状态流转、生成提纲、对比、作答/自评、确认工具调用）。
- **assistant API 为临时合同**：计划④未落地时，问 AI 页手工验证允许"接口 404 但 UI 不崩溃"；计划④合入后若字段名有出入，只需调整 `assistant_page.dart` 内 `_normalizeMessage` 一处解析函数。
- 所有代码注释使用中文；新文件放 `lib/pages/`（页面）与 `lib/core/`（共享件），与现有结构对齐；不改动 `lib/core/api.dart`、`lib/core/config.dart`、`lib/state/app_state.dart`、`lib/core/interview_ws.dart`。
- 每个 Task 结束执行 git commit（中文提交信息），commit 命令的工作目录为仓库根 `D:\projects\ai_interview_assistant`（PowerShell 5 下多条命令用分号分隔，不使用 `&&`）。

## Consumes：依赖 API 合同清单（页面消费视角汇总）

> 字段形状以下三份合同为准：计划① `2026-12-15-01-infra-career-service.md` 合同第 4 节 + Task 10/11/12 View record；计划③ `2026-12-15-03-question-service.md` 合同第 4/6 节；assistant 临时合同（规格第 6 节，以计划④ Produces 为最终合同）。全部经网关 `8080` 访问，JWT Bearer。

### 1. career-service（前缀 `/api/v2/career`）

```
GET   /applications → List<ApplicationView>
      {id, companyId, positionId, resumeId, status, expectedSalary, notes, appliedAt, createdAt, updatedAt}
      status ∈ WISHLIST/APPLIED/INTERVIEWING/OFFER/ACCEPTED/REJECTED/CLOSED
GET   /companies → List<CompanyView>{id, name, industry, size, website, notes, createdAt}
GET   /positions → List<PositionView>{id, companyId, title, jdText, analysis, sourceUrl, status, createdAt}
PATCH /applications/{id} ← {status?, resumeId?, expectedSalary?, notes?} → ApplicationView
      非法流转 → 409 ILLEGAL_TRANSITION（message 含当前状态说明）
GET   /applications/{id}/rounds → List<RoundView>
      {id, applicationId, roundType, scheduledAt, locationOrLink, status, briefing(对象或null), notes}
      status ∈ PLANNED/COMPLETED/CANCELLED；roundType 为开放字符串（WRITTEN/TECH1/TECH2/CROSS/HR/FINAL…）
POST  /rounds/{roundId}/briefing?applicationId={appId}（query param 必传）→ {generated: bool, briefing: 对象或null, error: string或null}
GET   /applications/{id}/offers → List<OfferView>
      {id, applicationId, baseSalary, bonus, equity, benefits, location, receivedAt, deadlineAt, status}
      status ∈ RECEIVED/ACCEPTED/DECLINED/EXPIRED
POST  /offers/compare ← {offerIds: [≥2个], preference?} → {generated: bool, analysis: 对象或null, error: string或null}
      不足 2 个 → 400 OFFER_IDS_REQUIRED；扣 offerCompare 配额，不足 → 402
```

申请状态合法流转（对照 `ApplicationStatus.canTransitionTo`：主链按序可跳步，非终态均可进 REJECTED/CLOSED，终态不可流转）：

```
WISHLIST     → APPLIED / INTERVIEWING / OFFER / ACCEPTED / REJECTED / CLOSED
APPLIED      → INTERVIEWING / OFFER / ACCEPTED / REJECTED / CLOSED
INTERVIEWING → OFFER / ACCEPTED / REJECTED / CLOSED
OFFER        → ACCEPTED / REJECTED / CLOSED
ACCEPTED / REJECTED / CLOSED →（终态，无）
```

### 2. question-service（前缀 `/api/v2/questions`）

```
POST /practice-sessions ← {source?: "BANK_RECOMMEND"|"MANUAL", positionId?, resumeId?, questionIds?, size?}
     → PracticeSessionView（创建响应含 records）；AI_GENERATED 禁止从此端点创建（400 INVALID_SOURCE）
POST /ai-generate ← {positionId?, resumeId?, count?(1~10缺省5), types?, requestId?}
     → {generated: bool, sessionId: string|null, records: [PracticeRecordView], error: string|null}
     失败 {generated:false, sessionId:null, records:[], error:"AI 服务暂不可用，可稍后重试"}；扣 aiQuestionGen 配额，不足 → 402
GET  /practice-sessions?status?&page=&size= → List<PracticeSessionView>（不含 records；恢复会话用）
GET  /practice-sessions/{sessionId} → PracticeSessionView（含 records）
POST /practice-sessions/{sessionId}/answers ← {recordId(必填), userAnswer(必填非空), requestId?}
     → {record: PracticeRecordView, feedbackGenerated: bool, error: string|null}
     已结束 409 SESSION_FINISHED；已作答 409 RECORD_ANSWERED
POST /practice-sessions/{sessionId}/records/{recordId}/self-rating ← {selfRating: "MASTERED"|"FUZZY"|"FAILED"}
     → PracticeRecordView；非法值 400 INVALID_SELF_RATING
POST /practice-sessions/{sessionId}/finish → PracticeSessionView
```

`PracticeSessionView`：`{id, source, status, context(对象或null), createdAt, finishedAt, records(仅detail/创建响应携带)}`。
`PracticeRecordView`（题面字段已由后端组装到顶层，题库题取 Question、AI 题取 generatedQuestionJson）：

```json
{
  "id": "…", "sessionId": "…", "questionId": "…"或null,
  "generatedQuestion": {"title","content","type","difficulty","tags","referenceAnswer"}或null,
  "title": "…", "content": "…", "type": "CODING", "difficulty": "HARD", "tags": ["…"],
  "referenceAnswer": "Markdown或null（未作答不下发）",
  "userAnswer": "…", "selfRating": "MASTERED|FUZZY|FAILED|null",
  "aiFeedback": {
    "score": 0, "verdict": "GOOD|PARTIAL|POOR",
    "strengths": ["…"], "gaps": ["…"],
    "referenceComparison": "Markdown", "suggestions": ["…"], "keyPoints": ["…"]
  }或null,
  "answered": true, "answeredAt": "…"或null, "adopted": false
}
```

### 3. assistant（**临时合同——以计划④ Produces 为最终合同**）

> 计划④文档撰写时尚未存在。以下形状按规格第 6 节（`AssistantController` 于 `/api/v2/ai/assistant/sessions`：会话创建、发消息、拉历史；每条助手消息存 `toolCallsJson`（工具名、参数、结果摘要）；高危动作先返回预览卡片、用户确认后执行）并参照现有 `/api/v2/ai/prepare/sessions` 的控制器模式推定。注意现有 prepare 控制器**不包 ApiResponse**（直接返回 List/对象），Flutter 解析已兼容两种形态。

```
GET  /api/v2/ai/assistant/sessions → [{id, title, updatedAt}]
POST /api/v2/ai/assistant/sessions → {id, title, updatedAt}
GET  /api/v2/ai/assistant/sessions/{id}/messages → [Message]
POST /api/v2/ai/assistant/sessions/{id}/messages ← {requestId, content(≤12000)} → Message（或全量消息列表，宽容处理）
POST /api/v2/ai/assistant/sessions/{id}/messages/{messageId}/confirm ← {requestId} → Message（执行后的助手消息）

Message = {
  id: string, role: "user"|"assistant", content: string,
  toolCalls: [{tool: string, args: 对象, summary: string}] | null,
  pendingConfirm: {toolCallId: string, tool: string, args: 对象, message: string} | null,
  createdAt: ISO 时间
}
```

---

### Task 1: 共享 UI 组件 + 管道列表页（申请列表 / 只读详情 / 状态流转）

**Files:**

- 新建 `springcloud-v2/mobile/lib/core/career_ui.dart`
- 新建 `springcloud-v2/mobile/lib/pages/pipeline_page.dart`

**Interfaces (Consumes):**

- `GET /api/v2/career/applications` → `List<ApplicationView>`（形状见 Consumes 1）
- `GET /api/v2/career/companies` / `GET /api/v2/career/positions` → 公司名/职位名 id→名称映射（`ApplicationView` 只含 companyId/positionId）
- `PATCH /api/v2/career/applications/{id}` body `{"status":"<目标>"}` → 成功返回新 `ApplicationView`；非法流转 409 `ILLEGAL_TRANSITION`，直接展示 message
- 流转按钮合法目标集 = 上方申请状态流转表（与 `canTransitionTo` 逐值一致）

- [ ] **Step 1: 新建共享组件 `lib/core/career_ui.dart`**

```dart
/// 计划⑥各精简页共用：时间解析/格式化、状态徽章、AI JSON 宽容渲染
import 'package:flutter/material.dart';
import 'package:intl/intl.dart';

/// ISO-8601 / epoch 秒宽容解析（career/question 后端为 Instant ISO 字符串）
DateTime? parseInstant(dynamic v) {
  if (v == null) return null;
  if (v is num) return DateTime.fromMillisecondsSinceEpoch(v.toInt() * 1000);
  if (v is String && v.isNotEmpty) {
    final t = DateTime.tryParse(v);
    if (t != null) return t.toLocal();
  }
  return null;
}

/// 'yyyy-MM-dd HH:mm' 展示；时间为空返回 '-'
String instantText(dynamic v) {
  final t = parseInstant(v);
  if (t == null) return '-';
  return DateFormat('yyyy-MM-dd HH:mm').format(t);
}

/// 通用状态徽章
class StatusBadge extends StatelessWidget {
  const StatusBadge({super.key, required this.label, required this.color});

  final String label;
  final Color color;

  @override
  Widget build(BuildContext context) {
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 3),
      decoration: BoxDecoration(
        color: color.withOpacity(0.1),
        borderRadius: BorderRadius.circular(999),
      ),
      child: Text(label, style: TextStyle(fontSize: 11, color: color)),
    );
  }
}

/// 申请状态中文标签（值域见计划①合同第 4 节）
const Map<String, String> kApplicationStatusLabels = {
  'WISHLIST': '心愿单',
  'APPLIED': '已投递',
  'INTERVIEWING': '面试中',
  'OFFER': '已拿Offer',
  'ACCEPTED': '已接受',
  'REJECTED': '已拒绝',
  'CLOSED': '已关闭',
};

Color applicationStatusColor(String status) {
  switch (status) {
    case 'WISHLIST':
      return Colors.grey;
    case 'APPLIED':
      return Colors.blue;
    case 'INTERVIEWING':
      return Colors.orange;
    case 'OFFER':
      return Colors.purple;
    case 'ACCEPTED':
      return Colors.green;
    case 'REJECTED':
      return Colors.red;
    case 'CLOSED':
      return Colors.blueGrey;
    default:
      return Colors.grey;
  }
}

/// 轮次状态标签
const Map<String, String> kRoundStatusLabels = {
  'PLANNED': '待进行',
  'COMPLETED': '已完成',
  'CANCELLED': '已取消',
};

/// Offer 状态标签
const Map<String, String> kOfferStatusLabels = {
  'RECEIVED': '已收到',
  'ACCEPTED': '已接受',
  'DECLINED': '已婉拒',
  'EXPIRED': '已过期',
};

/// 刷题自评标签
const Map<String, String> kSelfRatingLabels = {
  'MASTERED': '已掌握',
  'FUZZY': '模糊',
  'FAILED': '未掌握',
};

/// 题目类型标签
const Map<String, String> kQuestionTypeLabels = {
  'CONCEPT': '概念',
  'CODING': '编程',
  'SYSTEM_DESIGN': '系统设计',
  'PROJECT': '项目',
  'BEHAVIOR': '行为',
};

/// 难度标签
const Map<String, String> kDifficultyLabels = {
  'EASY': '简单',
  'MEDIUM': '中等',
  'HARD': '困难',
};

/// 从 View 列表构建 id→名称 映射（companyId/positionId 显示名用）
Map<String, String> nameMapOf(List list, String field) {
  final map = <String, String>{};
  for (final item in list) {
    if (item is Map) {
      final m = Map<String, dynamic>.from(item);
      final id = '${m['id'] ?? ''}';
      if (id.isNotEmpty) map[id] = '${m[field] ?? ''}';
    }
  }
  return map;
}

/// 任意 JSON（Map/List/标量）宽容渲染：AI 产出（briefing/analysis/aiFeedback）
/// 结构由提示词决定且允许演进，页面按"尽力翻译键名 + 递归展示"处理，永不崩溃
class JsonBlock extends StatelessWidget {
  const JsonBlock({super.key, required this.data, this.indent = 0});

  final dynamic data;
  final int indent;

  /// 常见键名中文翻译；未收录的键原样显示
  static const Map<String, String> _keyLabels = {
    'title': '标题',
    'summary': '摘要',
    'overview': '速览',
    'score': '评分',
    'verdict': '评价',
    'strengths': '答得好的点',
    'gaps': '遗漏/错误点',
    'suggestions': '改进建议',
    'keyPoints': '参考要点',
    'referenceComparison': '与参考答案对照',
    'companyOverview': '公司速览',
    'predictedQuestions': '高频问题预测',
    'selfIntro': '自我介绍要点',
    'weakPoints': '弱化点',
    'questionsToAsk': '反问建议',
    'recommendation': '建议倾向',
    'dimensions': '维度评分',
    'risks': '风险提示',
    'tool': '工具',
    'args': '参数',
    'message': '说明',
    'positionId': '职位ID',
    'resumeId': '简历ID',
    'requestId': '请求ID',
    'count': '数量',
    'types': '题型',
  };

  @override
  Widget build(BuildContext context) {
    return _render(context, data, indent);
  }

  Widget _render(BuildContext context, dynamic v, int level) {
    if (v == null) return const SizedBox.shrink();
    if ((v is String && v.isEmpty) ||
        (v is List && v.isEmpty) ||
        (v is Map && v.isEmpty)) {
      return const SizedBox.shrink();
    }
    if (v is num || v is bool || v is String) {
      return Padding(
        padding: EdgeInsets.only(left: 12.0 * level),
        child: Text('$v', style: const TextStyle(fontSize: 13, height: 1.5)),
      );
    }
    if (v is List) {
      final children = <Widget>[];
      for (final item in v) {
        children.add(_render(context, item, level));
      }
      return Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: children,
      );
    }
    if (v is Map) {
      final children = <Widget>[];
      v.forEach((k, val) {
        if (val == null) return;
        final key = '$k';
        children.add(Padding(
          padding: EdgeInsets.only(left: 12.0 * level, top: level == 0 ? 6 : 2),
          child: Text(
            _keyLabels[key] ?? key,
            style: TextStyle(
              fontSize: 12.5,
              fontWeight: FontWeight.w600,
              color: Theme.of(context).primaryColor,
            ),
          ),
        ));
        children.add(_render(context, val, level + 1));
      });
      return Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: children,
      );
    }
    return Text('$v', style: const TextStyle(fontSize: 13));
  }
}
```

- [ ] **Step 2: 新建管道列表页 `lib/pages/pipeline_page.dart`**

```dart
/// 求职管道：申请列表（状态徽章、只读详情、合法状态流转）+ 轮次日程入口
/// 完整编辑（建公司/职位/简历/申请、备注维护）在 Web 端
import 'package:flutter/material.dart';
import 'package:provider/provider.dart';

import '../core/api.dart';
import '../core/career_ui.dart';
import '../state/app_state.dart';
import 'rounds_page.dart';

/// 申请状态合法流转表（对照 career-service ApplicationStatus.canTransitionTo：
/// 主链 WISHLIST→APPLIED→INTERVIEWING→OFFER→ACCEPTED 允许按序跳步；
/// 非终态均可进入 REJECTED/CLOSED；终态不可再流转）
const Map<String, List<String>> kApplicationTransitions = {
  'WISHLIST': ['APPLIED', 'INTERVIEWING', 'OFFER', 'ACCEPTED', 'REJECTED', 'CLOSED'],
  'APPLIED': ['INTERVIEWING', 'OFFER', 'ACCEPTED', 'REJECTED', 'CLOSED'],
  'INTERVIEWING': ['OFFER', 'ACCEPTED', 'REJECTED', 'CLOSED'],
  'OFFER': ['ACCEPTED', 'REJECTED', 'CLOSED'],
  'ACCEPTED': [],
  'REJECTED': [],
  'CLOSED': [],
};

class PipelinePage extends StatefulWidget {
  const PipelinePage({super.key});

  @override
  State<PipelinePage> createState() => _PipelinePageState();
}

class _PipelinePageState extends State<PipelinePage> {
  List<Map<String, dynamic>> _apps = [];
  Map<String, String> _companyNames = {};
  Map<String, String> _positionTitles = {};
  bool _loading = true;
  String? _error;
  String? _transitioningId;

  @override
  void initState() {
    super.initState();
    _load();
  }

  Future<void> _load() async {
    setState(() {
      _loading = true;
      _error = null;
    });
    final api = context.read<AuthState>().api;
    try {
      // 申请列表 + 公司/职位字典并行拉取（ApplicationView 只含 id，展示需名称）
      final results = await Future.wait([
        api.get('/api/v2/career/applications'),
        api.get('/api/v2/career/companies'),
        api.get('/api/v2/career/positions'),
      ]);
      _apps = (results[0] as List)
          .map((e) => Map<String, dynamic>.from(e as Map))
          .toList();
      _companyNames = nameMapOf(results[1] as List, 'name');
      _positionTitles = nameMapOf(results[2] as List, 'title');
      _error = null;
    } on ApiException catch (e) {
      _error = e.message;
    } catch (e) {
      _error = '加载失败：$e';
    }
    if (!mounted) return;
    setState(() => _loading = false);
  }

  String _appTitle(Map<String, dynamic> app) {
    final positionId = '${app['positionId'] ?? ''}';
    final companyId = '${app['companyId'] ?? ''}';
    final title = _positionTitles[positionId] ?? '未知职位';
    final company = _companyNames[companyId] ?? '未知公司';
    return '$title · $company';
  }

  Future<void> _transition(Map<String, dynamic> app, String target) async {
    final id = '${app['id']}';
    final label = kApplicationStatusLabels[target] ?? target;
    final ok = await showDialog<bool>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: Text('流转到「$label」？'),
        content:
            const Text('状态流转由后端状态机校验；进入已接受/已拒绝/已关闭终态后不可再变更。'),
        actions: [
          TextButton(
              onPressed: () => Navigator.pop(ctx, false),
              child: const Text('取消')),
          FilledButton(
              onPressed: () => Navigator.pop(ctx, true),
              child: const Text('确认')),
        ],
      ),
    );
    if (ok != true || !mounted) return;
    setState(() => _transitioningId = id);
    final api = context.read<AuthState>().api;
    try {
      await api.patch('/api/v2/career/applications/$id',
          body: {'status': target});
      if (mounted) {
        ScaffoldMessenger.of(context)
            .showSnackBar(SnackBar(content: Text('已流转到「$label」')));
      }
    } on ApiException catch (e) {
      if (mounted) {
        ScaffoldMessenger.of(context)
            .showSnackBar(SnackBar(content: Text(e.message)));
      }
    } catch (e) {
      if (mounted) {
        ScaffoldMessenger.of(context)
            .showSnackBar(SnackBar(content: Text('操作失败：$e')));
      }
    }
    if (!mounted) return;
    setState(() => _transitioningId = null);
    _load();
  }

  void _openDetail(Map<String, dynamic> app) {
    showModalBottomSheet<void>(
      context: context,
      builder: (ctx) => _AppDetailSheet(
        app: app,
        companyName: _companyNames['${app['companyId'] ?? ''}'] ?? '-',
        positionTitle: _positionTitles['${app['positionId'] ?? ''}'] ?? '-',
      ),
    );
  }

  void _openRounds(Map<String, dynamic> app) {
    Navigator.of(context).push(MaterialPageRoute(
      builder: (_) => RoundsPage(
        applicationId: '${app['id']}',
        applicationTitle: _appTitle(app),
      ),
    ));
  }

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      appBar: AppBar(
        title: const Text('求职管道', style: TextStyle(fontSize: 17)),
        backgroundColor: Colors.white,
      ),
      body: _loading
          ? const Center(child: CircularProgressIndicator())
          : _error != null
              ? Center(
                  child: Column(
                    mainAxisSize: MainAxisSize.min,
                    children: [
                      Text(_error!, style: const TextStyle(color: Colors.red)),
                      const SizedBox(height: 12),
                      TextButton(onPressed: _load, child: const Text('重试')),
                    ],
                  ),
                )
              : _apps.isEmpty
                  ? const Center(
                      child: Text(
                        '还没有求职申请\n先到 Web 端「求职管道」创建公司与职位吧',
                        textAlign: TextAlign.center,
                        style: TextStyle(color: Colors.black45, height: 1.6),
                      ),
                    )
                  : RefreshIndicator(
                      onRefresh: _load,
                      child: ListView.separated(
                        padding: const EdgeInsets.all(12),
                        itemCount: _apps.length,
                        separatorBuilder: (_, __) => const SizedBox(height: 8),
                        itemBuilder: (context, i) {
                          final app = _apps[i];
                          final status = '${app['status'] ?? ''}';
                          final targets =
                              kApplicationTransitions[status] ?? const [];
                          return Card(
                            margin: EdgeInsets.zero,
                            child: Column(
                              crossAxisAlignment: CrossAxisAlignment.start,
                              children: [
                                ListTile(
                                  onTap: () => _openDetail(app),
                                  title: Text(_appTitle(app),
                                      maxLines: 1,
                                      overflow: TextOverflow.ellipsis,
                                      style: const TextStyle(fontSize: 14)),
                                  subtitle: Text(
                                    '投递 ${instantText(app['appliedAt'])} · '
                                    '更新 ${instantText(app['updatedAt'])}',
                                    style: const TextStyle(fontSize: 11.5),
                                  ),
                                  trailing: StatusBadge(
                                    label: kApplicationStatusLabels[status] ??
                                        status,
                                    color: applicationStatusColor(status),
                                  ),
                                ),
                                Padding(
                                  padding:
                                      const EdgeInsets.fromLTRB(16, 0, 16, 12),
                                  child: Wrap(
                                    spacing: 8,
                                    runSpacing: 4,
                                    children: [
                                      if (_transitioningId ==
                                          '${app['id']}')
                                        const SizedBox(
                                          width: 16,
                                          height: 16,
                                          child: CircularProgressIndicator(
                                              strokeWidth: 2),
                                        ),
                                      TextButton.icon(
                                        onPressed: () => _openRounds(app),
                                        icon: const Icon(Icons.event_note,
                                            size: 16),
                                        label: const Text('轮次日程',
                                            style: TextStyle(fontSize: 12)),
                                      ),
                                      for (final t in targets)
                                        ActionChip(
                                          backgroundColor: (t == 'REJECTED' ||
                                                  t == 'CLOSED')
                                              ? Colors.red.shade50
                                              : null,
                                          label: Text(
                                            kApplicationStatusLabels[t] ?? t,
                                            style: TextStyle(
                                              fontSize: 12,
                                              color: (t == 'REJECTED' ||
                                                      t == 'CLOSED')
                                                  ? Colors.red
                                                  : Theme.of(context)
                                                      .primaryColor,
                                            ),
                                          ),
                                          onPressed: () => _transition(app, t),
                                        ),
                                    ],
                                  ),
                                ),
                              ],
                            ),
                          );
                        },
                      ),
                    ),
    );
  }
}

/// 只读详情（完整编辑在 Web 端）
class _AppDetailSheet extends StatelessWidget {
  const _AppDetailSheet({
    required this.app,
    required this.companyName,
    required this.positionTitle,
  });

  final Map<String, dynamic> app;
  final String companyName;
  final String positionTitle;

  Widget _row(String label, String value) {
    return Padding(
      padding: const EdgeInsets.only(bottom: 10),
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          SizedBox(
            width: 88,
            child: Text(label,
                style: const TextStyle(
                    fontSize: 13, color: Colors.black45)),
          ),
          Expanded(
            child: Text(value,
                style: const TextStyle(fontSize: 13, height: 1.4)),
          ),
        ],
      ),
    );
  }

  @override
  Widget build(BuildContext context) {
    final status = '${app['status'] ?? ''}';
    return SafeArea(
      child: Container(
        padding: const EdgeInsets.all(20),
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Row(
              children: [
                Expanded(
                  child: Text('$positionTitle · $companyName',
                      maxLines: 2,
                      overflow: TextOverflow.ellipsis,
                      style: const TextStyle(
                          fontSize: 16, fontWeight: FontWeight.w600)),
                ),
                StatusBadge(
                  label: kApplicationStatusLabels[status] ?? status,
                  color: applicationStatusColor(status),
                ),
              ],
            ),
            const SizedBox(height: 16),
            Flexible(
              child: SingleChildScrollView(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    _row('期望薪资', '${app['expectedSalary'] ?? '-'}'),
                    _row('备注', '${app['notes'] ?? '-'}'),
                    _row('投递时间', instantText(app['appliedAt'])),
                    _row('更新时间', instantText(app['updatedAt'])),
                    _row('简历ID', '${app['resumeId'] ?? '-'}'),
                  ],
                ),
              ),
            ),
            const SizedBox(height: 8),
            SizedBox(
              width: double.infinity,
              child: TextButton(
                onPressed: () => Navigator.pop(context),
                child: const Text('关闭'),
              ),
            ),
          ],
        ),
      ),
    );
  }
}
```

- [ ] **Step 3: 运行静态分析确认通过**

Run: `npm run mobile:analyze`（cwd: `springcloud-v2`）
Expected: `No issues found!`（0 error / 0 warning / 0 info）。若报 `use_build_context_synchronously` 等 lint，按现有代码风格补 `if (!mounted) return;` 守卫或 `// ignore:` 注释后重跑。

- [ ] **Step 4: 手工验证要点（需本地后端：网关 8080 + career-service 就绪，App `flutter run`）**

1. 登录后首页面试 Tab（Task 6 前可临时从任意入口 push `PipelinePage()` 验证，或直接在 IDE hot-launch 指定 home）进入管道页：申请列表展示职位名 · 公司名、状态中文徽章、投递/更新时间。
2. 尚无申请的账号显示空态文案；断网启动显示错误 + 重试按钮。
3. 点申请卡片 → 弹出只读详情（期望薪资/备注/投递时间/更新时间/简历ID），无任何编辑控件。
4. 心愿单（WISHLIST）申请的动作区出现「轮次日程」+ 6 个流转 Chip（已投递/面试中/已拿Offer/已接受/已拒绝/已关闭）。
5. 点「已投递」→ 确认对话框 → 提示成功 → 列表刷新为蓝色「已投递」徽章，且动作区不再出现「已投递」及之前的状态。
6. 终态（ACCEPTED/REJECTED/CLOSED）申请动作区只剩「轮次日程」，无任何流转 Chip。
7. 经后端把某申请改到非预期状态后（模拟并发），点流转 Chip → SnackBar 展示后端 409 message，列表不崩溃。
8. 点「轮次日程」→ 跳转轮次页且顶部申请选择已默认选中该申请。

- [ ] **Step 5: 提交**

```powershell
git add springcloud-v2/mobile/lib/core/career_ui.dart springcloud-v2/mobile/lib/pages/pipeline_page.dart; git commit -m "feat(mobile): 求职管道精简页与共享UI组件"
```

---

### Task 2: 轮次日程页（按申请查看轮次 + AI 前情提要）

**Files:**

- 新建 `springcloud-v2/mobile/lib/pages/rounds_page.dart`

**Interfaces (Consumes):**

- `GET /api/v2/career/applications` → `List<ApplicationView>`（申请选择下拉数据源）
- `GET /api/v2/career/companies` + `GET /api/v2/career/positions` → 下拉项显示名（复用 `nameMapOf`）
- `GET /api/v2/career/applications/{id}/rounds` → `List<RoundView>`：`{id, applicationId, roundType, scheduledAt, locationOrLink, status, briefing(对象或null), notes}`，status ∈ `PLANNED/COMPLETED/CANCELLED`
- `POST /api/v2/career/rounds/{roundId}/briefing?applicationId={appId}`（applicationId 为 **query param**，响应 `{generated, briefing, error}`；`generated=false` 展示 error 可重试；`CANCELLED` 轮次后端返回 409 `ILLEGAL_TRANSITION`，页面不对其展示按钮）

- [ ] **Step 1: 新建 `lib/pages/rounds_page.dart`**

```dart
/// 轮次日程：按申请查看轮次时间/状态与 AI 前情提要（只读 + 生成提纲）
/// 轮次的创建/编辑/取消在 Web 端
import 'package:flutter/material.dart';
import 'package:provider/provider.dart';

import '../core/api.dart';
import '../core/career_ui.dart';
import '../state/app_state.dart';

/// 轮次类型标签（roundType 为开放字符串，未知值原样展示）
const Map<String, String> kRoundTypeLabels = {
  'WRITTEN': '笔试',
  'TECH1': '技术一面',
  'TECH2': '技术二面',
  'CROSS': '交叉面',
  'HR': 'HR面',
  'FINAL': '终面',
};

class RoundsPage extends StatefulWidget {
  const RoundsPage({super.key, this.applicationId, this.applicationTitle});

  /// 从管道页带入则默认选中该申请；从首页宫格进入为 null（自动选第一个申请）
  final String? applicationId;
  final String? applicationTitle;

  @override
  State<RoundsPage> createState() => _RoundsPageState();
}

class _RoundsPageState extends State<RoundsPage> {
  List<Map<String, dynamic>> _apps = [];
  String? _selectedAppId;
  Map<String, String> _companyNames = {};
  Map<String, String> _positionTitles = {};
  List<Map<String, dynamic>> _rounds = [];
  bool _loadingApps = true;
  bool _loadingRounds = false;
  String? _error;
  String? _generatingRoundId;

  @override
  void initState() {
    super.initState();
    _selectedAppId = widget.applicationId;
    _loadApps();
  }

  Future<void> _loadApps() async {
    final api = context.read<AuthState>().api;
    try {
      final results = await Future.wait([
        api.get('/api/v2/career/applications'),
        api.get('/api/v2/career/companies'),
        api.get('/api/v2/career/positions'),
      ]);
      _apps = (results[0] as List)
          .map((e) => Map<String, dynamic>.from(e as Map))
          .toList();
      _companyNames = nameMapOf(results[1] as List, 'name');
      _positionTitles = nameMapOf(results[2] as List, 'title');
      _error = null;
    } on ApiException catch (e) {
      _error = e.message;
    } catch (e) {
      _error = '加载申请失败：$e';
    }
    if (!mounted) return;
    // 管道页带入的申请可能已被删除：不在列表时回退到第一个申请，避免下拉 value 断言
    if (_selectedAppId != null &&
        !_apps.any((a) => '${a['id']}' == _selectedAppId)) {
      _selectedAppId = null;
    }
    setState(() => _loadingApps = false);
    if (_selectedAppId != null) {
      await _loadRounds();
    } else if (_apps.isNotEmpty) {
      await _selectApp('${_apps.first['id']}');
    }
  }

  Future<void> _selectApp(String appId) async {
    setState(() {
      _selectedAppId = appId;
      _loadingRounds = true;
      _error = null;
    });
    await _loadRounds();
  }

  Future<void> _loadRounds() async {
    final appId = _selectedAppId;
    if (appId == null) return;
    final api = context.read<AuthState>().api;
    try {
      final data = await api.get('/api/v2/career/applications/$appId/rounds');
      _rounds = (data as List)
          .map((e) => Map<String, dynamic>.from(e as Map))
          .toList();
      _error = null;
    } on ApiException catch (e) {
      _error = e.message;
    } catch (e) {
      _error = '加载轮次失败：$e';
    }
    if (!mounted) return;
    setState(() => _loadingRounds = false);
  }

  String _appTitle(Map<String, dynamic> app) {
    final company = _companyNames['${app['companyId'] ?? ''}'] ?? '未知公司';
    final title = _positionTitles['${app['positionId'] ?? ''}'] ?? '未知职位';
    return '$title · $company';
  }

  /// 生成前情提要：POST /rounds/{roundId}/briefing?applicationId=xxx（合同：applicationId 为 query param）
  /// 响应 {generated, briefing, error}；generated=false 展示 error 文案（AI 失败可重试，不抛 5xx）
  Future<void> _generateBriefing(Map<String, dynamic> round) async {
    final roundId = '${round['id']}';
    final appId = _selectedAppId!;
    setState(() => _generatingRoundId = roundId);
    final api = context.read<AuthState>().api;
    try {
      final data = await api
          .post('/api/v2/career/rounds/$roundId/briefing?applicationId=$appId');
      final generated = data is Map && data['generated'] == true;
      final error = data is Map ? data['error'] : null;
      if (mounted) {
        ScaffoldMessenger.of(context).showSnackBar(SnackBar(
          content: Text(generated
              ? '提纲已生成'
              : '${error ?? 'AI 服务暂不可用，可稍后重试'}'),
        ));
      }
    } on ApiException catch (e) {
      if (mounted) {
        ScaffoldMessenger.of(context)
            .showSnackBar(SnackBar(content: Text(e.message)));
      }
    } catch (e) {
      if (mounted) {
        ScaffoldMessenger.of(context)
            .showSnackBar(SnackBar(content: Text('生成失败：$e')));
      }
    }
    if (!mounted) return;
    setState(() => _generatingRoundId = null);
    _loadRounds();
  }

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      appBar: AppBar(
        title: Text(
          widget.applicationTitle ?? '轮次日程',
          style: const TextStyle(fontSize: 17),
        ),
        backgroundColor: Colors.white,
      ),
      body: _loadingApps
          ? const Center(child: CircularProgressIndicator())
          : _error != null && _apps.isEmpty
              ? Center(
                  child: Column(
                    mainAxisSize: MainAxisSize.min,
                    children: [
                      Text(_error!, style: const TextStyle(color: Colors.red)),
                      const SizedBox(height: 12),
                      TextButton(onPressed: _loadApps, child: const Text('重试')),
                    ],
                  ),
                )
              : _apps.isEmpty
                  ? const Center(
                      child: Text('还没有求职申请\n先在 Web 端创建申请并安排轮次日程',
                          textAlign: TextAlign.center,
                          style:
                              TextStyle(color: Colors.black45, height: 1.6)),
                    )
                  : Column(
                      children: [
                        Container(
                          color: Colors.white,
                          padding: const EdgeInsets.symmetric(
                              horizontal: 12, vertical: 8),
                          child: DropdownButtonFormField<String>(
                            value: _selectedAppId,
                            isExpanded: true,
                            decoration: const InputDecoration(
                              labelText: '选择申请',
                              border: OutlineInputBorder(),
                              isDense: true,
                            ),
                            items: [
                              for (final app in _apps)
                                DropdownMenuItem(
                                  value: '${app['id']}',
                                  child: Text(_appTitle(app),
                                      maxLines: 1,
                                      overflow: TextOverflow.ellipsis,
                                      style: const TextStyle(fontSize: 13)),
                                ),
                            ],
                            onChanged: (v) {
                              if (v != null && v != _selectedAppId) {
                                _selectApp(v);
                              }
                            },
                          ),
                        ),
                        const Divider(height: 1),
                        Expanded(
                          child: _selectedAppId == null || _loadingRounds
                              ? const Center(
                                  child: CircularProgressIndicator())
                              : _rounds.isEmpty
                                  ? const Center(
                                      child: Text(
                                          '该申请还没有轮次\n在 Web 端「轮次准备」页安排轮次日程',
                                          textAlign: TextAlign.center,
                                          style: TextStyle(
                                              color: Colors.black45,
                                              height: 1.6)),
                                    )
                                  : RefreshIndicator(
                                      onRefresh: _loadRounds,
                                      child: ListView.separated(
                                        padding: const EdgeInsets.all(12),
                                        itemCount: _rounds.length,
                                        separatorBuilder: (_, __) =>
                                            const SizedBox(height: 8),
                                        itemBuilder: (context, i) {
                                          final round = _rounds[i];
                                          return _RoundCard(
                                            round: round,
                                            generating: _generatingRoundId ==
                                                '${round['id']}',
                                            onGenerate: () =>
                                                _generateBriefing(round),
                                          );
                                        },
                                      ),
                                    ),
                        ),
                      ],
                    ),
    );
  }
}

/// 单个轮次卡片：日程信息 + 前情提要（briefing 宽容渲染）+ 生成按钮
class _RoundCard extends StatelessWidget {
  const _RoundCard({
    required this.round,
    required this.generating,
    required this.onGenerate,
  });

  final Map<String, dynamic> round;
  final bool generating;
  final VoidCallback onGenerate;

  @override
  Widget build(BuildContext context) {
    final status = '${round['status'] ?? ''}';
    final roundType = '${round['roundType'] ?? ''}';
    final briefing = round['briefing'];
    final location = '${round['locationOrLink'] ?? ''}';
    final notes = '${round['notes'] ?? ''}';
    return Card(
      margin: EdgeInsets.zero,
      child: Padding(
        padding: const EdgeInsets.all(14),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Row(
              children: [
                Expanded(
                  child: Text(kRoundTypeLabels[roundType] ?? roundType,
                      style: const TextStyle(
                          fontSize: 14, fontWeight: FontWeight.w600)),
                ),
                StatusBadge(
                  label: kRoundStatusLabels[status] ?? status,
                  color: status == 'PLANNED'
                      ? Colors.orange
                      : status == 'COMPLETED'
                          ? Colors.green
                          : Colors.blueGrey,
                ),
              ],
            ),
            const SizedBox(height: 6),
            Text('时间 ${instantText(round['scheduledAt'])}',
                style: const TextStyle(
                    fontSize: 12.5, color: Colors.black54)),
            if (location.isNotEmpty && location != 'null')
              Padding(
                padding: const EdgeInsets.only(top: 2),
                child: Text('地点/链接 $location',
                    style: const TextStyle(
                        fontSize: 12.5, color: Colors.black54)),
              ),
            if (notes.isNotEmpty && notes != 'null')
              Padding(
                padding: const EdgeInsets.only(top: 2),
                child: Text('备注 $notes',
                    style: const TextStyle(
                        fontSize: 12.5, color: Colors.black54)),
              ),
            const Divider(height: 20),
            if (briefing == null)
              const Text('暂无前情提要，可让 AI 结合 JD 分析、简历与公司信息生成',
                  style: TextStyle(fontSize: 12, color: Colors.black38))
            else
              Container(
                width: double.infinity,
                padding: const EdgeInsets.all(10),
                decoration: BoxDecoration(
                  color: const Color(0xFFF7F8FC),
                  borderRadius: BorderRadius.circular(8),
                ),
                child: JsonBlock(data: briefing),
              ),
            if (status != 'CANCELLED')
              Align(
                alignment: Alignment.centerRight,
                child: TextButton.icon(
                  onPressed: generating ? null : onGenerate,
                  icon: generating
                      ? const SizedBox(
                          width: 14,
                          height: 14,
                          child: CircularProgressIndicator(strokeWidth: 2))
                      : const Icon(Icons.auto_awesome, size: 16),
                  label: Text(briefing == null ? '生成提纲' : '重新生成',
                      style: const TextStyle(fontSize: 12)),
                ),
              ),
          ],
        ),
      ),
    );
  }
}
```

- [ ] **Step 2: 运行静态分析确认通过**

Run: `npm run mobile:analyze`（cwd: `springcloud-v2`）
Expected: `No issues found!`

- [ ] **Step 3: 手工验证要点（本地后端 career-service 就绪）**

1. 从管道页点「轮次日程」进入：顶部下拉已选中来源申请，标题显示"职位 · 公司"。
2. 从首页宫格直接进入（Task 6 后）：自动选中第一个申请；无申请账号显示空态。
3. 切换下拉申请 → 轮次列表刷新为该申请的轮次，按 scheduledAt 升序。
4. 轮次卡片显示类型中文标签（WRITTEN→笔试等）、时间、地点/链接、状态徽章；未知 roundType 原样显示不崩溃。
5. 无 briefing 的轮次显示占位文案 + 「生成提纲」；点击 → 提示"提纲已生成" → briefing 内容以键值/列表渲染（公司速览/高频问题预测等）。
6. 已有 briefing 的轮次按钮文案为「重新生成」，点击后内容更新。
7. 本地无 AI_API_KEY（降级）时点生成 → SnackBar 显示后端 error 文案，页面不崩溃，briefing 保持空。
8. CANCELLED 轮次不显示生成按钮。

- [ ] **Step 4: 提交**

```powershell
git add springcloud-v2/mobile/lib/pages/rounds_page.dart; git commit -m "feat(mobile): 轮次日程精简页与前情提要生成"
```

---

### Task 3: Offer 列表页（聚合查看 + 多选 AI 对比）

**Files:**

- 新建 `springcloud-v2/mobile/lib/pages/offers_page.dart`

**Interfaces (Consumes):**

- `GET /api/v2/career/applications` → 分组数据源；`GET /companies` + `GET /positions` → 分组头显示名
- `GET /api/v2/career/applications/{id}/offers` → `List<OfferView>`：`{id, applicationId, baseSalary, bonus, equity, benefits, location, receivedAt, deadlineAt, status}`，status ∈ `RECEIVED/ACCEPTED/DECLINED/EXPIRED`（无全局 Offer 列表端点，按申请聚合；单个申请拉取失败静默跳过不影响整体）
- `POST /api/v2/career/offers/compare` body `{"offerIds": [≥2]}` → `{generated, analysis, error}`（AI 结果**即时返回不落库**，扣 `offerCompare` 配额：不足 402 由 `ApiException.isQuota` 捕获展示；<2 个 400 `OFFER_IDS_REQUIRED`——客户端按钮已按 ≥2 过滤）
- Offer 的录入/编辑/状态流转（含 accept 联动入职计划）全部在 Web 端，本页只读 + 对比

- [ ] **Step 1: 新建 `lib/pages/offers_page.dart`**

```dart
/// Offer 列表：聚合查看全部申请已录入的 Offer + 多选 AI 对比（结果即时返回不落库）
/// Offer 的录入/编辑/状态流转（含接受）在 Web 端
import 'package:flutter/material.dart';
import 'package:provider/provider.dart';

import '../core/api.dart';
import '../core/career_ui.dart';
import '../state/app_state.dart';

class OffersPage extends StatefulWidget {
  const OffersPage({super.key});

  @override
  State<OffersPage> createState() => _OffersPageState();
}

class _OffersPageState extends State<OffersPage> {
  /// 分组数据：[{application: Map, offers: List<Map>}]
  List<Map<String, dynamic>> _groups = [];
  final Set<String> _selectedOfferIds = {};
  Map<String, String> _companyNames = {};
  Map<String, String> _positionTitles = {};
  bool _loading = true;
  bool _comparing = false;
  String? _error;

  @override
  void initState() {
    super.initState();
    _load();
  }

  Future<void> _load() async {
    setState(() {
      _loading = true;
      _error = null;
    });
    final api = context.read<AuthState>().api;
    try {
      final results = await Future.wait([
        api.get('/api/v2/career/applications'),
        api.get('/api/v2/career/companies'),
        api.get('/api/v2/career/positions'),
      ]);
      _companyNames = nameMapOf(results[1] as List, 'name');
      _positionTitles = nameMapOf(results[2] as List, 'title');
      final apps = (results[0] as List)
          .map((e) => Map<String, dynamic>.from(e as Map))
          .toList();
      // 逐申请拉 Offer（无全局列表端点）；单个申请拉取失败静默跳过
      final offerLists = await Future.wait(apps.map((app) async {
        try {
          final offers =
              await api.get('/api/v2/career/applications/${app['id']}/offers');
          return (offers as List)
              .map((e) => Map<String, dynamic>.from(e as Map))
              .toList();
        } catch (_) {
          return <Map<String, dynamic>>[];
        }
      }));
      final groups = <Map<String, dynamic>>[];
      for (var i = 0; i < apps.length; i++) {
        if (offerLists[i].isNotEmpty) {
          groups.add({'application': apps[i], 'offers': offerLists[i]});
        }
      }
      _groups = groups;
      _selectedOfferIds.clear();
      _error = null;
    } on ApiException catch (e) {
      _error = e.message;
    } catch (e) {
      _error = '加载失败：$e';
    }
    if (!mounted) return;
    setState(() => _loading = false);
  }

  String _groupTitle(Map<String, dynamic> app) {
    final company = _companyNames['${app['companyId'] ?? ''}'] ?? '未知公司';
    final title = _positionTitles['${app['positionId'] ?? ''}'] ?? '未知职位';
    return '$title · $company';
  }

  void _toggleSelect(String offerId) {
    setState(() {
      if (_selectedOfferIds.contains(offerId)) {
        _selectedOfferIds.remove(offerId);
      } else {
        _selectedOfferIds.add(offerId);
      }
    });
  }

  Color _offerStatusColor(String status) {
    switch (status) {
      case 'ACCEPTED':
        return Colors.green;
      case 'DECLINED':
        return Colors.grey;
      case 'EXPIRED':
        return Colors.red;
      default:
        return Colors.purple; // RECEIVED
    }
  }

  /// AI 对比（扣 offerCompare 配额）：POST /offers/compare {offerIds}
  /// 响应 {generated, analysis, error}；analysis 为 AI 对比 JSON（量化对比/维度评分/风险提示/建议倾向），宽容渲染
  Future<void> _compare() async {
    if (_selectedOfferIds.length < 2) return;
    setState(() => _comparing = true);
    final api = context.read<AuthState>().api;
    try {
      final data = await api.post('/api/v2/career/offers/compare',
          body: {'offerIds': _selectedOfferIds.toList()});
      if (mounted) {
        final generated = data is Map && data['generated'] == true;
        final analysis = data is Map ? data['analysis'] : null;
        final error = data is Map ? data['error'] : null;
        await showModalBottomSheet<void>(
          context: context,
          isScrollControlled: true,
          builder: (ctx) => SafeArea(
            child: Container(
              constraints: BoxConstraints(
                  maxHeight: MediaQuery.of(ctx).size.height * 0.75),
              padding: const EdgeInsets.all(20),
              child: Column(
                mainAxisSize: MainAxisSize.min,
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text('Offer 对比结果',
                      style: Theme.of(ctx).textTheme.titleMedium),
                  const SizedBox(height: 12),
                  Flexible(
                    child: SingleChildScrollView(
                      child: generated && analysis != null
                          ? JsonBlock(data: analysis)
                          : Text('${error ?? 'AI 服务暂不可用，可稍后重试'}',
                              style: const TextStyle(
                                  fontSize: 13, color: Colors.black54)),
                    ),
                  ),
                  SizedBox(
                    width: double.infinity,
                    child: TextButton(
                      onPressed: () => Navigator.pop(ctx),
                      child: const Text('关闭'),
                    ),
                  ),
                ],
              ),
            ),
          ),
        );
      }
    } on ApiException catch (e) {
      if (mounted) {
        ScaffoldMessenger.of(context)
            .showSnackBar(SnackBar(content: Text(e.message)));
      }
    } catch (e) {
      if (mounted) {
        ScaffoldMessenger.of(context)
            .showSnackBar(SnackBar(content: Text('对比失败：$e')));
      }
    }
    if (!mounted) return;
    setState(() => _comparing = false);
  }

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      appBar: AppBar(
        title: const Text('Offer 列表', style: TextStyle(fontSize: 17)),
        backgroundColor: Colors.white,
      ),
      bottomNavigationBar: SafeArea(
        child: Container(
          padding: const EdgeInsets.fromLTRB(16, 8, 16, 8),
          decoration: BoxDecoration(
            color: Colors.white,
            border: Border(top: BorderSide(color: Colors.grey.shade200)),
          ),
          child: FilledButton.icon(
            onPressed: (_selectedOfferIds.length >= 2 && !_comparing)
                ? _compare
                : null,
            style: FilledButton.styleFrom(
              backgroundColor: Theme.of(context).primaryColor,
            ),
            icon: _comparing
                ? const SizedBox(
                    width: 16,
                    height: 16,
                    child: CircularProgressIndicator(
                        strokeWidth: 2, color: Colors.white))
                : const Icon(Icons.insights),
            label: Text(
              _comparing
                  ? 'AI 对比中…'
                  : 'AI 对比（已选 ${_selectedOfferIds.length} 个，需 ≥2）',
            ),
          ),
        ),
      ),
      body: _loading
          ? const Center(child: CircularProgressIndicator())
          : _error != null
              ? Center(
                  child: Column(
                    mainAxisSize: MainAxisSize.min,
                    children: [
                      Text(_error!, style: const TextStyle(color: Colors.red)),
                      const SizedBox(height: 12),
                      TextButton(onPressed: _load, child: const Text('重试')),
                    ],
                  ),
                )
              : _groups.isEmpty
                  ? const Center(
                      child: Text('还没有已录入的 Offer\n在 Web 端申请进入 OFFER 状态后录入',
                          textAlign: TextAlign.center,
                          style:
                              TextStyle(color: Colors.black45, height: 1.6)),
                    )
                  : RefreshIndicator(
                      onRefresh: _load,
                      child: ListView.separated(
                        padding: const EdgeInsets.all(12),
                        itemCount: _groups.length,
                        separatorBuilder: (_, __) => const SizedBox(height: 8),
                        itemBuilder: (context, i) {
                          final g = _groups[i];
                          final app =
                              Map<String, dynamic>.from(g['application'] as Map);
                          final offers = (g['offers'] as List)
                              .map((e) =>
                                  Map<String, dynamic>.from(e as Map))
                              .toList();
                          return Card(
                            margin: EdgeInsets.zero,
                            child: Column(
                              crossAxisAlignment: CrossAxisAlignment.start,
                              children: [
                                Padding(
                                  padding:
                                      const EdgeInsets.fromLTRB(16, 12, 16, 4),
                                  child: Row(
                                    children: [
                                      Expanded(
                                        child: Text(_groupTitle(app),
                                            maxLines: 1,
                                            overflow: TextOverflow.ellipsis,
                                            style: const TextStyle(
                                                fontSize: 13.5,
                                                fontWeight: FontWeight.w600)),
                                      ),
                                      Text('${offers.length} 个 Offer',
                                          style: const TextStyle(
                                              fontSize: 12,
                                              color: Colors.black45)),
                                    ],
                                  ),
                                ),
                                const Divider(height: 8),
                                for (final offer in offers)
                                  _OfferTile(
                                    offer: offer,
                                    selected: _selectedOfferIds
                                        .contains('${offer['id']}'),
                                    onToggle: () => _toggleSelect(
                                        '${offer['id']}'),
                                  ),
                              ],
                            ),
                          );
                        },
                      ),
                    ),
    );
  }
}

/// 单个 Offer 行：勾选参与对比 + 关键字段只读展示
class _OfferTile extends StatelessWidget {
  const _OfferTile({
    required this.offer,
    required this.selected,
    required this.onToggle,
  });

  final Map<String, dynamic> offer;
  final bool selected;
  final VoidCallback onToggle;

  @override
  Widget build(BuildContext context) {
    final status = '${offer['status'] ?? ''}';
    final base = '${offer['baseSalary'] ?? '-'}';
    final bonus = '${offer['bonus'] ?? ''}';
    final equity = '${offer['equity'] ?? ''}';
    final location = '${offer['location'] ?? '-'}';
    return CheckboxListTile(
      value: selected,
      onChanged: (_) => onToggle(),
      controlAffinity: ListTileControlAffinity.leading,
      dense: true,
      title: Text('$base · $location',
          maxLines: 1,
          overflow: TextOverflow.ellipsis,
          style: TextStyle(
              fontSize: 13.5,
              fontWeight: selected ? FontWeight.w600 : FontWeight.normal)),
      subtitle: Padding(
        padding: const EdgeInsets.only(top: 3),
        child: Text(
          '奖金 ${bonus.isEmpty || bonus == 'null' ? '-' : bonus}'
          ' · 期权 ${equity.isEmpty || equity == 'null' ? '-' : equity}'
          ' · 截止 ${instantText(offer['deadlineAt'])}',
          maxLines: 2,
          overflow: TextOverflow.ellipsis,
          style: const TextStyle(fontSize: 11.5),
        ),
      ),
      secondary: StatusBadge(
        label: kOfferStatusLabels[status] ?? status,
        color: _offerStatusColor(status),
      ),
    );
  }
}
```

- [ ] **Step 2: 运行静态分析确认通过**

Run: `npm run mobile:analyze`（cwd: `springcloud-v2`）
Expected: `No issues found!`

- [ ] **Step 3: 手工验证要点（本地后端 career-service 就绪；在 Web 端预置 ≥1 个含 Offer 的申请）**

1. Offer 页按申请分组展示全部 Offer，分组头显示"职位 · 公司"与 Offer 数量；无 Offer 的申请不出现分组。
2. Offer 行显示薪资 · 地点、奖金/期权/截止时间、状态中文徽章。
3. 勾选 1 个 Offer 时底部按钮文案"需 ≥2"且禁用；勾选 ≥2 后按钮可用。
4. 点「AI 对比」→ 结果弹层渲染 analysis（量化对比/维度评分/建议倾向等键名已翻译）。
5. 本地无 AI_API_KEY（降级）时点对比 → 弹层显示后端 error 文案（`generated=false`），不崩溃。
6. mock 后端返回 402（或清空配额）→ SnackBar 展示配额 message。
7. 某一申请 offers 接口异常（mock 500）→ 其余申请的 Offer 仍正常展示。
8. 下拉刷新 → 列表与勾选状态重置。

- [ ] **Step 4: 提交**

```powershell
git add springcloud-v2/mobile/lib/pages/offers_page.dart; git commit -m "feat(mobile): Offer聚合列表与AI对比"
```

---

### Task 4: 刷题页（推荐/AI 生题 → 逐题作答 → AI 批改 → 自评标注）

**Files:**

- 新建 `springcloud-v2/mobile/lib/pages/practice_page.dart`

**Interfaces (Consumes):**

- `POST /api/v2/questions/practice-sessions` body `{"source":"BANK_RECOMMEND","size":10}` → `PracticeSessionView`（**创建响应含 records**；`records` 元素形状见 Consumes 2 的 `PracticeRecordView`，题面字段已组装到顶层）
- `POST /api/v2/questions/ai-generate` body `{"count":5,"requestId":"m<时间戳>"}` → `{generated, sessionId, records, error}`（扣 `aiQuestionGen` 配额：402 由 `ApiException.isQuota` 展示；`generated=false` 展示 error、不进入会话）
- `POST /api/v2/questions/practice-sessions/{sessionId}/answers` body `{"recordId","userAnswer"}` → `{record, feedbackGenerated, error}`；409 `SESSION_FINISHED`/`RECORD_ANSWERED` 直接展示 message
- `POST /api/v2/questions/practice-sessions/{sessionId}/records/{recordId}/self-rating` body `{"selfRating":"MASTERED|FUZZY|FAILED"}` → `PracticeRecordView`
- `POST /api/v2/questions/practice-sessions/{sessionId}/finish` → `PracticeSessionView`
- `GET /api/v2/questions/practice-sessions?status=ONGOING` + `GET /practice-sessions/{id}`（含 records）→ 恢复未完成会话
- `referenceAnswer` 仅在已作答 record 上非空（后端防泄题），未作答界面不存在参考答案

- [ ] **Step 1: 新建 `lib/pages/practice_page.dart`**

```dart
/// 刷题：题库推荐 / AI 生题 → 逐题作答 → AI 批改 → 自评标注 → 结束
/// 错题本/复盘统计/采纳入库/换题等完整能力在 Web 端
import 'package:flutter/material.dart';
import 'package:provider/provider.dart';

import '../core/api.dart';
import '../core/career_ui.dart';
import '../state/app_state.dart';

class PracticePage extends StatefulWidget {
  const PracticePage({super.key});

  @override
  State<PracticePage> createState() => _PracticePageState();
}

class _PracticePageState extends State<PracticePage> {
  /// 页面阶段：idle（未开始）→ answering（作答中）→ finished（已结束）
  String _phase = 'idle';
  String? _sessionId;
  List<Map<String, dynamic>> _records = [];
  int _index = 0;
  bool _loading = false;
  bool _submitting = false;
  bool _rating = false;
  bool _finishing = false;
  String? _error;
  final TextEditingController _answerController = TextEditingController();

  @override
  void dispose() {
    _answerController.dispose();
    super.dispose();
  }

  /// 题库推荐开新会话：POST /practice-sessions {source: BANK_RECOMMEND, size: 10}
  Future<void> _startRecommend() =>
      _createSession('/api/v2/questions/practice-sessions',
          body: {'source': 'BANK_RECOMMEND', 'size': 10});

  /// AI 生题开新会话：POST /ai-generate {count: 5, requestId}（扣 aiQuestionGen 配额）
  Future<void> _startAiGenerate() =>
      _createSession('/api/v2/questions/ai-generate',
          body: {
            'count': 5,
            'requestId': 'm${DateTime.now().millisecondsSinceEpoch}',
          });

  /// 恢复最近一个进行中会话：GET /practice-sessions?status=ONGOING → GET detail
  Future<void> _resumeSession() async {
    setState(() {
      _loading = true;
      _error = null;
    });
    final api = context.read<AuthState>().api;
    try {
      final data =
          await api.get('/api/v2/questions/practice-sessions?status=ONGOING');
      final sessions = (data as List)
          .map((e) => Map<String, dynamic>.from(e as Map))
          .toList();
      if (sessions.isEmpty) {
        _error = '没有进行中的刷题会话，先开始一轮吧';
      } else {
        await _openSession('${sessions.first['id']}');
      }
    } on ApiException catch (e) {
      _error = e.message;
    } catch (e) {
      _error = '加载失败：$e';
    }
    if (!mounted) return;
    setState(() => _loading = false);
  }

  /// 打开指定会话（恢复场景）：GET /practice-sessions/{id} → 含 records
  Future<void> _openSession(String sessionId) async {
    final api = context.read<AuthState>().api;
    try {
      final data =
          await api.get('/api/v2/questions/practice-sessions/$sessionId');
      final session = Map<String, dynamic>.from(data as Map);
      _applySession(
        sessionId: '${session['id']}',
        records: (session['records'] as List?) ?? const [],
      );
      if ('${session['status'] ?? ''}' == 'FINISHED') {
        _phase = 'finished';
      } else {
        // 定位到第一个未作答的题；全部已答停最后一题
        var idx = 0;
        for (var i = 0; i < _records.length; i++) {
          idx = i;
          if (_records[i]['answered'] != true) break;
        }
        _index = idx;
        _phase = _records.isEmpty ? 'finished' : 'answering';
        _answerController.text =
            '${_records[_index]['userAnswer'] ?? ''}';
      }
      _error = null;
    } on ApiException catch (e) {
      _error = e.message;
    } catch (e) {
      _error = '加载失败：$e';
    }
    if (!mounted) return;
    setState(() => _loading = false);
  }

  /// 统一开新会话：推荐走 PracticeSessionView（创建响应含 records），
  /// AI 生题走 AiGenerateView {generated, sessionId, records, error}
  Future<void> _createSession(String path,
      {required Map<String, dynamic> body}) async {
    setState(() {
      _loading = true;
      _error = null;
    });
    final api = context.read<AuthState>().api;
    try {
      final data = await api.post(path, body: body);
      if (path.endsWith('/ai-generate')) {
        final ok = data is Map && data['generated'] == true;
        if (!ok) {
          final err = data is Map ? data['error'] : null;
          _error = '${err ?? 'AI 服务暂不可用，可稍后重试'}';
        } else {
          final session = Map<String, dynamic>.from(data as Map);
          _applySession(
            sessionId: '${session['sessionId']}',
            records: (session['records'] as List?) ?? const [],
          );
        }
      } else {
        final session = Map<String, dynamic>.from(data as Map);
        _applySession(
          sessionId: '${session['id']}',
          records: (session['records'] as List?) ?? const [],
        );
      }
    } on ApiException catch (e) {
      _error = e.message;
    } catch (e) {
      _error = '加载失败：$e';
    }
    if (!mounted) return;
    setState(() => _loading = false);
  }

  void _applySession(
      {required String sessionId, required List records}) {
    _records = records
        .map((e) => Map<String, dynamic>.from(e as Map))
        .toList();
    _sessionId = sessionId;
    _index = 0;
    _phase = _records.isEmpty ? 'finished' : 'answering';
    _answerController.text = '';
    _error = null;
  }

  /// 提交作答：POST /answers {recordId, userAnswer} → {record, feedbackGenerated, error}
  /// 409 RECORD_ANSWERED/SESSION_FINISHED 直接展示后端 message
  Future<void> _submitAnswer() async {
    final record = _records[_index];
    final text = _answerController.text.trim();
    if (text.isEmpty) {
      ScaffoldMessenger.of(context)
          .showSnackBar(const SnackBar(content: Text('请先写下你的作答')));
      return;
    }
    setState(() => _submitting = true);
    final api = context.read<AuthState>().api;
    try {
      final data = await api.post(
          '/api/v2/questions/practice-sessions/$_sessionId/answers',
          body: {'recordId': '${record['id']}', 'userAnswer': text});
      if (data is Map) {
        final updated = data['record'];
        if (updated is Map) {
          setState(() {
            _records[_index] = Map<String, dynamic>.from(updated);
          });
        }
        if (data['feedbackGenerated'] == false &&
            data['error'] != null &&
            mounted) {
          ScaffoldMessenger.of(context)
              .showSnackBar(SnackBar(content: Text('${data['error']}')));
        }
      }
    } on ApiException catch (e) {
      if (mounted) {
        ScaffoldMessenger.of(context)
            .showSnackBar(SnackBar(content: Text(e.message)));
      }
    } catch (e) {
      if (mounted) {
        ScaffoldMessenger.of(context)
            .showSnackBar(SnackBar(content: Text('提交失败：$e')));
      }
    }
    if (!mounted) return;
    setState(() => _submitting = false);
  }

  /// 自评标注：POST /self-rating {selfRating} → PracticeRecordView（重复提交可更新）
  Future<void> _rate(String rating) async {
    final record = _records[_index];
    setState(() => _rating = true);
    final api = context.read<AuthState>().api;
    try {
      final data = await api.post(
          '/api/v2/questions/practice-sessions/$_sessionId/records/${record['id']}/self-rating',
          body: {'selfRating': rating});
      if (data is Map) {
        setState(() => _records[_index] = Map<String, dynamic>.from(data));
      }
    } on ApiException catch (e) {
      if (mounted) {
        ScaffoldMessenger.of(context)
            .showSnackBar(SnackBar(content: Text(e.message)));
      }
    } catch (e) {
      if (mounted) {
        ScaffoldMessenger.of(context)
            .showSnackBar(SnackBar(content: Text('提交失败：$e')));
      }
    }
    if (!mounted) return;
    setState(() => _rating = false);
  }

  /// 结束会话：POST /finish → PracticeSessionView
  Future<void> _finish() async {
    setState(() => _finishing = true);
    final api = context.read<AuthState>().api;
    try {
      await api
          .post('/api/v2/questions/practice-sessions/$_sessionId/finish');
      if (mounted) setState(() => _phase = 'finished');
    } on ApiException catch (e) {
      if (mounted) {
        ScaffoldMessenger.of(context)
            .showSnackBar(SnackBar(content: Text(e.message)));
      }
    } catch (e) {
      if (mounted) {
        ScaffoldMessenger.of(context)
            .showSnackBar(SnackBar(content: Text('结束失败：$e')));
      }
    }
    if (!mounted) return;
    setState(() => _finishing = false);
  }

  void _backToIdle() {
    setState(() {
      _phase = 'idle';
      _sessionId = null;
      _records = [];
      _index = 0;
      _error = null;
    });
  }

  int _countByRating(String rating) {
    var n = 0;
    for (final r in _records) {
      if (r['selfRating'] == rating) n++;
    }
    return n;
  }

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      appBar: AppBar(
        title: const Text('刷题', style: TextStyle(fontSize: 17)),
        backgroundColor: Colors.white,
        actions: [
          if (_phase == 'answering')
            TextButton(
              onPressed: _finishing ? null : _finish,
              child: const Text('结束', style: TextStyle(fontSize: 13)),
            ),
          const SizedBox(width: 4),
        ],
      ),
      body: _loading
          ? const Center(child: CircularProgressIndicator())
          : (_error != null && _phase == 'idle')
              ? Center(
                  child: Column(
                    mainAxisSize: MainAxisSize.min,
                    children: [
                      Text(_error!,
                          textAlign: TextAlign.center,
                          style: const TextStyle(color: Colors.red)),
                      const SizedBox(height: 12),
                      TextButton(
                          onPressed: () => setState(() => _error = null),
                          child: const Text('返回')),
                    ],
                  ),
                )
              : _phase == 'idle'
                  ? _buildIdle(context)
                  : _phase == 'answering'
                      ? _buildAnswering(context)
                      : _buildFinished(context),
    );
  }

  Widget _buildIdle(BuildContext context) {
    final primary = Theme.of(context).primaryColor;
    return Center(
      child: Column(
        mainAxisAlignment: MainAxisAlignment.center,
        children: [
          Icon(Icons.quiz_outlined, size: 72, color: primary.withOpacity(0.6)),
          const SizedBox(height: 20),
          const Text(
            '按你的职位方向推荐题库真题\n逐题作答后 AI 批改并给出改进建议',
            textAlign: TextAlign.center,
            style: TextStyle(color: Colors.black54, height: 1.6),
          ),
          const SizedBox(height: 28),
          FilledButton.icon(
            onPressed: _startRecommend,
            style: FilledButton.styleFrom(
              backgroundColor: primary,
              padding:
                  const EdgeInsets.symmetric(horizontal: 32, vertical: 14),
            ),
            icon: const Icon(Icons.play_arrow),
            label: const Text('开始刷题（推荐 10 题）',
                style: TextStyle(fontSize: 15)),
          ),
          const SizedBox(height: 12),
          OutlinedButton.icon(
            onPressed: _startAiGenerate,
            icon: const Icon(Icons.auto_awesome, size: 18),
            label: const Text('AI 针对性生题（扣 1 次额度）'),
          ),
          const SizedBox(height: 12),
          TextButton.icon(
            onPressed: _resumeSession,
            icon: const Icon(Icons.restore, size: 18),
            label: const Text('恢复上次未完成的会话'),
          ),
        ],
      ),
    );
  }

  Widget _buildAnswering(BuildContext context) {
    final record = _records[_index];
    final answered = record['answered'] == true;
    return Column(
      children: [
        LinearProgressIndicator(
          value: (_index + 1) / _records.length,
          backgroundColor: Colors.grey.shade200,
          valueColor: AlwaysStoppedAnimation<Color>(
              Theme.of(context).primaryColor),
        ),
        Expanded(
          child: ListView(
            padding: const EdgeInsets.all(12),
            children: [
              _questionCard(context, record),
              const SizedBox(height: 10),
              if (!answered)
                _answerInput(context)
              else
                _feedbackCard(context, record),
              if (answered) ...[
                const SizedBox(height: 10),
                _selfRatingRow(context, record),
              ],
            ],
          ),
        ),
        _navBar(context, answered),
      ],
    );
  }

  Widget _questionCard(BuildContext context, Map<String, dynamic> record) {
    final type = '${record['type'] ?? ''}';
    final difficulty = '${record['difficulty'] ?? ''}';
    final tags = (record['tags'] as List?) ?? const [];
    final generated = record['generatedQuestion'] != null;
    return Card(
      margin: EdgeInsets.zero,
      child: Padding(
        padding: const EdgeInsets.all(14),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Row(
              children: [
                Text('第 ${_index + 1}/${_records.length} 题',
                    style: TextStyle(
                        fontSize: 12,
                        color: Theme.of(context).primaryColor)),
                const SizedBox(width: 8),
                StatusBadge(
                    label: kQuestionTypeLabels[type] ?? type,
                    color: Colors.indigo),
                const SizedBox(width: 6),
                StatusBadge(
                  label: kDifficultyLabels[difficulty] ?? difficulty,
                  color: difficulty == 'HARD'
                      ? Colors.red
                      : difficulty == 'MEDIUM'
                          ? Colors.orange
                          : Colors.green,
                ),
                const Spacer(),
                if (generated)
                  const Text('AI 题',
                      style:
                          TextStyle(fontSize: 11, color: Colors.deepPurple)),
              ],
            ),
            const SizedBox(height: 10),
            Text('${record['title'] ?? ''}',
                style: const TextStyle(
                    fontSize: 15, fontWeight: FontWeight.w600)),
            const SizedBox(height: 8),
            Text('${record['content'] ?? ''}',
                style:
                    const TextStyle(fontSize: 13.5, height: 1.6)),
            if (tags.isNotEmpty)
              Padding(
                padding: const EdgeInsets.only(top: 8),
                child: Wrap(
                  spacing: 6,
                  runSpacing: 4,
                  children: [
                    for (final t in tags)
                      Chip(
                        label: Text('$t',
                            style: const TextStyle(fontSize: 11)),
                        visualDensity: VisualDensity.compact,
                      ),
                  ],
                ),
              ),
          ],
        ),
      ),
    );
  }

  Widget _answerInput(BuildContext context) {
    return Card(
      margin: EdgeInsets.zero,
      child: Padding(
        padding: const EdgeInsets.all(14),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            const Text('我的作答',
                style: TextStyle(
                    fontSize: 13, fontWeight: FontWeight.w600)),
            const SizedBox(height: 8),
            TextField(
              controller: _answerController,
              maxLines: 8,
              minLines: 4,
              decoration: const InputDecoration(
                hintText: '写下你的思路与答案',
                border: OutlineInputBorder(),
              ),
            ),
            const SizedBox(height: 10),
            SizedBox(
              width: double.infinity,
              child: FilledButton.icon(
                onPressed: _submitting ? null : _submitAnswer,
                style: FilledButton.styleFrom(
                    backgroundColor: Theme.of(context).primaryColor),
                icon: _submitting
                    ? const SizedBox(
                        width: 16,
                        height: 16,
                        child: CircularProgressIndicator(
                            strokeWidth: 2, color: Colors.white))
                    : const Icon(Icons.send, size: 18),
                label: Text(_submitting ? 'AI 批改中…' : '提交作答'),
              ),
            ),
          ],
        ),
      ),
    );
  }

  /// 批改结果卡：我的作答回显 + aiFeedback（score/verdict/亮点/差距/对照/建议）+ 参考答案
  Widget _feedbackCard(BuildContext context, Map<String, dynamic> record) {
    final feedback = record['aiFeedback'];
    final reference = record['referenceAnswer'];
    final userAnswer = '${record['userAnswer'] ?? ''}';
    return Card(
      margin: EdgeInsets.zero,
      child: Padding(
        padding: const EdgeInsets.all(14),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            const Text('我的作答',
                style: TextStyle(
                    fontSize: 13, fontWeight: FontWeight.w600)),
            const SizedBox(height: 6),
            Container(
              width: double.infinity,
              padding: const EdgeInsets.all(10),
              decoration: BoxDecoration(
                color: const Color(0xFFF7F8FC),
                borderRadius: BorderRadius.circular(8),
              ),
              child: Text(userAnswer,
                  style:
                      const TextStyle(fontSize: 13, height: 1.5)),
            ),
            const Divider(height: 22),
            if (feedback is Map)
              ..._feedbackBody(context, feedback)
            else
              const Text('AI 批改暂不可用，作答已保存',
                  style: TextStyle(fontSize: 12.5, color: Colors.black38)),
            if (reference != null && '$reference'.isNotEmpty) ...[
              const Divider(height: 22),
              const Text('参考答案',
                  style: TextStyle(
                      fontSize: 13, fontWeight: FontWeight.w600)),
              const SizedBox(height: 6),
              Text('$reference',
                  style: const TextStyle(fontSize: 13, height: 1.6)),
            ],
          ],
        ),
      ),
    );
  }

  List<Widget> _feedbackBody(BuildContext context, Map feedback) {
    final primary = Theme.of(context).primaryColor;
    final score = feedback['score'];
    return [
      Row(
        children: [
          Text('AI 批改',
              style: TextStyle(
                  fontSize: 13,
                  fontWeight: FontWeight.w600,
                  color: primary)),
          const Spacer(),
          Text(
            score is num ? '${score.toInt()} 分' : '-',
            style: TextStyle(
                fontSize: 18,
                fontWeight: FontWeight.w700,
                color: primary),
          ),
          const SizedBox(width: 8),
          _verdictBadge('${feedback['verdict'] ?? ''}'),
        ],
      ),
      const SizedBox(height: 10),
      JsonBlock(data: feedback),
    ];
  }

  Widget _verdictBadge(String verdict) {
    String label;
    Color color;
    if (verdict == 'GOOD') {
      label = '答得不错';
      color = Colors.green;
    } else if (verdict == 'PARTIAL') {
      label = '部分正确';
      color = Colors.orange;
    } else if (verdict == 'POOR') {
      label = '未达预期';
      color = Colors.red;
    } else {
      return const SizedBox.shrink();
    }
    return StatusBadge(label: label, color: color);
  }

  Widget _selfRatingRow(BuildContext context, Map<String, dynamic> record) {
    final current = '${record['selfRating'] ?? ''}';
    return Card(
      margin: EdgeInsets.zero,
      child: Padding(
        padding: const EdgeInsets.all(14),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            const Text('自评标注',
                style: TextStyle(
                    fontSize: 13, fontWeight: FontWeight.w600)),
            const SizedBox(height: 10),
            Row(
              children: [
                for (final entry in kSelfRatingLabels.entries)
                  Expanded(
                    child: Padding(
                      padding:
                          EdgeInsets.only(right: entry.key == 'FAILED' ? 0 : 8),
                      child: OutlinedButton(
                        onPressed: _rating ? null : () => _rate(entry.key),
                        style: OutlinedButton.styleFrom(
                          backgroundColor: current == entry.key
                              ? (entry.key == 'MASTERED'
                                  ? Colors.green.withOpacity(0.12)
                                  : entry.key == 'FUZZY'
                                      ? Colors.orange.withOpacity(0.12)
                                      : Colors.red.withOpacity(0.12))
                              : null,
                          side: BorderSide(
                            color: current == entry.key
                                ? (entry.key == 'MASTERED'
                                    ? Colors.green
                                    : entry.key == 'FUZZY'
                                        ? Colors.orange
                                        : Colors.red)
                                : Colors.grey.shade300,
                          ),
                        ),
                        child: Text('${entry.value}',
                            style: const TextStyle(fontSize: 13)),
                      ),
                    ),
                  ),
              ],
            ),
            if (current.isNotEmpty)
              Padding(
                padding: const EdgeInsets.only(top: 6),
                child: Text('当前自评：${kSelfRatingLabels[current] ?? current}',
                    style:
                        const TextStyle(fontSize: 12, color: Colors.black45)),
              ),
          ],
        ),
      ),
    );
  }

  /// 底部导航：未作答时"下一题"禁用（强制作答闭环）；最后一题为"完成刷题"
  Widget _navBar(BuildContext context, bool answered) {
    final isLast = _index >= _records.length - 1;
    return Container(
      color: Colors.white,
      padding: const EdgeInsets.fromLTRB(16, 8, 16, 8),
      child: Row(
        children: [
          if (_index > 0)
            TextButton(
              onPressed: () => setState(() {
                _index--;
                _answerController.text =
                    '${_records[_index]['userAnswer'] ?? ''}';
              }),
              child: const Text('上一题'),
            ),
          const Spacer(),
          if (!isLast)
            FilledButton(
              onPressed: answered
                  ? () => setState(() {
                      _index++;
                      _answerController.text = '';
                    })
                  : null,
              style: FilledButton.styleFrom(
                  backgroundColor: Theme.of(context).primaryColor),
              child: const Text('下一题'),
            )
          else
            FilledButton.icon(
              onPressed:
                  answered && !_finishing ? _finish : null,
              style: FilledButton.styleFrom(
                  backgroundColor: Theme.of(context).primaryColor),
              icon: _finishing
                  ? const SizedBox(
                      width: 14,
                      height: 14,
                      child: CircularProgressIndicator(
                          strokeWidth: 2, color: Colors.white))
                  : const Icon(Icons.flag, size: 16),
              label: const Text('完成刷题'),
            ),
        ],
      ),
    );
  }

  Widget _buildFinished(BuildContext context) {
    final total = _records.length;
    var answeredCount = 0;
    for (final r in _records) {
      if (r['answered'] == true) answeredCount++;
    }
    return Center(
      child: Column(
        mainAxisAlignment: MainAxisAlignment.center,
        children: [
          const Icon(Icons.emoji_events_outlined,
              size: 64, color: Colors.amber),
          const SizedBox(height: 16),
          const Text('本轮刷题完成',
              style: TextStyle(fontSize: 18, fontWeight: FontWeight.w600)),
          const SizedBox(height: 16),
          Text('共 $total 题 · 已作答 $answeredCount 题',
              style:
                  const TextStyle(fontSize: 14, color: Colors.black54)),
          const SizedBox(height: 8),
          Text(
            '已掌握 ${_countByRating('MASTERED')} · '
            '模糊 ${_countByRating('FUZZY')} · '
            '未掌握 ${_countByRating('FAILED')}',
            style: const TextStyle(fontSize: 14, color: Colors.black54),
          ),
          const SizedBox(height: 8),
          const Text('错题本与薄弱点分析在 Web 端「复盘」页查看',
              style: TextStyle(fontSize: 12, color: Colors.black38)),
          const SizedBox(height: 24),
          FilledButton(
            onPressed: _backToIdle,
            style: FilledButton.styleFrom(
                backgroundColor: Theme.of(context).primaryColor),
            child: const Text('再来一轮'),
          ),
        ],
      ),
    );
  }
}
```

- [ ] **Step 2: 运行静态分析确认通过**

Run: `npm run mobile:analyze`（cwd: `springcloud-v2`）
Expected: `No issues found!`

- [ ] **Step 3: 手工验证要点（本地后端 question-service 就绪；题库内预置若干 PUBLISHED 题）**

1. 首页进入刷题页 → 空态引导 + 三个入口按钮。
2. 「开始刷题」→ 创建会话进入第 1/10 题，顶部进度条，题卡显示类型/难度/标签中文徽章。
3. 作答框为空点提交 → SnackBar 提示；填写后提交 → 按钮变"AI 批改中…" → 批改卡出现：我的作答回显、评分、verdict 中文徽章、亮点/差距/建议/参考要点（JsonBlock）。
4. 作答后"参考答案"区出现（未作答时不出现——验证后端防泄题）。
5. 自评三按钮：点击"已掌握" → 按钮高亮绿色，"当前自评：已掌握"；再点"模糊"可改。
6. 未作答时"下一题"禁用；提交后可点 → 进入第 2 题；"上一题"回显已提交的作答。
7. AI 生题按钮：题库无题或想针对性练习时点击 → 进入 5 题 AI 题会话（题卡右上标"AI 题"）；配额不足时 SnackBar 展示 402 message。
8. 中途退出页面再进 → 点"恢复上次未完成的会话" → 定位到第一个未作答题，已答题保留作答与批改。
9. 最后一题完成 → "完成刷题" → 统计页（总题数/已答/自评分布）；AppBar「结束」可提前结束。
10. AI 批改降级（无 key）：提交后 SnackBar 展示后端 error，批改卡显示"AI 批改暂不可用，作答已保存"，参考答案仍可见。

- [ ] **Step 4: 提交**

```powershell
git add springcloud-v2/mobile/lib/pages/practice_page.dart; git commit -m "feat(mobile): 刷题精简页与AI批改自评闭环"
```

---

### Task 5: 问 AI 页（精简对话 + 工具调用摘要 + 高危动作确认）

**Files:**

- 新建 `springcloud-v2/mobile/lib/pages/assistant_page.dart`

**Interfaces (Consumes):** **临时合同——以计划④ Produces 为最终合同**（形状见本计划 Consumes 第 3 节）

- `GET /api/v2/ai/assistant/sessions` → `[{id, title, updatedAt}]`
- `POST /api/v2/ai/assistant/sessions` → `{id, title, updatedAt}`
- `GET /api/v2/ai/assistant/sessions/{id}/messages` → `[Message]`；Message = `{id, role, content, toolCalls([{tool,args,summary}]), pendingConfirm({toolCallId,tool,args,message}), createdAt}`
- `POST /api/v2/ai/assistant/sessions/{id}/messages` body `{"requestId","content"}` → 单条助手 Message（Map）或全量消息列表（List，对齐现有 prepare 控制器风格）——**响应形状宽容处理**，两形态均可
- `POST /api/v2/ai/assistant/sessions/{id}/messages/{messageId}/confirm` body `{"requestId"}` → 执行后的助手 Message（响应形态宽容处理与发消息一致）
- 兼容性：`ApiClient._parse` 对包/不包 `ApiResponse` 的响应均已统一解包；字段名漂移统一收敛在 `_normalizeMessage` 一处

- [ ] **Step 1: 新建 `lib/pages/assistant_page.dart`**

```dart
/// 问 AI（全局智能体精简版）：会话列表 + 对话 + 工具调用摘要展开 + 高危动作确认
/// 临时合同：以计划④ Produces 为最终合同（见计划⑥ Consumes 第 3 节）；
/// 计划④落地后若字段名有出入，只需调整 _normalizeMessage 一处解析
import 'package:flutter/material.dart';
import 'package:provider/provider.dart';

import '../core/api.dart';
import '../core/career_ui.dart';
import '../state/app_state.dart';

class AssistantPage extends StatefulWidget {
  const AssistantPage({super.key});

  @override
  State<AssistantPage> createState() => _AssistantPageState();
}

class _AssistantPageState extends State<AssistantPage> {
  List<Map<String, dynamic>> _sessions = [];
  String? _sessionId;
  List<Map<String, dynamic>> _messages = [];
  bool _loadingSessions = true;
  bool _loadingMessages = false;
  bool _sending = false;
  String? _error;
  final TextEditingController _inputController = TextEditingController();
  final ScrollController _scrollController = ScrollController();

  @override
  void initState() {
    super.initState();
    _loadSessions();
  }

  @override
  void dispose() {
    _inputController.dispose();
    _scrollController.dispose();
    super.dispose();
  }

  /// 会话列表：GET /api/v2/ai/assistant/sessions → [{id,title,updatedAt}]
  Future<void> _loadSessions() async {
    setState(() => _loadingSessions = true);
    final api = context.read<AuthState>().api;
    try {
      final data = await api.get('/api/v2/ai/assistant/sessions');
      _sessions = (data as List)
          .map((e) => Map<String, dynamic>.from(e as Map))
          .toList();
      _error = null;
    } on ApiException catch (e) {
      _error = e.message;
    } catch (e) {
      _error = '加载会话失败：$e';
    }
    if (!mounted) return;
    setState(() => _loadingSessions = false);
    if (_sessionId == null && _sessions.isNotEmpty) {
      await _openSession('${_sessions.first['id']}');
    }
  }

  /// 新建会话：POST /api/v2/ai/assistant/sessions → {id,title,updatedAt}
  Future<void> _newSession() async {
    final api = context.read<AuthState>().api;
    try {
      final data = await api.post('/api/v2/ai/assistant/sessions');
      if (data is Map) {
        final session = Map<String, dynamic>.from(data);
        if (mounted) {
          setState(() {
            _sessions.insert(0, session);
            _error = null;
          });
        }
        await _openSession('${session['id']}');
      }
    } on ApiException catch (e) {
      if (mounted) {
        ScaffoldMessenger.of(context)
            .showSnackBar(SnackBar(content: Text(e.message)));
      }
    } catch (e) {
      if (mounted) {
        ScaffoldMessenger.of(context)
            .showSnackBar(SnackBar(content: Text('创建失败：$e')));
      }
    }
    if (!mounted) return;
    _loadSessions();
  }

  /// 历史：GET /sessions/{id}/messages → [Message]
  Future<void> _openSession(String sessionId) async {
    setState(() {
      _sessionId = sessionId;
      _loadingMessages = true;
      _error = null;
    });
    final api = context.read<AuthState>().api;
    try {
      final data = await api
          .get('/api/v2/ai/assistant/sessions/$sessionId/messages');
      if (!mounted) return;
      setState(() {
        _messages = (data as List)
            .map((e) =>
                _normalizeMessage(Map<String, dynamic>.from(e as Map)))
            .toList();
        _loadingMessages = false;
      });
      _scrollToBottom();
    } on ApiException catch (e) {
      if (!mounted) return;
      setState(() {
        _error = e.message;
        _loadingMessages = false;
      });
    } catch (e) {
      if (!mounted) return;
      setState(() {
        _error = '加载消息失败：$e';
        _loadingMessages = false;
      });
    }
  }

  /// 发消息：POST /sessions/{id}/messages {requestId, content}
  /// 响应宽容处理：可能为单条助手消息（Map）或全量消息列表（List，对齐 prepare 模式）
  Future<void> _send() async {
    final text = _inputController.text.trim();
    if (text.isEmpty || _sessionId == null || _sending) return;
    _inputController.clear();
    // 乐观插入用户消息；全量列表响应会覆盖本地
    setState(() {
      _sending = true;
      _messages.add(_normalizeMessage({
        'id': 'local-${DateTime.now().millisecondsSinceEpoch}',
        'role': 'user',
        'content': text,
      }));
    });
    _scrollToBottom();
    final api = context.read<AuthState>().api;
    try {
      final data = await api.post(
          '/api/v2/ai/assistant/sessions/$_sessionId/messages',
          body: {
            'requestId': 'm${DateTime.now().millisecondsSinceEpoch}',
            'content': text,
          });
      if (!mounted) return;
      if (data is List) {
        setState(() {
          _messages = data
              .map((e) =>
                  _normalizeMessage(Map<String, dynamic>.from(e as Map)))
              .toList();
        });
      } else if (data is Map) {
        setState(() {
          _messages
              .add(_normalizeMessage(Map<String, dynamic>.from(data)));
        });
      }
      _scrollToBottom();
    } on ApiException catch (e) {
      if (mounted) {
        ScaffoldMessenger.of(context)
            .showSnackBar(SnackBar(content: Text(e.message)));
      }
    } catch (e) {
      if (mounted) {
        ScaffoldMessenger.of(context)
            .showSnackBar(SnackBar(content: Text('发送失败：$e')));
      }
    }
    if (!mounted) return;
    setState(() => _sending = false);
  }

  /// 高危动作确认：POST /sessions/{id}/messages/{messageId}/confirm {requestId}
  /// 响应宽容处理同 _send；确认后返回执行结果消息（含新的 toolCalls/pendingConfirm）
  Future<void> _confirm(String messageId) async {
    if (_sessionId == null || _sending) return;
    setState(() => _sending = true);
    final api = context.read<AuthState>().api;
    try {
      final data = await api.post(
          '/api/v2/ai/assistant/sessions/$_sessionId/messages/$messageId/confirm',
          body: {
            'requestId': 'm${DateTime.now().millisecondsSinceEpoch}',
          });
      if (!mounted) return;
      if (data is List) {
        setState(() {
          _messages = data
              .map((e) =>
                  _normalizeMessage(Map<String, dynamic>.from(e as Map)))
              .toList();
        });
      } else if (data is Map) {
        setState(() {
          _messages
              .add(_normalizeMessage(Map<String, dynamic>.from(data)));
        });
      }
      _scrollToBottom();
    } on ApiException catch (e) {
      if (mounted) {
        ScaffoldMessenger.of(context)
            .showSnackBar(SnackBar(content: Text(e.message)));
      }
    } catch (e) {
      if (mounted) {
        ScaffoldMessenger.of(context)
            .showSnackBar(SnackBar(content: Text('确认失败：$e')));
      }
    }
    if (!mounted) return;
    setState(() => _sending = false);
  }

  /// 消息宽容归一化：字段缺失/形状变化（计划④合同演进）统一在此适配
  Map<String, dynamic> _normalizeMessage(Map<String, dynamic> m) {
    return {
      'id': '${m['id'] ?? ''}',
      'role': '${m['role'] ?? 'assistant'}',
      'content': '${m['content'] ?? ''}',
      'toolCalls': m['toolCalls'] is List ? m['toolCalls'] : null,
      'pendingConfirm': m['pendingConfirm'] is Map
          ? Map<String, dynamic>.from(m['pendingConfirm'] as Map)
          : null,
    };
  }

  void _scrollToBottom() {
    if (!_scrollController.hasClients) return;
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (_scrollController.hasClients) {
        _scrollController.animateTo(
          _scrollController.position.maxScrollExtent,
          duration: const Duration(milliseconds: 200),
          curve: Curves.easeOut,
        );
      }
    });
  }

  void _openSessionsSheet() {
    showModalBottomSheet<void>(
      context: context,
      builder: (ctx) => SafeArea(
        child: Column(
          mainAxisSize: MainAxisSize.min,
          children: [
            ListTile(
              leading: const Icon(Icons.add),
              title: const Text('新建会话'),
              onTap: () {
                Navigator.pop(ctx);
                _newSession();
              },
            ),
            const Divider(height: 1),
            Flexible(
              child: ListView(
                shrinkWrap: true,
                children: [
                  for (final s in _sessions)
                    ListTile(
                      leading: const Icon(Icons.chat_bubble_outline,
                          size: 20),
                      title: Text('${s['title'] ?? '新会话'}',
                          maxLines: 1,
                          overflow: TextOverflow.ellipsis,
                          style: const TextStyle(fontSize: 13.5)),
                      trailing: _sessionId == '${s['id']}'
                          ? const Icon(Icons.check,
                              size: 18, color: Colors.indigo)
                          : null,
                      onTap: () {
                        Navigator.pop(ctx);
                        _openSession('${s['id']}');
                      },
                    ),
                ],
              ),
            ),
          ],
        ),
      ),
    );
  }

  @override
  Widget build(BuildContext context) {
    final primary = Theme.of(context).primaryColor;
    return Scaffold(
      appBar: AppBar(
        title: const Text('问 AI', style: TextStyle(fontSize: 17)),
        backgroundColor: Colors.white,
        actions: [
          IconButton(
            tooltip: '会话列表',
            icon: const Icon(Icons.history),
            onPressed: _openSessionsSheet,
          ),
          const SizedBox(width: 4),
        ],
      ),
      body: _loadingSessions
          ? const Center(child: CircularProgressIndicator())
          : Column(
              children: [
                Expanded(
                  child: _error != null && _messages.isEmpty
                      ? Center(
                          child: Column(
                            mainAxisSize: MainAxisSize.min,
                            children: [
                              Text(_error!,
                                  textAlign: TextAlign.center,
                                  style: const TextStyle(color: Colors.red)),
                              const SizedBox(height: 12),
                              TextButton(
                                  onPressed: _newSession,
                                  child: const Text('新建会话')),
                            ],
                          ),
                        )
                      : _loadingMessages
                          ? const Center(
                              child: CircularProgressIndicator())
                          : _messages.isEmpty
                              ? Center(
                                  child: Column(
                                    mainAxisSize: MainAxisSize.min,
                                    children: [
                                      Icon(Icons.smart_toy_outlined,
                                          size: 56,
                                          color: primary.withOpacity(0.5)),
                                      const SizedBox(height: 12),
                                      const Text(
                                        '问求职全流程、系统使用问题\nAI 可直接帮你查进度、生成题组、创建模拟面试',
                                        textAlign: TextAlign.center,
                                        style: TextStyle(
                                            color: Colors.black45,
                                            height: 1.6),
                                      ),
                                    ],
                                  ),
                                )
                              : ListView.builder(
                                  controller: _scrollController,
                                  padding: const EdgeInsets.all(12),
                                  itemCount: _messages.length,
                                  itemBuilder: (context, i) =>
                                      _MessageBubble(
                                    message: _messages[i],
                                    sending: _sending,
                                    onConfirm: () => _confirm(
                                        '${_messages[i]['id']}'),
                                  ),
                                ),
                ),
                Container(
                  color: Colors.white,
                  padding:
                      const EdgeInsets.fromLTRB(12, 8, 12, 8),
                  child: Row(
                    children: [
                      Expanded(
                        child: TextField(
                          controller: _inputController,
                          minLines: 1,
                          maxLines: 4,
                          textInputAction: TextInputAction.send,
                          onSubmitted: (_) => _send(),
                          decoration: InputDecoration(
                            hintText: _sessionId == null
                                ? '先在右上角新建会话'
                                : '输入问题…',
                            border: OutlineInputBorder(
                                borderRadius: BorderRadius.circular(24)),
                            isDense: true,
                            contentPadding:
                                const EdgeInsets.symmetric(
                                    horizontal: 16, vertical: 10),
                          ),
                        ),
                      ),
                      const SizedBox(width: 8),
                      _sending
                          ? const SizedBox(
                              width: 24,
                              height: 24,
                              child: CircularProgressIndicator(
                                  strokeWidth: 2))
                          : IconButton(
                              onPressed: _sessionId == null
                                  ? null
                                  : _send,
                              icon: Icon(Icons.send, color: primary),
                            ),
                    ],
                  ),
                ),
              ],
            ),
    );
  }
}

/// 单条消息气泡：user 右侧 / assistant 左侧；工具调用摘要可展开；待确认动作卡片
class _MessageBubble extends StatelessWidget {
  const _MessageBubble({
    required this.message,
    required this.sending,
    required this.onConfirm,
  });

  final Map<String, dynamic> message;
  final bool sending;
  final VoidCallback onConfirm;

  @override
  Widget build(BuildContext context) {
    final isUser = '${message['role']}' == 'user';
    final content = '${message['content'] ?? ''}';
    final toolCalls = message['toolCalls'];
    final pending = message['pendingConfirm'];
    return Align(
      alignment: isUser ? Alignment.centerRight : Alignment.centerLeft,
      child: Container(
        margin: const EdgeInsets.symmetric(vertical: 4),
        padding:
            const EdgeInsets.symmetric(horizontal: 12, vertical: 10),
        constraints: BoxConstraints(
            maxWidth: MediaQuery.of(context).size.width * 0.82),
        decoration: BoxDecoration(
          color: isUser
              ? Theme.of(context).primaryColor.withOpacity(0.12)
              : Colors.white,
          borderRadius: BorderRadius.circular(12),
          border: Border.all(color: Colors.grey.shade200),
        ),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            if (content.isNotEmpty)
              Text(content,
                  style:
                      const TextStyle(fontSize: 13.5, height: 1.5)),
            if (toolCalls is List && toolCalls.isNotEmpty)
              Padding(
                padding: const EdgeInsets.only(top: 6),
                child: Theme(
                  data: Theme.of(context)
                      .copyWith(dividerColor: Colors.transparent),
                  child: ExpansionTile(
                    tilePadding: EdgeInsets.zero,
                    childrenPadding:
                        const EdgeInsets.only(bottom: 4),
                    iconColor: Colors.black38,
                    title: Text(
                        'AI 做了什么（${toolCalls.length} 次工具调用）',
                        style: const TextStyle(
                            fontSize: 12, color: Colors.black45)),
                    children: [
                      for (final call in toolCalls)
                        Padding(
                          padding:
                              const EdgeInsets.only(bottom: 6),
                          child: JsonBlock(data: call),
                        ),
                    ],
                  ),
                ),
              ),
            if (pending is Map)
              Container(
                margin: const EdgeInsets.only(top: 8),
                padding: const EdgeInsets.all(10),
                decoration: BoxDecoration(
                  color: Colors.orange.withOpacity(0.08),
                  borderRadius: BorderRadius.circular(8),
                  border: Border.all(
                      color: Colors.orange.withOpacity(0.4)),
                ),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    const Row(
                      children: [
                        Icon(Icons.warning_amber_rounded,
                            size: 16, color: Colors.orange),
                        SizedBox(width: 4),
                        Text('待确认动作（涉及额度扣减）',
                            style: TextStyle(
                                fontSize: 12.5,
                                fontWeight: FontWeight.w600,
                                color: Colors.orange)),
                      ],
                    ),
                    const SizedBox(height: 6),
                    JsonBlock(data: pending),
                    const SizedBox(height: 8),
                    SizedBox(
                      width: double.infinity,
                      child: FilledButton(
                        onPressed: sending ? null : onConfirm,
                        style: FilledButton.styleFrom(
                            backgroundColor: Colors.orange),
                        child: const Text('确认执行',
                            style: TextStyle(fontSize: 13)),
                      ),
                    ),
                  ],
                ),
              ),
          ],
        ),
      ),
    );
  }
}
```

- [ ] **Step 2: 运行静态分析确认通过**

Run: `npm run mobile:analyze`（cwd: `springcloud-v2`）
Expected: `No issues found!`

- [ ] **Step 3: 手工验证要点（计划④未合入时先验证降级不崩溃；计划④合入后做完整联调）**

1. 计划④未就绪（接口 404）时进入页面：显示错误文案 + 「新建会话」按钮，App 不崩溃。
2. 计划④就绪后：进入页面自动加载会话列表并打开最近会话；历史消息按 user 右/assistant 左气泡渲染。
3. 右上角「会话列表」→ 弹层显示全部会话（当前会话打勾）+ 「新建会话」；新建后自动切入空会话。
4. 输入问题发送 → 用户气泡立即出现（乐观插入）→ 助手回复追加并滚动到底部。
5. 回复含工具调用时气泡内出现「AI 做了什么（N 次工具调用）」折叠项 → 展开显示每个调用的工具名/参数/结果摘要（键名已翻译）。
6. 回复含 pendingConfirm 时显示橙色「待确认动作（涉及额度扣减）」卡片 + 「确认执行」→ 点击后发送中禁用 → 执行结果消息追加展示。
7. 切换其他会话 → 历史消息正确加载，输入框可用。
8. 断网发送 → SnackBar 展示网络错误，输入内容已清空但会话可继续。
9. 接口返回 402/409 → SnackBar 展示后端 message。

- [ ] **Step 4: 提交**

```powershell
git add springcloud-v2/mobile/lib/pages/assistant_page.dart; git commit -m "feat(mobile): 问AI精简对话页与工具调用确认"
```

---

### Task 6: 首页加入 5 个页面入口导航

**Files:**

- 修改 `springcloud-v2/mobile/lib/pages/home_page.dart`

**Interfaces (Consumes):** 纯导航改动，不消费新 API；依赖 Task 1–5 的 5 个页面类（`PipelinePage`/`RoundsPage`/`OffersPage`/`PracticePage`/`AssistantPage`，均可无参构造——轮次页 applicationId 为可选参数）。

- [ ] **Step 1: 修改 `lib/pages/home_page.dart`**

在文件顶部 import 区（现有 `import 'report_page.dart';` 之后）追加：

```dart
import 'assistant_page.dart';
import 'offers_page.dart';
import 'pipeline_page.dart';
import 'practice_page.dart';
import 'rounds_page.dart';
```

将 `InterviewTab` 的 `build` 方法整体替换为（`Column` 外包 `SingleChildScrollView` 防止小屏加入宫格后溢出，其余原样式不变；代码块末尾的顶层 `}` 为 `InterviewTab` 类的闭合括号，替换后类体应完整）：

```dart
  @override
  Widget build(BuildContext context) {
    final user = context.watch<AuthState>().user;
    return Center(
      child: SingleChildScrollView(
        child: Column(
          mainAxisAlignment: MainAxisAlignment.center,
          children: [
            Container(
              padding: const EdgeInsets.all(28),
              decoration: BoxDecoration(
                color: Theme.of(context).primaryColor.withOpacity(0.08),
                shape: BoxShape.circle,
              ),
              child: Icon(Icons.mic_none,
                  size: 72, color: Theme.of(context).primaryColor),
            ),
            const SizedBox(height: 20),
            const Text(
              '开始面试后手机揣进口袋\n面试官说完，AI 流式给出参考回答',
              textAlign: TextAlign.center,
              style: TextStyle(color: Colors.black54, fontSize: 14, height: 1.6),
            ),
            const SizedBox(height: 8),
            Text(
              user == null
                  ? ''
                  : '剩余面试时长 ${user.quotaMinutes} 分钟 · 复盘 ${user.reportCredits} 次',
              style: const TextStyle(color: Colors.black45, fontSize: 12),
            ),
            const SizedBox(height: 24),
            FilledButton.icon(
              onPressed: () => _start(context),
              style: FilledButton.styleFrom(
                backgroundColor: Theme.of(context).primaryColor,
                padding:
                    const EdgeInsets.symmetric(horizontal: 36, vertical: 14),
              ),
              icon: const Icon(Icons.play_arrow),
              label: const Text('开始实时面试', style: TextStyle(fontSize: 16)),
            ),
            const SizedBox(height: 28),
            const _CareerEntryGrid(),
            const SizedBox(height: 24),
          ],
        ),
      ),
    );
  }
}
```

在 `InterviewTab` 类结束之后、`// ---------------- 历史记录 ----------------` 注释之前追加：

```dart
/// 求职管道工具入口（计划⑥五个精简页）
class _CareerEntryGrid extends StatelessWidget {
  const _CareerEntryGrid({super.key});

  static const List<Map<String, Object>> _entries = [
    {'icon': Icons.view_kanban_outlined, 'label': '求职管道', 'route': 'pipeline'},
    {'icon': Icons.event_note_outlined, 'label': '轮次日程', 'route': 'rounds'},
    {'icon': Icons.card_giftcard_outlined, 'label': 'Offer', 'route': 'offers'},
    {'icon': Icons.quiz_outlined, 'label': '刷题', 'route': 'practice'},
    {'icon': Icons.smart_toy_outlined, 'label': '问 AI', 'route': 'assistant'},
  ];

  void _open(BuildContext context, String route) {
    switch (route) {
      case 'pipeline':
        Navigator.of(context)
            .push(MaterialPageRoute(builder: (_) => const PipelinePage()));
        break;
      case 'rounds':
        Navigator.of(context)
            .push(MaterialPageRoute(builder: (_) => const RoundsPage()));
        break;
      case 'offers':
        Navigator.of(context)
            .push(MaterialPageRoute(builder: (_) => const OffersPage()));
        break;
      case 'practice':
        Navigator.of(context)
            .push(MaterialPageRoute(builder: (_) => const PracticePage()));
        break;
      case 'assistant':
        Navigator.of(context)
            .push(MaterialPageRoute(builder: (_) => const AssistantPage()));
        break;
    }
  }

  @override
  Widget build(BuildContext context) {
    return Padding(
      padding: const EdgeInsets.symmetric(horizontal: 24),
      child: Wrap(
        spacing: 12,
        runSpacing: 12,
        alignment: WrapAlignment.center,
        children: [
          for (final e in _entries)
            InkWell(
              onTap: () => _open(context, '${e['route']}'),
              borderRadius: BorderRadius.circular(12),
              child: Container(
                width: 96,
                padding: const EdgeInsets.symmetric(vertical: 14),
                decoration: BoxDecoration(
                  color: Colors.white,
                  borderRadius: BorderRadius.circular(12),
                  border: Border.all(color: Colors.grey.shade200),
                ),
                child: Column(
                  children: [
                    Icon(e['icon'] as IconData,
                        size: 28, color: Theme.of(context).primaryColor),
                    const SizedBox(height: 6),
                    Text('${e['label']}',
                        style: const TextStyle(fontSize: 12)),
                  ],
                ),
              ),
            ),
        ],
      ),
    );
  }
}
```

- [ ] **Step 2: 运行静态分析确认通过**

Run: `npm run mobile:analyze`（cwd: `springcloud-v2`）
Expected: `No issues found!`（全工程零告警，含前 5 个 Task 的文件）

- [ ] **Step 3: 手工验证要点**

1. 首页面试 Tab：大按钮下方出现 5 个入口卡片（求职管道/轮次日程/Offer/刷题/问 AI），小屏可滚动不溢出。
2. 依次点击 5 个入口 → 均正确跳转对应页面；系统返回键/返回手势可回到首页，IndexedStack 其余 Tab 状态保持。
3. 历史记录 Tab 与知识库 Tab 原有功能不受影响（回归：面试历史列表、知识库上传/删除）。
4. 「面试」Tab 开始实时面试流程不受影响（配额 precheck → LivePage）。
5. 轮次日程从宫格进入时（无 applicationId）自动选中第一个申请；从管道页进入时保持 Task 1 行为。

- [ ] **Step 4: 提交**

```powershell
git add springcloud-v2/mobile/lib/pages/home_page.dart; git commit -m "feat(mobile): 首页新增求职管道五个入口导航"
```

---

## 最终验证（全部 Task 完成后）

- [ ] `npm run mobile:analyze`（cwd: `springcloud-v2`）零 error / 零 warning / 零 info。
- [ ] `git log --oneline -6` 确认 6 个中文提交齐全（每 Task 一个）。
- [ ] 本地联调全链路回归（网关 8080 + career-service 8089 + question-service 8090 + ai-service）：
  1. 首页宫格 → 管道页：申请列表/状态徽章/只读详情/流转 → 轮次页（带入申请）→ 生成提纲。
  2. Offer 页聚合展示 → 勾选 2 个 → AI 对比弹层。
  3. 刷题页：推荐会话 → 作答 → 批改 → 自评 → 完成；AI 生题与恢复会话各验证一次。
  4. 问 AI 页：新建会话 → 发消息 → 工具摘要展开 → （若计划④含确认流）确认执行。
- [ ] 计划④未合入时：问 AI 页降级显示错误文案 + 新建会话按钮，全 App 无崩溃。
- [ ] `pubspec.yaml` 与 `pubspec.lock` 无变更（`git diff springcloud-v2/mobile/pubspec.yaml springcloud-v2/mobile/pubspec.lock` 为空）。

## Produces（本计划交付物）

### 1. 新增/修改文件清单

| 文件 | 类型 | 说明 |
|---|---|---|
| `springcloud-v2/mobile/lib/core/career_ui.dart` | 新增 | 共享件：`parseInstant`/`instantText`（ISO/epoch 宽容时间）、`StatusBadge`、`nameMapOf`（id→名称映射）、申请/轮次/Offer/自评/题型/难度中文标签映射与配色、`JsonBlock`（AI JSON 宽容渲染） |
| `springcloud-v2/mobile/lib/pages/pipeline_page.dart` | 新增 | 管道列表页：申请列表 + 状态徽章 + 只读详情 sheet + 合法状态流转（含 `kApplicationTransitions` 流转表）+ 轮次入口 |
| `springcloud-v2/mobile/lib/pages/rounds_page.dart` | 新增 | 轮次日程页：申请下拉（带默认值）+ 轮次列表 + briefing 宽容渲染 + 生成/重新生成提纲 |
| `springcloud-v2/mobile/lib/pages/offers_page.dart` | 新增 | Offer 列表页：按申请聚合展示 + 多选（≥2）+ AI 对比结果弹层 |
| `springcloud-v2/mobile/lib/pages/practice_page.dart` | 新增 | 刷题页：推荐/AI 生题/恢复会话 → 逐题作答 → 批改卡（score/verdict/JsonBlock）→ 自评三按钮 → 完成统计 |
| `springcloud-v2/mobile/lib/pages/assistant_page.dart` | 新增 | 问 AI 页：会话列表弹层 + 消息气泡 + 工具调用折叠摘要 + pendingConfirm 确认按钮；`_normalizeMessage` 为合同适配单点 |
| `springcloud-v2/mobile/lib/pages/home_page.dart` | 修改 | `InterviewTab` 包 `SingleChildScrollView` 防溢出 + 追加 `_CareerEntryGrid` 五入口 |

不修改：`lib/core/api.dart`、`lib/core/config.dart`、`lib/state/app_state.dart`、`lib/core/interview_ws.dart`、`pubspec.yaml`（**零新增依赖**）、main.dart（路由不变）。

### 2. 路由导航方式

- 延续现有命令式导航：`Navigator.of(context).push(MaterialPageRoute(builder: (_) => XxxPage()))`，无命名路由、无路由表。
- 入口集中在首页 `InterviewTab` 的 `_CareerEntryGrid`（面试 Tab 宫格 5 项）。
- 跨页带参仅一处：管道页 → 轮次页 `RoundsPage(applicationId: ..., applicationTitle: ...)`（可选参数，首页宫格入口无参进入时自动选第一个申请）。
- 页面级临时跳转：Offer 对比结果、申请只读详情用 `showModalBottomSheet`；流转确认用 `showDialog`。

### 3. 依赖 API 合同清单（Consumes 汇总，即"以谁为准"）

- **career**（计划①合同第 4 节 + Task 10/11/12 View record，最终合同）：applications/companies/positions 列表、`PATCH /applications/{id}`（状态流转）、`GET /applications/{id}/rounds`、`POST /rounds/{roundId}/briefing?applicationId=`、`GET /applications/{id}/offers`、`POST /offers/compare`。
- **question**（计划③合同第 4/6 节，最终合同）：`POST /practice-sessions`、`POST /ai-generate`、`GET /practice-sessions[?status=]`、`GET /practice-sessions/{id}`、`POST .../answers`、`POST .../records/{rid}/self-rating`、`POST .../finish`；`PracticeRecordView`/`AiFeedback` JSON 形状见 Consumes 2。
- **assistant**（**临时合同，以计划④ Produces 为最终合同**）：sessions 列表/创建、messages 拉取/发送、`/messages/{messageId}/confirm` 确认端点；Message 含 `toolCalls` 与 `pendingConfirm`。计划④落地时若端点或字段名调整，只需同步修改 `assistant_page.dart` 的 `_normalizeMessage` 与三个请求路径常量。

### 4. 对其他计划的期望/回执

- 计划④请尽量贴近 Consumes 第 3 节形状（沿用 `/api/v2/ai/assistant/sessions` + `/messages` 模式）；响应无论包不包 `ApiResponse`、单条还是全量列表，本计划页面均已兼容。
- 计划⑤（Web）可复用本计划的流转表/状态标签语义，但 UI 各自实现；Mobile 端流转仅展示合法目标，校验以后端 409 为准。
