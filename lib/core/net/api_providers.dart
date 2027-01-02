import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../log/ring_log.dart';
import '../storage/settings_store.dart';
import 'api_client.dart';
import 'api_types.dart';

/// 设置落盘入口。
final FutureProvider<SettingsStore> settingsStoreProvider =
    FutureProvider<SettingsStore>((Ref ref) {
  return SettingsStore.open();
});

/// 连接设置（BaseURL / API Key）。保存后 [apiProvider] 自动重建，
/// 依赖它的模型列表、日志页跟着刷新。
class AppSettingsNotifier extends AsyncNotifier<AppSettings> {
  @override
  Future<AppSettings> build() async {
    final SettingsStore store = await ref.watch(settingsStoreProvider.future);
    return store.read();
  }

  Future<void> save(AppSettings next) async {
    final SettingsStore store = await ref.read(settingsStoreProvider.future);
    await store.save(next);
    state = AsyncData<AppSettings>(next);
  }
}

final AsyncNotifierProvider<AppSettingsNotifier, AppSettings>
    appSettingsProvider =
    AsyncNotifierProvider<AppSettingsNotifier, AppSettings>(
  AppSettingsNotifier.new,
);

final Provider<LocalLmApi> apiProvider = Provider<LocalLmApi>((Ref ref) {
  final AppSettings settings =
      ref.watch(appSettingsProvider).valueOrNull ?? const AppSettings();
  return LocalLmApi(
    baseUrl: settings.baseUrl,
    apiKey: settings.apiKey,
    log: ref.watch(ringLogProvider),
  );
});

/// 运行中的模型列表。刷新用 `ref.invalidate(modelsProvider)`。
final FutureProvider<List<ModelInfo>> modelsProvider =
    FutureProvider<List<ModelInfo>>((Ref ref) {
  return ref.watch(apiProvider).fetchModels();
});

/// 服务端最近若干条链路日志。
final FutureProvider<List<RequestLogEntry>> serverLogsProvider =
    FutureProvider<List<RequestLogEntry>>((Ref ref) {
  return ref.watch(apiProvider).fetchLogs();
});
