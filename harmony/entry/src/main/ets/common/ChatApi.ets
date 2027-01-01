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

/** 网关链路日志的一行：谁、什么时候、用什么模型、状态码与耗时 */
export interface LogRow {
  time: number;
  source: string;
  method: string;
  path: string;
  model: string;
  status: number;
  ms: number;
}

/** 聚合接口模型的采样/思考参数（设置页可调，与桌面 ChatParams 对齐） */
export class ChatOptions {
  temperature: number = 0.7;
  maxTokens: number = 768;
  topP: number = 0.95;
  topK: number = 40;
  minP: number = 0.05;
  repeatPenalty: number = 1.1;
  /** -1 = 每次随机 */
  seed: number = -1;
  thinking: boolean = true;
  webSearch: boolean = false;
  /** 检索方式：pre = 先搜一次，think = 边想边搜（多轮） */
  searchMode: string = 'pre';
  /** think 模式最多几轮检索 */
  searchRounds: number = 2;
  /** 每次检索取几条结果 */
  searchResults: number = 3;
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

interface LogResp {
  data?: LogRow[];
}

interface ImageUrl {
  url: string;
}

interface ContentPart {
  type: string;
  text?: string;
  image_url?: ImageUrl;
}

class ThinkingArgs {
  enable_thinking: boolean = true;

  constructor(thinking: boolean) {
    this.enable_thinking = thinking;
  }
}

class ChatBody {
  model: string = 'local';
  messages: object[] = [];
  stream: boolean = false;
  temperature: number = 0.7;
  max_tokens: number = 768;
  top_p: number = 0.95;
  top_k: number = 40;
  min_p: number = 0.05;
  repeat_penalty: number = 1.1;
  seed: number = -1;
  chat_template_kwargs: ThinkingArgs = new ThinkingArgs(true);
  reasoning_format: string = 'deepseek';
  web_search: boolean = false;
  web_search_mode: string = 'pre';
  web_search_rounds: number = 2;
  web_search_results: number = 3;
}

/** OpenAI 兼容接口的最小封装（/models、/chat/completions、/logs） */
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
      // 只留可以对话的基座：mmproj 视觉投影与 whisper 的 .bin 不能当对话模型
      return list.map((m: ModelItem) => m.id)
        .filter((id: string) => !id.startsWith('mmproj-') && !id.endsWith('.bin'));
    } catch (e) {
      return [];
    } finally {
      req.destroy();
    }
  }

  /** 聚合接口链路日志：GET /v1/logs（需要 API Key） */
  static async logs(baseUrl: string, key: string, limit: number = 30): Promise<LogRow[]> {
    const req = http.createHttp();
    try {
      const res = await req.request(`${baseUrl}/logs?limit=${limit}`, {
        method: http.RequestMethod.GET,
        header: ChatApi.headers(key),
        connectTimeout: 8000,
        readTimeout: 15000,
      });
      if (res.responseCode !== 200) {
        return [];
      }
      const body = JSON.parse(res.result as string) as LogResp;
      return body.data ?? [];
    } catch (e) {
      return [];
    } finally {
      req.destroy();
    }
  }

  /** 日志行展示文本 */
  static logLine(r: LogRow): string {
    const ok: boolean = r.status >= 200 && r.status < 300;
    const m: string = r.model.length > 0 ? ` · ${r.model}` : '';
    return `${ok ? '✓' : '✗'} ${r.method} ${r.path}${m} · ${r.status} · ${r.ms}ms · ${r.source}`;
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
    options: ChatOptions = new ChatOptions(),
  ): Promise<ChatReply> {
    const req = http.createHttp();
    try {
      const payload = new ChatBody();
      payload.model = model;
      payload.messages = messages.map((m: ChatMessage) => ChatApi.encode(m));
      payload.temperature = options.temperature;
      payload.max_tokens = options.maxTokens;
      payload.top_p = options.topP;
      payload.top_k = options.topK;
      payload.min_p = options.minP;
      payload.repeat_penalty = options.repeatPenalty;
      payload.seed = options.seed;
      payload.chat_template_kwargs = new ThinkingArgs(options.thinking);
      payload.reasoning_format = options.thinking ? 'deepseek' : 'none';
      payload.web_search = options.webSearch;
      payload.web_search_mode = options.searchMode;
      payload.web_search_rounds = options.searchRounds;
      payload.web_search_results = options.searchResults;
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
