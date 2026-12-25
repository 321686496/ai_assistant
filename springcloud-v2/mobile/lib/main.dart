import 'package:flutter/material.dart';
import 'package:provider/provider.dart';

import 'pages/home_page.dart';
import 'pages/login_page.dart';
import 'state/app_state.dart';

void main() {
  WidgetsFlutterBinding.ensureInitialized();
  runApp(const AiInterviewApp());
}

class AiInterviewApp extends StatelessWidget {
  const AiInterviewApp({super.key});

  @override
  Widget build(BuildContext context) {
    return ChangeNotifierProvider(
      create: (_) => AuthState()..load(),
      child: MaterialApp(
        title: 'AI 面试助手',
        theme: ThemeData(
          // EPIC 风格：深墨绿主色 + 米灰纸感底色 + 荧光黄绿强调
          primarySwatch: const MaterialColor(0xFF173A1E, {
            50: Color(0xFFEAF0E5),
            100: Color(0xFFC8D9BE),
            200: Color(0xFFA3BE96),
            300: Color(0xFF7EA16F),
            400: Color(0xFF5A854B),
            500: Color(0xFF3A6B30),
            600: Color(0xFF29522A),
            700: Color(0xFF1E4320),
            800: Color(0xFF173A1E),
            900: Color(0xFF081106),
          }),
          scaffoldBackgroundColor: const Color(0xFFEAEAE5),
        ),
        home: const RootGate(),
      ),
    );
  }
}

/// 根路由：按登录态切换 登录页 / 主页
class RootGate extends StatelessWidget {
  const RootGate({super.key});

  @override
  Widget build(BuildContext context) {
    final auth = context.watch<AuthState>();
    if (!auth.ready) {
      return const Scaffold(body: Center(child: CircularProgressIndicator()));
    }
    return auth.token == null ? const LoginPage() : const HomePage();
  }
}
