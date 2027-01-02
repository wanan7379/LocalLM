import 'package:dio/dio.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../core/net/api_error.dart';
import '../../../core/net/api_providers.dart';
import '../../../core/net/sse.dart';
import '../../../core/storage/chat_params_store.dart';
import '../data/session_store.dart';
import '../domain/chat_chunk.dart';
import '../domain/chat_message.dart';
import '../domain/chat_params.dart';
import '../domain/chat_session.dart';
import '../domain/think_splitter.dart';
import 'chat_state.dart';

final FutureProvider<SessionStore> sessionStoreProvider =
    FutureProvider<SessionStore>((Ref ref) {
  return SessionStore.open();
});

final FutureProvider<ChatParamsStore> chatParamsStoreProvider =
    FutureProvider<ChatParamsStore>((Ref ref) {
  return ChatParamsStore.open();
});

/// 对话参数，改完立刻落盘。
class ChatParamsNotifier extends AsyncNotifier<ChatParams> {
  @override
  Future<ChatParams> build() async {
    final ChatParamsStore store =
        await ref.watch(chatParamsStoreProvider.future);
    return store.read();
  }

  Future<void> apply(ChatParams next) async {
    state = AsyncData<ChatParams>(next);
    final ChatParamsStore store =
        await ref.read(chatParamsStoreProvider.future);
    await store.save(next);
  }
}

final AsyncNotifierProvider<ChatParamsNotifier, ChatParams> chatParamsProvider =
    AsyncNotifierProvider<ChatParamsNotifier, ChatParams>(
  ChatParamsNotifier.new,
);

/// 当前选择的模型；`local` 表示让网关自己路由到第一个实例。
final StateProvider<String> selectedModelProvider =
    StateProvider<String>((Ref ref) => 'local');

/// 对话主控制器：会话管理 + 流式收发。
class ChatController extends AsyncNotifier<ChatState> {
  CancelToken? _cancel;
  bool _stopped = false;

  @override
  Future<ChatState> build() async {
    final SessionStore store = await ref.watch(sessionStoreProvider.future);
    final List<ChatSession> loaded = await store.load();
    final List<ChatSession> ordered = <ChatSession>[...loaded]..sort(
        (ChatSession a, ChatSession b) => b.updatedAt.compareTo(a.updatedAt),
      );
    if (ordered.isEmpty) {
      final ChatSession fresh = _newSession();
      return ChatState(
        sessions: <ChatSession>[fresh],
        currentId: fresh.id,
        streaming: false,
      );
    }
    return ChatState(
      sessions: ordered,
      currentId: ordered.first.id,
      streaming: false,
    );
  }

  Future<void> send(String raw) async {
    final ChatState? current = state.valueOrNull;
    final String text = raw.trim();
    if (current == null || current.streaming || text.isEmpty) {
      return;
    }

    final ChatSession session = current.current;
    final ChatMessage user = ChatMessage(role: ChatRole.user, content: text);
    final List<ChatMessage> history = <ChatMessage>[
      ...session.messages,
      user,
    ];
    final List<ChatMessage> withPlaceholder = <ChatMessage>[
      ...history,
      const ChatMessage(
          role: ChatRole.assistant, content: '', isStreaming: true),
    ];
    state = AsyncData<ChatState>(
      current.copyWith(
        sessions: _replace(
          current.sessions,
          session.copyWith(
            title: session.messages.isEmpty
                ? ChatSession.titleFrom(text)
                : session.title,
            messages: withPlaceholder,
            updatedAt: DateTime.now(),
          ),
        ),
        streaming: true,
        clearNotice: true,
      ),
    );

    final ChatParams params =
        ref.read(chatParamsProvider).valueOrNull ?? const ChatParams();
    final String model = ref.read(selectedModelProvider);
    final Map<String, dynamic> body = params.toJson(model: model)
      ..['messages'] = history
          .where((ChatMessage message) => message.content.trim().isNotEmpty)
          .map((ChatMessage message) => message.toWire())
          .toList(growable: false);

    _stopped = false;
    _cancel = CancelToken();
    final ThinkSplitter splitter = ThinkSplitter(
      onText: (String delta) => _patchLast(textDelta: delta),
      onReasoning: (String delta) => _patchLast(reasonDelta: delta),
    );

    try {
      final Stream<SseEvent> stream =
          ref.read(apiProvider).streamChat(body: body, cancelToken: _cancel);
      await for (final SseEvent event in stream) {
        if (event.isDone) {
          break;
        }
        final ChatChunk? chunk = ChatChunk.fromEvent(event);
        if (chunk == null) {
          continue;
        }
        if (chunk.reasoning.isNotEmpty) {
          _patchLast(reasonDelta: chunk.reasoning);
        }
        if (chunk.content.isNotEmpty) {
          splitter.feed(chunk.content);
        }
        if (chunk.finishReason != null) {
          break;
        }
      }
      splitter.flush();
      _patchLast(streaming: false);
      if (_stopped) {
        _setNotice('已停止生成');
      }
    } on ApiException catch (error) {
      splitter.flush();
      _patchLast(streaming: false);
      _setNotice(_stopped ? '已停止生成' : error.friendly);
    } finally {
      _cancel = null;
      await _persist();
    }
  }

  /// 取消当前生成；已收到的内容保留。
  void stop() {
    _stopped = true;
    _cancel?.cancel();
  }

  /// 去掉最后一轮助手消息并重发上一条用户消息。
  Future<void> retry() async {
    final ChatState? current = state.valueOrNull;
    if (current == null || current.streaming) {
      return;
    }
    final ChatSession session = current.current;
    final List<ChatMessage> messages = <ChatMessage>[...session.messages];
    while (messages.isNotEmpty && messages.last.role == ChatRole.assistant) {
      messages.removeLast();
    }
    if (messages.isEmpty || messages.last.role != ChatRole.user) {
      return;
    }
    final String text = messages.removeLast().content;
    state = AsyncData<ChatState>(
      current.copyWith(
        sessions: _replace(
          current.sessions,
          session.copyWith(messages: messages, updatedAt: DateTime.now()),
        ),
        clearNotice: true,
      ),
    );
    await send(text);
  }

  Future<void> newSession() async {
    final ChatState? current = state.valueOrNull;
    if (current == null) {
      return;
    }
    if (current.streaming) {
      stop();
    }
    final ChatSession fresh = _newSession();
    state = AsyncData<ChatState>(
      current.copyWith(
        sessions: <ChatSession>[fresh, ...current.sessions],
        currentId: fresh.id,
        streaming: false,
        clearNotice: true,
      ),
    );
    await _persist();
  }

  void select(String id) {
    final ChatState? current = state.valueOrNull;
    if (current == null || current.streaming || current.currentId == id) {
      return;
    }
    state = AsyncData<ChatState>(
      current.copyWith(currentId: id, clearNotice: true),
    );
  }

  Future<void> deleteSession(String id) async {
    final ChatState? current = state.valueOrNull;
    if (current == null) {
      return;
    }
    if (current.streaming) {
      stop();
    }
    final List<ChatSession> left = current.sessions
        .where((ChatSession session) => session.id != id)
        .toList(growable: false);
    if (left.isEmpty) {
      final ChatSession fresh = _newSession();
      state = AsyncData<ChatState>(
        current.copyWith(
          sessions: <ChatSession>[fresh],
          currentId: fresh.id,
          streaming: false,
        ),
      );
    } else {
      final bool removedCurrent = current.currentId == id;
      state = AsyncData<ChatState>(
        current.copyWith(
          sessions: left,
          currentId: removedCurrent ? left.first.id : current.currentId,
          streaming: false,
        ),
      );
    }
    await _persist();
  }

  void _patchLast({
    String textDelta = '',
    String reasonDelta = '',
    bool? streaming,
  }) {
    final ChatState? current = state.valueOrNull;
    if (current == null) {
      return;
    }
    final ChatSession session = current.current;
    if (session.messages.isEmpty) {
      return;
    }
    final List<ChatMessage> messages = <ChatMessage>[...session.messages];
    final ChatMessage last = messages.last;
    if (textDelta.isEmpty && reasonDelta.isEmpty && streaming == null) {
      return;
    }
    messages[messages.length - 1] = last.copyWith(
      content: last.content + textDelta,
      reasoning: last.reasoning + reasonDelta,
      isStreaming: streaming ?? last.isStreaming,
    );
    state = AsyncData<ChatState>(
      current.copyWith(
        sessions: _replace(
          current.sessions,
          session.copyWith(messages: messages, updatedAt: DateTime.now()),
        ),
      ),
    );
  }

  /// 关闭输入区上方的提示条。
  void clearNotice() {
    final ChatState? current = state.valueOrNull;
    if (current == null || current.notice == null) {
      return;
    }
    state = AsyncData<ChatState>(current.copyWith(clearNotice: true));
  }

  void _setNotice(String notice) {
    final ChatState? current = state.valueOrNull;
    if (current == null) {
      return;
    }
    state = AsyncData<ChatState>(current.copyWith(notice: notice));
  }

  Future<void> _persist() async {
    final ChatState? current = state.valueOrNull;
    if (current == null) {
      return;
    }
    final SessionStore store = await ref.read(sessionStoreProvider.future);
    await store.save(current.sessions);
  }

  List<ChatSession> _replace(List<ChatSession> sessions, ChatSession next) {
    return sessions
        .map((ChatSession session) => session.id == next.id ? next : session)
        .toList(growable: false);
  }

  ChatSession _newSession() {
    final DateTime now = DateTime.now();
    return ChatSession(
      id: 's${now.microsecondsSinceEpoch}',
      title: '新会话',
      updatedAt: now,
      messages: const <ChatMessage>[],
    );
  }
}

final AsyncNotifierProvider<ChatController, ChatState> chatControllerProvider =
    AsyncNotifierProvider<ChatController, ChatState>(ChatController.new);
