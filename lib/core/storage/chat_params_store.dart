import 'package:shared_preferences/shared_preferences.dart';

import '../../features/chat/domain/chat_params.dart';

/// 对话参数落盘。键名带 `chat.` 前缀，与后续训练/语音设置分开。
class ChatParamsStore {
  ChatParamsStore(this._prefs);

  static const String _kTemperature = 'chat.temperature';
  static const String _kMaxTokens = 'chat.maxTokens';
  static const String _kTopP = 'chat.topP';
  static const String _kTopK = 'chat.topK';
  static const String _kMinP = 'chat.minP';
  static const String _kRepeatPenalty = 'chat.repeatPenalty';
  static const String _kSeed = 'chat.seed';
  static const String _kThinking = 'chat.thinking';
  static const String _kWebSearch = 'chat.webSearch';
  static const String _kSearchMode = 'chat.searchMode';
  static const String _kSearchRounds = 'chat.searchRounds';
  static const String _kSearchResults = 'chat.searchResults';

  final SharedPreferences _prefs;

  static Future<ChatParamsStore> open() async {
    return ChatParamsStore(await SharedPreferences.getInstance());
  }

  ChatParams read() {
    const ChatParams defaults = ChatParams();
    return ChatParams(
      temperature: _prefs.getDouble(_kTemperature) ?? defaults.temperature,
      maxTokens: _prefs.getInt(_kMaxTokens) ?? defaults.maxTokens,
      topP: _prefs.getDouble(_kTopP) ?? defaults.topP,
      topK: _prefs.getInt(_kTopK) ?? defaults.topK,
      minP: _prefs.getDouble(_kMinP) ?? defaults.minP,
      repeatPenalty:
          _prefs.getDouble(_kRepeatPenalty) ?? defaults.repeatPenalty,
      seed: _prefs.getInt(_kSeed),
      enableThinking: _prefs.getBool(_kThinking) ?? defaults.enableThinking,
      webSearch: _prefs.getBool(_kWebSearch) ?? defaults.webSearch,
      webSearchMode: _prefs.getString(_kSearchMode) == WebSearchMode.think.name
          ? WebSearchMode.think
          : WebSearchMode.pre,
      webSearchRounds:
          _prefs.getInt(_kSearchRounds) ?? defaults.webSearchRounds,
      webSearchResults:
          _prefs.getInt(_kSearchResults) ?? defaults.webSearchResults,
    );
  }

  Future<void> save(ChatParams params) async {
    await _prefs.setDouble(_kTemperature, params.temperature);
    await _prefs.setInt(_kMaxTokens, params.maxTokens);
    await _prefs.setDouble(_kTopP, params.topP);
    await _prefs.setInt(_kTopK, params.topK);
    await _prefs.setDouble(_kMinP, params.minP);
    await _prefs.setDouble(_kRepeatPenalty, params.repeatPenalty);
    if (params.seed == null) {
      await _prefs.remove(_kSeed);
    } else {
      await _prefs.setInt(_kSeed, params.seed!);
    }
    await _prefs.setBool(_kThinking, params.enableThinking);
    await _prefs.setBool(_kWebSearch, params.webSearch);
    await _prefs.setString(_kSearchMode, params.webSearchMode.name);
    await _prefs.setInt(_kSearchRounds, params.webSearchRounds);
    await _prefs.setInt(_kSearchResults, params.webSearchResults);
  }
}
