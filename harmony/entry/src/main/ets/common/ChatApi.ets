import http from '@ohos.net.http';

export interface ChatMessage {
  role: string;
  content: string;
  reasoning_content?: string;
  /** data URL 形式的图片（data:image/jpeg;base64,...），按多模态格式随消息发出 */
  images?: string[];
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
  messages: object[] = [];
  stream: boolean = false;
  temperature: number = 0.7;
  max_tokens: number = 768;
  chat_template_kwargs: ThinkingArgs = new ThinkingArgs();
  reasoning_format: string = 'deepseek';
  web_search: boolean = false;
}

interface ImageUrl {
  url: string;
}

interface ContentPart {
  type: string;
  text?: string;
  image_url?: ImageUrl;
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

  /** 气泡展示文本：只有图片没有文字时给个占位 */
  static bubbleText(m: ChatMessage): string {
    const imgs: number = (m.images ?? []).length;
    if (m.content.length > 0) {
      return m.content;
    }
    return imgs > 0 ? `（${imgs} 张图片）` : '';
  }

  /** 有图片的用户消息转成多模态 content 数组，其余保持纯文本 */
  private static encode(m: ChatMessage): object {
    const imgs: string[] = m.images ?? [];
    if (m.role !== 'user' || imgs.length === 0) {
      return { role: m.role, content: m.content };
    }
    const parts: ContentPart[] = imgs.map((u: string) => {
      const p: ContentPart = { type: 'image_url', image_url: { url: u } };
      return p;
    });
    parts.push({ type: 'text', text: m.content.length > 0 ? m.content : '这张图里有什么？' });
    return { role: m.role, content: parts };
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
      payload.messages = messages.map((m: ChatMessage) => ChatApi.encode(m));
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
