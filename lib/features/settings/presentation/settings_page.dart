import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';

import '../../../app/theme/colors.dart';
import '../../../app/theme/dimens.dart';
import '../../../app/theme/typography.dart';
import '../../../core/config/app_config.dart';
import '../../../core/net/api_client.dart';
import '../../../core/net/api_error.dart';
import '../../../core/net/api_providers.dart';
import '../../../core/net/api_types.dart';
import '../../../core/platform/capabilities.dart';
import '../../../core/storage/settings_store.dart';

/// 设置页。P1 只做「连接」与「本机信息」，对话参数在对话页的参数面板里。
class SettingsPage extends ConsumerStatefulWidget {
  const SettingsPage({super.key});

  @override
  ConsumerState<SettingsPage> createState() => _SettingsPageState();
}

enum _ProbeState { idle, running, ok, fail }

class _SettingsPageState extends ConsumerState<SettingsPage> {
  final TextEditingController _baseUrl = TextEditingController();
  final TextEditingController _apiKey = TextEditingController();

  bool _hydrated = false;
  bool _obscureKey = true;
  bool _saving = false;
  _ProbeState _probe = _ProbeState.idle;
  String _probeMessage = '';
  List<String> _probeModels = const <String>[];

  @override
  void dispose() {
    _baseUrl.dispose();
    _apiKey.dispose();
    super.dispose();
  }

  Future<void> _testConnection() async {
    setState(() {
      _probe = _ProbeState.running;
      _probeMessage = '';
      _probeModels = const <String>[];
    });
    final LocalLmApi api = LocalLmApi(
      baseUrl: _baseUrl.text,
      apiKey: _apiKey.text.trim(),
    );
    try {
      final List<ModelInfo> models = await api.fetchModels();
      if (!mounted) {
        return;
      }
      setState(() {
        _probe = _ProbeState.ok;
        _probeModels = models.map((ModelInfo model) => model.id).toList();
        _probeMessage =
            models.isEmpty ? '连上了，但还没有实例在跑' : '连接成功 · ${models.length} 个模型在跑';
      });
    } on ApiException catch (error) {
      if (!mounted) {
        return;
      }
      setState(() {
        _probe = _ProbeState.fail;
        _probeMessage = error.friendly;
      });
    }
  }

  Future<void> _save() async {
    setState(() => _saving = true);
    final String rawUrl = _baseUrl.text.trim();
    final AppSettings next = AppSettings(
      baseUrl: LocalLmApi.normalizeBaseUrl(rawUrl),
      apiKey: _apiKey.text.trim(),
    );
    await ref.read(appSettingsProvider.notifier).save(next);
    ref.invalidate(modelsProvider);
    if (!mounted) {
      return;
    }
    _baseUrl.text = next.baseUrl;
    setState(() => _saving = false);
    ScaffoldMessenger.of(context).showSnackBar(
      const SnackBar(content: Text('已保存，模型列表与请求地址已切换')),
    );
  }

  @override
  Widget build(BuildContext context) {
    final ThemeData theme = Theme.of(context);
    final AsyncValue<AppSettings> settingsAsync =
        ref.watch(appSettingsProvider);
    if (!_hydrated && settingsAsync.hasValue) {
      _baseUrl.text = settingsAsync.requireValue.baseUrl;
      _apiKey.text = settingsAsync.requireValue.apiKey;
      _hydrated = true;
    }

    return Scaffold(
      appBar: AppBar(title: const Text('设置')),
      body: settingsAsync.when(
        loading: () => const Center(child: CircularProgressIndicator()),
        error: (Object error, StackTrace _) => Center(
          child: Text('读取设置失败：$error'),
        ),
        data: (AppSettings _) => ListView(
          padding: const EdgeInsets.all(LocalLmSpace.xl),
          children: <Widget>[
            _Section(
              title: '连接',
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: <Widget>[
                  TextField(
                    controller: _baseUrl,
                    decoration: const InputDecoration(
                      labelText: '服务地址',
                      hintText: 'http://192.168.1.23:8080/v1',
                      helperText: '粘 /v1/chat/completions 也认，保存时会截到根地址',
                      border: OutlineInputBorder(),
                    ),
                    keyboardType: TextInputType.url,
                    autocorrect: false,
                  ),
                  const SizedBox(height: LocalLmSpace.md),
                  TextField(
                    controller: _apiKey,
                    obscureText: _obscureKey,
                    decoration: InputDecoration(
                      labelText: 'API Key（可选）',
                      hintText: 'sk-...',
                      helperText: '服务端开了鉴权才需要；只连自己机器可以留空',
                      border: const OutlineInputBorder(),
                      suffixIcon: IconButton(
                        tooltip: _obscureKey ? '显示' : '隐藏',
                        icon: Icon(
                          _obscureKey
                              ? Icons.visibility_outlined
                              : Icons.visibility_off_outlined,
                        ),
                        onPressed: () =>
                            setState(() => _obscureKey = !_obscureKey),
                      ),
                    ),
                    autocorrect: false,
                  ),
                  const SizedBox(height: LocalLmSpace.lg),
                  Row(
                    children: <Widget>[
                      FilledButton.icon(
                        onPressed: _probe == _ProbeState.running
                            ? null
                            : _testConnection,
                        icon: _probe == _ProbeState.running
                            ? const SizedBox(
                                width: 16,
                                height: 16,
                                child:
                                    CircularProgressIndicator(strokeWidth: 2),
                              )
                            : const Icon(Icons.wifi_tethering),
                        label: const Text('测试连接'),
                      ),
                      const SizedBox(width: LocalLmSpace.md),
                      OutlinedButton(
                        onPressed: _saving ? null : _save,
                        child: Text(_saving ? '保存中…' : '保存'),
                      ),
                      const Spacer(),
                      TextButton(
                        onPressed: () {
                          _baseUrl.text = AppConfig.defaultBaseUrl;
                          _apiKey.text = '';
                        },
                        child: const Text('恢复默认'),
                      ),
                    ],
                  ),
                  if (_probe != _ProbeState.idle) ...<Widget>[
                    const SizedBox(height: LocalLmSpace.md),
                    _ProbeBanner(
                      state: _probe,
                      message: _probeMessage,
                      models: _probeModels,
                    ),
                  ],
                ],
              ),
            ),
            const SizedBox(height: LocalLmSpace.xl),
            _Section(
              title: '诊断',
              child: Column(
                children: <Widget>[
                  ListTile(
                    contentPadding: EdgeInsets.zero,
                    leading: const Icon(Icons.receipt_long_outlined),
                    title: const Text('链路日志'),
                    subtitle: const Text('本机请求记录 + 服务端 /v1/logs'),
                    trailing: const Icon(Icons.chevron_right),
                    onTap: () => context.push('/logs'),
                  ),
                ],
              ),
            ),
            const SizedBox(height: LocalLmSpace.xl),
            _Section(
              title: '本机',
              child: Column(
                children: <Widget>[
                  _MetaRow(
                      label: '平台',
                      value: PlatformCapabilities.current().platform),
                  const _MetaRow(label: '版本', value: AppConfig.version),
                  _MetaRow(
                    label: '能力',
                    value: PlatformCapabilities.current().localInference
                        ? '本地推理 + 客户端'
                        : '仅客户端',
                  ),
                  const SizedBox(height: LocalLmSpace.sm),
                  Align(
                    alignment: Alignment.centerLeft,
                    child: Text(
                      PlatformCapabilities.current().localInference
                          ? '本机可以起实例与网关；模型页看到的是本机实例。'
                          : '当前端只做客户端，模型页看到的是被连机器上的实例。',
                      style: theme.textTheme.bodySmall?.copyWith(
                        color: theme.colorScheme.onSurfaceVariant,
                      ),
                    ),
                  ),
                ],
              ),
            ),
          ],
        ),
      ),
    );
  }
}

class _Section extends StatelessWidget {
  const _Section({required this.title, required this.child});

  final String title;
  final Widget child;

  @override
  Widget build(BuildContext context) {
    final ThemeData theme = Theme.of(context);
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: <Widget>[
        Text(
          title,
          style: theme.textTheme.labelMedium?.copyWith(
            color: theme.colorScheme.onSurfaceVariant,
          ),
        ),
        const SizedBox(height: LocalLmSpace.sm),
        Container(
          width: double.infinity,
          padding: const EdgeInsets.all(LocalLmSpace.lg),
          decoration: BoxDecoration(
            color: theme.colorScheme.surfaceContainer,
            borderRadius: BorderRadius.circular(LocalLmRadius.md),
            border: Border.all(color: theme.colorScheme.outline),
          ),
          child: child,
        ),
      ],
    );
  }
}

class _MetaRow extends StatelessWidget {
  const _MetaRow({required this.label, required this.value});

  final String label;
  final String value;

  @override
  Widget build(BuildContext context) {
    final ThemeData theme = Theme.of(context);
    return Padding(
      padding: const EdgeInsets.symmetric(vertical: LocalLmSpace.xs),
      child: Row(
        children: <Widget>[
          SizedBox(
            width: 72,
            child: Text(
              label,
              style: theme.textTheme.bodySmall?.copyWith(
                color: theme.colorScheme.onSurfaceVariant,
              ),
            ),
          ),
          Expanded(
            child: Text(
              value,
              style: LocalLmType.mono(color: theme.colorScheme.onSurface),
            ),
          ),
        ],
      ),
    );
  }
}

class _ProbeBanner extends StatelessWidget {
  const _ProbeBanner({
    required this.state,
    required this.message,
    required this.models,
  });

  final _ProbeState state;
  final String message;
  final List<String> models;

  @override
  Widget build(BuildContext context) {
    final ThemeData theme = Theme.of(context);
    final StatusColors status =
        theme.extension<StatusColors>() ?? StatusColors.dark;
    final Color color = switch (state) {
      _ProbeState.ok => status.success,
      _ProbeState.fail => status.danger,
      _ => theme.colorScheme.onSurfaceVariant,
    };
    return Container(
      width: double.infinity,
      padding: const EdgeInsets.all(LocalLmSpace.md),
      decoration: BoxDecoration(
        color: color.withOpacity(0.12),
        border: Border.all(color: color.withOpacity(0.4)),
        borderRadius: BorderRadius.circular(LocalLmRadius.sm),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: <Widget>[
          Text(
            message,
            style: theme.textTheme.bodyMedium?.copyWith(color: color),
          ),
          if (models.isNotEmpty) ...<Widget>[
            const SizedBox(height: LocalLmSpace.xs),
            Text(
              models.join(' · '),
              style:
                  LocalLmType.mono(color: theme.colorScheme.onSurfaceVariant),
            ),
          ],
        ],
      ),
    );
  }
}
