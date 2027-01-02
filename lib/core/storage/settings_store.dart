import 'package:flutter/foundation.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../config/app_config.dart';

/// 连接相关的用户设置。后续参数、语音、训练设置都往这里加字段。
@immutable
class AppSettings {
  const AppSettings({
    this.baseUrl = AppConfig.defaultBaseUrl,
    this.apiKey = '',
  });

  final String baseUrl;
  final String apiKey;

  AppSettings copyWith({String? baseUrl, String? apiKey}) {
    return AppSettings(
      baseUrl: baseUrl ?? this.baseUrl,
      apiKey: apiKey ?? this.apiKey,
    );
  }
}

/// 设置落盘。键名带模块前缀，避免与后续参数键冲突。
class SettingsStore {
  SettingsStore(this._prefs);

  static const String _kBaseUrl = 'conn.baseUrl';
  static const String _kApiKey = 'conn.apiKey';

  final SharedPreferences _prefs;

  static Future<SettingsStore> open() async {
    return SettingsStore(await SharedPreferences.getInstance());
  }

  AppSettings read() {
    return AppSettings(
      baseUrl: _prefs.getString(_kBaseUrl) ?? AppConfig.defaultBaseUrl,
      apiKey: _prefs.getString(_kApiKey) ?? '',
    );
  }

  Future<void> save(AppSettings settings) async {
    await _prefs.setString(_kBaseUrl, settings.baseUrl);
    await _prefs.setString(_kApiKey, settings.apiKey);
  }
}
