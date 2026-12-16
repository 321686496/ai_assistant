/// 轮次日程页占位实现：仅保证计划六 Task 1 可编译与导航闭环
/// 本文件由 Task 2 整体替换为正式页面（申请下拉 + 轮次列表 + AI 前情提要）
import 'package:flutter/material.dart';

class RoundsPage extends StatefulWidget {
  const RoundsPage({super.key, this.applicationId, this.applicationTitle});

  /// 从管道页带入则默认选中该申请；从首页宫格进入为 null
  final String? applicationId;
  final String? applicationTitle;

  @override
  State<RoundsPage> createState() => _RoundsPageState();
}

class _RoundsPageState extends State<RoundsPage> {
  @override
  Widget build(BuildContext context) {
    return Scaffold(
      appBar: AppBar(
        title: Text(widget.applicationTitle ?? '轮次日程',
            style: const TextStyle(fontSize: 17)),
        backgroundColor: Colors.white,
      ),
      body: const Center(
        child: Text('轮次日程页待实现', style: TextStyle(color: Colors.black45)),
      ),
    );
  }
}
