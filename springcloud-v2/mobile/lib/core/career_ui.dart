/// 计划六各精简页共用：时间解析/格式化、状态徽章、AI JSON 宽容渲染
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

/// 申请状态中文标签（值域见计划一合同第 4 节）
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
