import 'dart:convert';
import 'dart:io';

import 'package:path_provider/path_provider.dart';

import '../domain/chat_message.dart';
import '../domain/chat_session.dart';

/// 会话持久化。文件名与字段和对照分支 `chat/ChatStore.kt` 一致，
/// 因此 `main` 导出的 `sessions.json` 可以直接读进来。
class SessionStore {
  SessionStore(this._file);

  final File _file;

  static Future<SessionStore> open() async {
    final Directory dir = await getApplicationSupportDirectory();
    return SessionStore(File('${dir.path}/sessions.json'));
  }

  Future<List<ChatSession>> load() async {
    try {
      if (!await _file.exists()) {
        return const <ChatSession>[];
      }
      return decodeSessions(await _file.readAsString());
    } on Object {
      return const <ChatSession>[];
    }
  }

  /// 写失败不影响当前会话，与对照分支行为一致。
  Future<void> save(List<ChatSession> sessions) async {
    try {
      await _file.parent.create(recursive: true);
      await _file.writeAsString(encodeSessions(sessions));
    } on Object {
      // 忽略
    }
  }
}

List<ChatSession> decodeSessions(String raw) {
  Object? decoded;
  try {
    decoded = jsonDecode(raw);
  } on FormatException {
    return const <ChatSession>[];
  }
  if (decoded is! List<dynamic>) {
    return const <ChatSession>[];
  }
  final List<ChatSession> sessions = <ChatSession>[];
  for (final Object? item in decoded) {
    if (item is! Map<String, dynamic>) {
      continue;
    }
    sessions.add(
      ChatSession(
        id: item['id'] as String? ?? '',
        title: item['title'] as String? ?? '新会话',
        updatedAt: DateTime.fromMillisecondsSinceEpoch(
          item['updatedAt'] as int? ?? 0,
        ),
        messages: _decodeMessages(item['messages']),
      ),
    );
  }
  return sessions;
}

String encodeSessions(List<ChatSession> sessions) {
  return jsonEncode(
    sessions
        .map(
          (ChatSession session) => <String, dynamic>{
            'id': session.id,
            'title': session.title,
            'updatedAt': session.updatedAt.millisecondsSinceEpoch,
            'messages': session.messages
                .map(
                  (ChatMessage message) => <String, dynamic>{
                    'role': message.role.name,
                    'content': message.content,
                    'reasoning': message.reasoning,
                    'images': message.images,
                    'audioUri': null,
                  },
                )
                .toList(growable: false),
          },
        )
        .toList(growable: false),
  );
}

List<ChatMessage> _decodeMessages(Object? raw) {
  if (raw is! List<dynamic>) {
    return const <ChatMessage>[];
  }
  final List<ChatMessage> messages = <ChatMessage>[];
  for (final Object? item in raw) {
    if (item is! Map<String, dynamic>) {
      continue;
    }
    messages.add(
      ChatMessage(
        role: _role(item['role'] as String?),
        content: item['content'] as String? ?? '',
        reasoning: item['reasoning'] as String? ?? '',
        images: _decodeImages(item['images']),
      ),
    );
  }
  return messages;
}

List<String> _decodeImages(Object? raw) {
  if (raw is! List<dynamic>) {
    return const <String>[];
  }
  return raw.whereType<String>().toList(growable: false);
}

ChatRole _role(String? raw) {
  switch (raw) {
    case 'system':
      return ChatRole.system;
    case 'assistant':
      return ChatRole.assistant;
    case 'tool':
      return ChatRole.tool;
    default:
      return ChatRole.user;
  }
}
