import 'package:flutter/foundation.dart';

import '../../../core/config/app_config.dart';

enum WebSearchMode {
  /// 先搜一次再回答。
  pre,

  /// 边思考边补检索。
  think,
}

/// 对话参数。默认值、取值范围与 `main` 的「对话参数设置页」一致，
/// 字段含义见 `docs/接口设计-api-design-principles.md` 4.4 节。
@immutable
class ChatParams {
  const ChatParams({
    this.temperature = 0.7,
    this.maxTokens = AppConfig.defaultMaxTokens,
    this.topP = 0.95,
    this.topK = 40,
    this.minP = 0.05,
    this.repeatPenalty = 1.1,
    this.seed,
    this.enableThinking = true,
    this.webSearch = false,
    this.webSearchMode = WebSearchMode.pre,
    this.webSearchRounds = 2,
    this.webSearchResults = 3,
  });

  final double temperature;
  final int maxTokens;
  final double topP;
  final int topK;
  final double minP;
  final double repeatPenalty;
  final int? seed;
  final bool enableThinking;
  final bool webSearch;
  final WebSearchMode webSearchMode;
  final int webSearchRounds;
  final int webSearchResults;

  ChatParams copyWith({
    double? temperature,
    int? maxTokens,
    double? topP,
    int? topK,
    double? minP,
    double? repeatPenalty,
    int? seed,
    bool? enableThinking,
    bool? webSearch,
    WebSearchMode? webSearchMode,
    int? webSearchRounds,
    int? webSearchResults,
  }) {
    return ChatParams(
      temperature: temperature ?? this.temperature,
      maxTokens: maxTokens ?? this.maxTokens,
      topP: topP ?? this.topP,
      topK: topK ?? this.topK,
      minP: minP ?? this.minP,
      repeatPenalty: repeatPenalty ?? this.repeatPenalty,
      seed: seed ?? this.seed,
      enableThinking: enableThinking ?? this.enableThinking,
      webSearch: webSearch ?? this.webSearch,
      webSearchMode: webSearchMode ?? this.webSearchMode,
      webSearchRounds: webSearchRounds ?? this.webSearchRounds,
      webSearchResults: webSearchResults ?? this.webSearchResults,
    );
  }

  /// 组装请求体。越界值在这里收回合法区间，避免上游 400。
  Map<String, dynamic> toJson({String model = 'local', bool stream = true}) {
    return <String, dynamic>{
      'model': model,
      'stream': stream,
      'temperature': temperature.clamp(0.0, 2.0),
      'max_tokens': maxTokens.clamp(1, 32768),
      'top_p': topP.clamp(0.0, 1.0),
      'top_k': topK.clamp(1, 200),
      'min_p': minP.clamp(0.0, 1.0),
      'repeat_penalty': repeatPenalty.clamp(1.0, 2.0),
      if (seed != null) 'seed': seed,
      'chat_template_kwargs': <String, dynamic>{
        'enable_thinking': enableThinking,
      },
      'reasoning_format': enableThinking ? 'deepseek' : 'none',
      if (webSearch) ...<String, dynamic>{
        'web_search': true,
        'web_search_mode': webSearchMode.name,
        'web_search_rounds': webSearchRounds.clamp(1, 5),
        'web_search_results': webSearchResults.clamp(1, 8),
      },
    };
  }
}
