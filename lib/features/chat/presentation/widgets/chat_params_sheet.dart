import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../../app/theme/dimens.dart';
import '../../../../app/theme/typography.dart';
import '../../domain/chat_params.dart';
import '../chat_controller.dart';

Future<void> showChatParamsSheet(BuildContext context) {
  return showModalBottomSheet<void>(
    context: context,
    isScrollControlled: true,
    showDragHandle: true,
    builder: (BuildContext context) => const ChatParamsSheet(),
  );
}

/// 对话参数面板：改完立刻落盘，下一轮生效。
class ChatParamsSheet extends ConsumerWidget {
  const ChatParamsSheet({super.key});

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final AsyncValue<ChatParams> paramsAsync = ref.watch(chatParamsProvider);
    final ThemeData theme = Theme.of(context);
    return Padding(
      padding: EdgeInsets.only(
        left: LocalLmSpace.xl,
        right: LocalLmSpace.xl,
        bottom: MediaQuery.of(context).viewInsets.bottom + LocalLmSpace.xl,
      ),
      child: paramsAsync.when(
        loading: () => const SizedBox(
          height: 120,
          child: Center(child: CircularProgressIndicator()),
        ),
        error: (Object error, StackTrace _) => Text('读取参数失败：$error'),
        data: (ChatParams params) {
          void apply(ChatParams next) {
            ref.read(chatParamsProvider.notifier).apply(next);
          }

          return SingleChildScrollView(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              mainAxisSize: MainAxisSize.min,
              children: <Widget>[
                Row(
                  children: <Widget>[
                    Text('对话参数', style: theme.textTheme.titleMedium),
                    const Spacer(),
                    TextButton(
                      onPressed: () => apply(const ChatParams()),
                      child: const Text('恢复默认'),
                    ),
                  ],
                ),
                const SizedBox(height: LocalLmSpace.sm),
                _SliderRow(
                  label: 'temperature',
                  value: params.temperature,
                  min: 0,
                  max: 2,
                  divisions: 40,
                  display: params.temperature.toStringAsFixed(2),
                  onChanged: (double value) =>
                      apply(params.copyWith(temperature: value)),
                ),
                _SliderRow(
                  label: 'max_tokens',
                  value: params.maxTokens.toDouble(),
                  min: 128,
                  max: 4096,
                  divisions: 31,
                  display: '${params.maxTokens}',
                  onChanged: (double value) =>
                      apply(params.copyWith(maxTokens: value.round())),
                ),
                _SliderRow(
                  label: 'top_p',
                  value: params.topP,
                  min: 0,
                  max: 1,
                  divisions: 20,
                  display: params.topP.toStringAsFixed(2),
                  onChanged: (double value) =>
                      apply(params.copyWith(topP: value)),
                ),
                _SliderRow(
                  label: 'top_k',
                  value: params.topK.toDouble(),
                  min: 1,
                  max: 100,
                  divisions: 99,
                  display: '${params.topK}',
                  onChanged: (double value) =>
                      apply(params.copyWith(topK: value.round())),
                ),
                _SliderRow(
                  label: 'repeat_penalty',
                  value: params.repeatPenalty,
                  min: 1,
                  max: 2,
                  divisions: 20,
                  display: params.repeatPenalty.toStringAsFixed(2),
                  onChanged: (double value) =>
                      apply(params.copyWith(repeatPenalty: value)),
                ),
                const Divider(height: LocalLmSpace.xl),
                SwitchListTile(
                  contentPadding: EdgeInsets.zero,
                  title: const Text('思考链路'),
                  subtitle: const Text('关掉后发 reasoning_format=none，模型直接作答'),
                  value: params.enableThinking,
                  onChanged: (bool value) =>
                      apply(params.copyWith(enableThinking: value)),
                ),
                SwitchListTile(
                  contentPadding: EdgeInsets.zero,
                  title: const Text('思考时联网补充'),
                  subtitle: const Text('由网关先搜资料再让模型带着资料回答'),
                  value: params.webSearch,
                  onChanged: (bool value) =>
                      apply(params.copyWith(webSearch: value)),
                ),
                if (params.webSearch) ...<Widget>[
                  const SizedBox(height: LocalLmSpace.sm),
                  Wrap(
                    spacing: LocalLmSpace.sm,
                    children: <Widget>[
                      ChoiceChip(
                        label: const Text('先搜一次'),
                        selected: params.webSearchMode == WebSearchMode.pre,
                        onSelected: (bool _) => apply(
                          params.copyWith(webSearchMode: WebSearchMode.pre),
                        ),
                      ),
                      ChoiceChip(
                        label: const Text('边想边搜'),
                        selected: params.webSearchMode == WebSearchMode.think,
                        onSelected: (bool _) => apply(
                          params.copyWith(webSearchMode: WebSearchMode.think),
                        ),
                      ),
                    ],
                  ),
                  if (params.webSearchMode == WebSearchMode.think) ...<Widget>[
                    _SliderRow(
                      label: 'web_search_rounds',
                      value: params.webSearchRounds.toDouble(),
                      min: 1,
                      max: 5,
                      divisions: 4,
                      display: '${params.webSearchRounds}',
                      onChanged: (double value) => apply(
                          params.copyWith(webSearchRounds: value.round())),
                    ),
                    _SliderRow(
                      label: 'web_search_results',
                      value: params.webSearchResults.toDouble(),
                      min: 1,
                      max: 8,
                      divisions: 7,
                      display: '${params.webSearchResults}',
                      onChanged: (double value) => apply(
                        params.copyWith(webSearchResults: value.round()),
                      ),
                    ),
                  ],
                ],
                const SizedBox(height: LocalLmSpace.md),
              ],
            ),
          );
        },
      ),
    );
  }
}

class _SliderRow extends StatelessWidget {
  const _SliderRow({
    required this.label,
    required this.value,
    required this.min,
    required this.max,
    required this.divisions,
    required this.display,
    required this.onChanged,
  });

  final String label;
  final double value;
  final double min;
  final double max;
  final int divisions;
  final String display;
  final ValueChanged<double> onChanged;

  @override
  Widget build(BuildContext context) {
    final ThemeData theme = Theme.of(context);
    final double safe = value.clamp(min, max);
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: <Widget>[
        Row(
          children: <Widget>[
            Text(
              label,
              style: LocalLmType.mono(
                color: theme.colorScheme.onSurfaceVariant,
              ),
            ),
            const Spacer(),
            Text(
              display,
              style: LocalLmType.mono(color: theme.colorScheme.onSurface),
            ),
          ],
        ),
        Slider(
          value: safe,
          min: min,
          max: max,
          divisions: divisions,
          onChanged: onChanged,
        ),
      ],
    );
  }
}
