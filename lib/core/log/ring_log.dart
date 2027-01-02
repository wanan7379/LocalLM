import 'package:flutter/foundation.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../config/app_config.dart';

enum LogLevel { debug, info, warn, error }

@immutable
class RingLogEntry {
  const RingLogEntry({
    required this.time,
    required this.level,
    required this.message,
  });

  final DateTime time;
  final LogLevel level;
  final String message;
}

/// 本地环形日志，容量与服务端 `/v1/logs` 一致（200 条）。
/// 界面上的「链路日志」= 本地请求记录 + 服务端记录，方便判断问题出在哪跳。
class RingLog extends ChangeNotifier {
  RingLog({this.capacity = AppConfig.logCapacity});

  final int capacity;
  final List<RingLogEntry> _entries = <RingLogEntry>[];

  List<RingLogEntry> get entries => List<RingLogEntry>.unmodifiable(_entries);

  void add(LogLevel level, String message) {
    _entries.insert(
      0,
      RingLogEntry(time: DateTime.now(), level: level, message: message),
    );
    if (_entries.length > capacity) {
      _entries.removeRange(capacity, _entries.length);
    }
    notifyListeners();
  }

  void clear() {
    _entries.clear();
    notifyListeners();
  }
}

final Provider<RingLog> ringLogProvider = Provider<RingLog>((ref) {
  final RingLog log = RingLog();
  ref.onDispose(log.dispose);
  return log;
});
