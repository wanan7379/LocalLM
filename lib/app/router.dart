import 'package:flutter/material.dart';
import 'package:go_router/go_router.dart';

import '../features/chat/presentation/chat_page.dart';
import '../features/logs/presentation/logs_page.dart';
import '../features/models/presentation/models_page.dart';
import '../features/server/presentation/server_page.dart';
import '../features/settings/presentation/settings_page.dart';
import '../features/train/presentation/train_page.dart';
import 'theme/dimens.dart';

/// 外壳：窄屏底部导航，宽屏左侧 rail。宽度阈值见 UI 规范 3.1 节。
class AppShell extends StatelessWidget {
  const AppShell({super.key, required this.shell});

  final StatefulNavigationShell shell;

  static const List<(IconData, IconData, String)> _destinations =
      <(IconData, IconData, String)>[
    (Icons.chat_bubble_outline, Icons.chat_bubble, '对话'),
    (Icons.memory_outlined, Icons.memory, '模型'),
    (Icons.dns_outlined, Icons.dns, '服务'),
    (Icons.settings_outlined, Icons.settings, '设置'),
  ];

  void _select(int index) {
    shell.goBranch(index, initialLocation: index == shell.currentIndex);
  }

  @override
  Widget build(BuildContext context) {
    return LayoutBuilder(
      builder: (BuildContext context, BoxConstraints constraints) {
        final bool wide = constraints.maxWidth >= LocalLmSize.railBreakpoint;
        if (!wide) {
          return Scaffold(
            body: shell,
            bottomNavigationBar: NavigationBar(
              selectedIndex: shell.currentIndex,
              onDestinationSelected: _select,
              destinations: <Widget>[
                for (final (IconData icon, IconData selected, String label)
                    in _destinations)
                  NavigationDestination(
                    icon: Icon(icon),
                    selectedIcon: Icon(selected),
                    label: label,
                  ),
              ],
            ),
          );
        }
        return Scaffold(
          body: Row(
            children: <Widget>[
              NavigationRail(
                selectedIndex: shell.currentIndex,
                onDestinationSelected: _select,
                labelType: NavigationRailLabelType.all,
                destinations: <NavigationRailDestination>[
                  for (final (IconData icon, IconData selected, String label)
                      in _destinations)
                    NavigationRailDestination(
                      icon: Icon(icon),
                      selectedIcon: Icon(selected),
                      label: Text(label),
                    ),
                ],
              ),
              const VerticalDivider(width: 1),
              Expanded(child: shell),
            ],
          ),
        );
      },
    );
  }
}

final GlobalKey<NavigatorState> _rootNavigatorKey =
    GlobalKey<NavigatorState>(debugLabel: 'root');

/// 路由表。四个主页面共用底部导航 / rail 的分支状态。
final GoRouter appRouter = GoRouter(
  navigatorKey: _rootNavigatorKey,
  initialLocation: '/chat',
  routes: <RouteBase>[
    StatefulShellRoute.indexedStack(
      builder: (
        BuildContext context,
        GoRouterState state,
        StatefulNavigationShell navigationShell,
      ) {
        return AppShell(shell: navigationShell);
      },
      branches: <StatefulShellBranch>[
        StatefulShellBranch(
          routes: <RouteBase>[
            GoRoute(
              path: '/chat',
              builder: (BuildContext context, GoRouterState state) =>
                  const ChatPage(),
            ),
          ],
        ),
        StatefulShellBranch(
          routes: <RouteBase>[
            GoRoute(
              path: '/models',
              builder: (BuildContext context, GoRouterState state) =>
                  const ModelsPage(),
            ),
          ],
        ),
        StatefulShellBranch(
          routes: <RouteBase>[
            GoRoute(
              path: '/server',
              builder: (BuildContext context, GoRouterState state) =>
                  const ServerPage(),
            ),
          ],
        ),
        StatefulShellBranch(
          routes: <RouteBase>[
            GoRoute(
              path: '/settings',
              builder: (BuildContext context, GoRouterState state) =>
                  const SettingsPage(),
            ),
          ],
        ),
      ],
    ),
    // 训练与日志是二级页：从设置或服务页进入，不占导航位。
    GoRoute(
      path: '/train',
      parentNavigatorKey: _rootNavigatorKey,
      builder: (BuildContext context, GoRouterState state) => const TrainPage(),
    ),
    GoRoute(
      path: '/logs',
      parentNavigatorKey: _rootNavigatorKey,
      builder: (BuildContext context, GoRouterState state) => const LogsPage(),
    ),
  ],
);
