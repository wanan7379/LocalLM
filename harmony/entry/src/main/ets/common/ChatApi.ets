import http from '@ohos.net.http';

export interface ChatMessage {
  role: string;
  content: string;
  reasoning_content?: string;
}

export interface ChatReply {
  content: string;
  reasoning: string;
}

interface ApiError {
  message?: string;
}

interface ChatChoice {
  message?: ChatMessage;
}

interface ChatResp {
  choices?: ChatChoice[];
  error?: ApiError;
}

interface ModelItem {
  id: string;
}

interface ModelsResp {
  data?: ModelItem[];
}

class ThinkingArgs {
  enable_thinking: boolean = true;
}

class ChatBody {
  model: string = 'local';
  messages: ChatMessage[] = [];
  stream: boolean = false;
  temperature: number = 0.7;
  max_tokens: number = 768;
  chat_template_kwargs: ThinkingArgs = new ThinkingArgs();
  reasoning_format: string = 'deepseek';
  web_search: boolean = false;
}

/** OpenAI 兼容接口的最小封装（/models 与 /chat/completions） */
export class ChatApi {
  private static headers(key: string): Record<string, string> {
    const h: Record<string, string> = { 'Content-Type': 'application/json' };
    if (key.length > 0) {
      h['Authorization'] = `Bearer ${key}`;
    }
    return h;
  }

  static async models(baseUrl: string, key: string): Promise<string[]> {
    const req = http.createHttp();
    try {
      const res = await req.request(`${baseUrl}/models`, {
        method: http.RequestMethod.GET,
        header: ChatApi.headers(key),
        connectTimeout: 8000,
        readTimeout: 15000,
      });
      if (res.responseCode !== 200) {
        return [];
      }
      const body = JSON.parse(res.result as string) as ModelsResp;
      const list = body.data ?? [];
      return list.map((m: ModelItem) => m.id);
    } catch (e) {
      return [];
    } finally {
      req.destroy();
    }
  }

  static async chat(
    baseUrl: string,
    key: string,
    model: string,
    messages: ChatMessage[],
    webSearch: boolean = false,
  ): Promise<ChatReply> {
    const req = http.createHttp();
    try {
      const payload = new ChatBody();
      payload.model = model;
      payload.messages = messages;
      payload.web_search = webSearch;
      const res = await req.request(`${baseUrl}/chat/completions`, {
        method: http.RequestMethod.POST,
        header: ChatApi.headers(key),
        extraData: JSON.stringify(payload),
        connectTimeout: 10000,
        readTimeout: 300000,
      });
      const raw = res.result as string;
      if (res.responseCode !== 200) {
        throw new Error(`HTTP ${res.responseCode}: ${raw.substring(0, 200)}`);
      }
      const body = JSON.parse(raw) as ChatResp;
      if (body.error?.message !== undefined) {
        throw new Error(body.error.message);
      }
      const choices = body.choices ?? [];
      if (choices.length === 0) {
        return { content: '', reasoning: '' };
      }
      const msg = choices[0].message;
      return {
        content: msg?.content ?? '',
        reasoning: msg?.reasoning_content ?? '',
      };
    } finally {
      req.destroy();
    }
  }
}
