/// REST 客户端：统一携带 JWT；错误统一转 ApiException（402=付费墙）
import 'dart:async';
import 'dart:convert';
import 'dart:io';

import 'package:http/http.dart' as http;

import 'config.dart';

class ApiException implements Exception {
  ApiException(this.status, this.message);

  final int status;
  final String message;

  bool get isQuota => status == 402;

  @override
  String toString() => message;
}

class ApiClient {
  ApiClient(this.token);

  final String? token;

  Map<String, String> get _headers => {
        if (token != null) 'Authorization': 'Bearer $token',
      };

  Future<dynamic> get(String path) => _send('GET', path);

  Future<dynamic> delete(String path) => _send('DELETE', path);

  Future<dynamic> post(String path, {Map<String, dynamic>? body}) =>
      _send('POST', path, body: body);

  Future<dynamic> patch(String path, {Map<String, dynamic>? body}) =>
      _send('PATCH', path, body: body);

  Future<dynamic> _send(String method, String path,
      {Map<String, dynamic>? body}) async {
    final req = http.Request(method, Uri.parse(ApiConfig.apiUrl(path)));
    req.headers.addAll(_headers);
    if (body != null) {
      req.headers['Content-Type'] = 'application/json';
      req.body = jsonEncode(body);
    }
    try {
      final res = await req.send().timeout(const Duration(seconds: 30));
      final text = await res.stream.bytesToString();
      return _parse(res.statusCode, text);
    } on SocketException {
      throw ApiException(0, '网络连接失败，请检查网络');
    } on TimeoutException {
      throw ApiException(0, '请求超时（上限 30 秒），请检查网络后重试');
    } on http.ClientException {
      throw ApiException(0, '网络请求失败，请稍后重试');
    }
  }

  /// 知识库上传：multipart 字段名固定为 file
  Future<dynamic> upload(String path, String filePath) async {
    final req =
        http.MultipartRequest('POST', Uri.parse(ApiConfig.apiUrl(path)));
    req.headers.addAll(_headers);
    req.files.add(await http.MultipartFile.fromPath('file', filePath));
    try {
      final res = await req.send().timeout(const Duration(seconds: 120));
      final text = await res.stream.bytesToString();
      return _parse(res.statusCode, text);
    } on SocketException {
      throw ApiException(0, '网络连接失败，请检查网络');
    } on TimeoutException {
      throw ApiException(0, '上传超时（上限 120 秒），请检查网络后重试');
    }
  }

  dynamic _parse(int status, String text) {
    dynamic data;
    if (text.isNotEmpty) {
      try {
        data = jsonDecode(text);
      } catch (_) {
        data = text;
      }
    }
    if (status >= 400) {
      var msg = '请求失败（HTTP $status）';
      if (data is Map && data['detail'] != null) msg = '${data['detail']}';
      throw ApiException(status, msg);
    }
    return data;
  }
}
