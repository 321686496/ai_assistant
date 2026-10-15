/// 全局配置：服务端地址（构建时可用 --dart-define 覆盖）
class ApiConfig {
  /// 开发环境：Android 模拟器访问宿主机用 10.0.2.2；真机改为局域网 IP
  /// 生产构建：flutter build apk --dart-define=API_BASE=https://your.domain
  static const baseUrl = String.fromEnvironment(
    'API_BASE',
    defaultValue: 'http://10.0.2.2:8100',
  );

  static String apiUrl(String path) => '$baseUrl$path';

  static String wsUrl(String token) =>
      '${baseUrl.replaceFirst(RegExp('^http'), 'ws')}/ws/interview?token=$token';
}
