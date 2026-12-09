/// 原生录音桥（Android 前台服务，Kotlin 侧 AudioRecord 采集）：
/// 16kHz / 单声道 / PCM16，100ms 一帧，经 EventChannel 推到 Dart 层
import 'dart:async';
import 'dart:typed_data';

import 'package:flutter/services.dart';

class Recorder {
  static const _method = MethodChannel('interview.recorder');
  static const _events = EventChannel('interview.recorder.events');

  Recorder({this.onPcm, this.onError});

  final void Function(Uint8List pcm)? onPcm;
  final void Function(String message)? onError;

  StreamSubscription? _sub;

  /// 返回错误信息；null = 启动成功
  Future<String?> start() async {
    try {
      await _method.invokeMethod('start');
    } on PlatformException catch (e) {
      return e.message ?? '启动录音失败';
    } on MissingPluginException {
      return '当前平台不支持原生录音';
    }
    _sub = _events.receiveBroadcastStream().listen((data) {
      if (data is Uint8List) {
        onPcm?.call(data);
      } else if (data is ByteBuffer) {
        onPcm?.call(data.asUint8List());
      } else if (data is Map && data['event'] == 'error') {
        onError?.call('${data['message']}');
      }
    }, onError: (Object e) => onError?.call('录音流错误：$e'));
    return null;
  }

  Future<void> stop() async {
    _sub?.cancel();
    _sub = null;
    try {
      await _method.invokeMethod('stop');
    } catch (_) {
      // 服务可能已自行停止
    }
  }
}
