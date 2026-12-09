/// 知识库：列表 / 上传（md/txt/pdf/docx）/ 删除 / 重建索引
import 'package:file_picker/file_picker.dart';
import 'package:flutter/material.dart';
import 'package:intl/intl.dart';
import 'package:provider/provider.dart';

import '../core/api.dart';
import '../state/app_state.dart';

class KbTab extends StatefulWidget {
  const KbTab({super.key});

  @override
  State<KbTab> createState() => _KbTabState();
}

class _KbTabState extends State<KbTab> {
  List<Map<String, dynamic>> _docs = [];
  bool _loading = true;
  bool _uploading = false;
  String? _error;

  @override
  void initState() {
    super.initState();
    _load();
  }

  Future<void> _load() async {
    setState(() => _loading = true);
    final api = context.read<AuthState>().api;
    try {
      final data = await api.get('/api/v2/knowledge/documents');
      _docs = (data as List)
          .map((e) => _normalizeDoc(Map<String, dynamic>.from(e as Map)))
          .toList();
      _error = null;
    } on ApiException catch (e) {
      _error = e.message;
    } catch (e) {
      _error = '加载失败：$e';
    }
    if (!mounted) return;
    setState(() => _loading = false);
  }

  /// 新版后端为 camelCase，补一份页面使用的字段
  static Map<String, dynamic> _normalizeDoc(Map<String, dynamic> d) {
    d['filename'] = d['filename'] ?? d['name'] ?? '';
    d['size_bytes'] = d['size_bytes'] ?? d['sizeBytes'] ?? 0;
    d['chunk_count'] = d['chunk_count'] ?? d['chunkCount'] ?? 0;
    d['created_at'] = d['created_at'] ?? d['createdAt'];
    d['status'] = '${d['status'] ?? ''}'.toLowerCase();
    return d;
  }

  static DateTime _createdAt(Map<String, dynamic> d) {
    final v = d['created_at'];
    if (v is num) {
      return DateTime.fromMillisecondsSinceEpoch(v.toInt() * 1000);
    }
    if (v is String) {
      final t = DateTime.tryParse(v);
      if (t != null) return t.toLocal();
    }
    return DateTime.fromMillisecondsSinceEpoch(0);
  }

  Future<void> _upload() async {
    final picked = await FilePicker.platform.pickFiles(
      type: FileType.custom,
      allowedExtensions: const ['md', 'txt', 'pdf', 'docx'],
    );
    final path = picked?.files.single.path;
    if (path == null || !mounted) return;
    setState(() => _uploading = true);
    final api = context.read<AuthState>().api;
    try {
      await api.upload('/api/v2/knowledge/documents', path);
      if (mounted) {
        ScaffoldMessenger.of(context).showSnackBar(
            const SnackBar(content: Text('上传成功，已建立索引')));
      }
    } on ApiException catch (e) {
      if (mounted) {
        ScaffoldMessenger.of(context)
            .showSnackBar(SnackBar(content: Text(e.message)));
      }
    } catch (e) {
      if (mounted) {
        ScaffoldMessenger.of(context)
            .showSnackBar(SnackBar(content: Text('上传失败：$e')));
      }
    }
    if (!mounted) return;
    setState(() => _uploading = false);
    _load();
  }

  Future<void> _delete(Map<String, dynamic> doc) async {
    final ok = await showDialog<bool>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: const Text('删除文档？'),
        content: Text('「${doc['filename']}」及其向量索引将被删除。'),
        actions: [
          TextButton(
              onPressed: () => Navigator.pop(ctx, false),
              child: const Text('取消')),
          FilledButton(
              onPressed: () => Navigator.pop(ctx, true),
              child: const Text('删除')),
        ],
      ),
    );
    if (ok != true || !mounted) return;
    final api = context.read<AuthState>().api;
    try {
      await api.delete('/api/v2/knowledge/documents/${doc['id']}');
    } on ApiException catch (e) {
      if (mounted) {
        ScaffoldMessenger.of(context)
            .showSnackBar(SnackBar(content: Text(e.message)));
      }
    }
    _load();
  }

  Future<void> _reindex() async {
    final api = context.read<AuthState>().api;
    ScaffoldMessenger.of(context)
        .showSnackBar(const SnackBar(content: Text('正在重建索引…')));
    try {
      await api.post('/api/v2/knowledge/reindex');
      if (mounted) {
        ScaffoldMessenger.of(context)
            .showSnackBar(const SnackBar(content: Text('重建完成')));
      }
    } on ApiException catch (e) {
      if (mounted) {
        ScaffoldMessenger.of(context)
            .showSnackBar(SnackBar(content: Text(e.message)));
      }
    }
    _load();
  }

  @override
  Widget build(BuildContext context) {
    final primary = Theme.of(context).primaryColor;
    return Scaffold(
      appBar: AppBar(
        title: const Text('知识库', style: TextStyle(fontSize: 17)),
        backgroundColor: Colors.white,
        actions: [
          IconButton(
            tooltip: '重建索引（更换向量模型后使用）',
            onPressed: _docs.isEmpty ? null : _reindex,
            icon: const Icon(Icons.build_outlined),
          ),
          const SizedBox(width: 8),
        ],
      ),
      floatingActionButton: FloatingActionButton.extended(
        onPressed: _uploading ? null : _upload,
        backgroundColor: primary,
        icon: _uploading
            ? const SizedBox(
                width: 16,
                height: 16,
                child: CircularProgressIndicator(
                    strokeWidth: 2, color: Colors.white))
            : const Icon(Icons.upload_file, color: Colors.white),
        label: Text(_uploading ? '处理中…' : '上传文档',
            style: const TextStyle(color: Colors.white)),
      ),
      body: _loading
          ? const Center(child: CircularProgressIndicator())
          : _error != null
              ? Center(
                  child: Column(
                    mainAxisSize: MainAxisSize.min,
                    children: [
                      Text(_error!, style: const TextStyle(color: Colors.red)),
                      TextButton(onPressed: _load, child: const Text('重试')),
                    ],
                  ),
                )
              : _docs.isEmpty
                  ? const Center(
                      child: Text(
                          '还没有知识库文档\n上传你的简历、项目资料、面经，AI 回答与评分会更贴合你',
                          textAlign: TextAlign.center,
                          style: TextStyle(color: Colors.black45, height: 1.6)))
                  : ListView.separated(
                      padding: const EdgeInsets.fromLTRB(12, 12, 12, 80),
                      itemCount: _docs.length,
                      separatorBuilder: (_, __) => const SizedBox(height: 8),
                      itemBuilder: (context, i) {
                        final d = _docs[i];
                        final status = '${d['status'] ?? ''}';
                        final sizeKb =
                            (((d['size_bytes'] as num?) ?? 0) / 1024).round();
                        final createdAt = _createdAt(d);
                        return Card(
                          margin: EdgeInsets.zero,
                          child: ListTile(
                            leading: const Icon(Icons.description_outlined),
                            title: Text('${d['filename'] ?? ''}',
                                maxLines: 1,
                                overflow: TextOverflow.ellipsis,
                                style: const TextStyle(fontSize: 14)),
                            subtitle: Text(
                              '$sizeKb KB · ${(d['chunk_count'] ?? 0)} 段 · '
                              '${DateFormat('MM-dd HH:mm').format(createdAt)}'
                              '${status == 'failed' && d['error'] != null ? '\n${d['error']}' : ''}',
                              style: const TextStyle(fontSize: 11.5),
                            ),
                            isThreeLine: status == 'failed',
                            trailing: _statusChip(status),
                            onLongPress: () => _delete(d),
                          ),
                        );
                      },
                    ),
    );
  }

  Widget _statusChip(String status) {
    String text;
    Color color;
    if (status == 'ready') {
      text = '已就绪';
      color = Colors.green;
    } else if (status == 'processing') {
      text = '处理中';
      color = Colors.orange;
    } else {
      text = '失败';
      color = Colors.red;
    }
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 3),
      decoration: BoxDecoration(
        color: color.withOpacity(0.1),
        borderRadius: BorderRadius.circular(999),
      ),
      child: Text(text,
          style: TextStyle(fontSize: 11, color: color)),
    );
  }
}
