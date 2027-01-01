import http from '@ohos.net.http';
import util from '@ohos.util';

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

/** 训练参数：与桌面 / Android 的 TrainOptions 同义，越界值由服务端再收一次 */
export class TrainOptions {
  epochs: number = 1;
  ctx: number = 512;
  lr: string = '1e-4';
  optimizer: string = 'sgd';
  seed: number = 42;
  /** 0 = 服务端按 CPU 核数 */
  threads: number = 0;
  chunkChars: number = 600;
  chunksPerPage: number = 20;

  summary(): string {
    return `${this.epochs} 轮 · ctx ${this.ctx} · ${this.optimizer} · lr ${this.lr} · seed ${this.seed}`;
  }
}

/** `/v1/train` 的训练状态：字段与 Android / 桌面网关一致 */
export interface TrainStatus {
  stage: string;
  busy: boolean;
  progress: number;
  message: string;
  pages: number;
  chars: number;
  loss?: number;
  output?: string;
  error?: string;
  log: string;
}

/** POST /v1/train 的请求体（键名跟服务端一致，不能驼峰） */
class TrainBody {
  model: string = 'local';
  urls: string[] = [];
  text: string = '';
  epochs: number = 1;
  ctx: number = 512;
  lr: string = '1e-4';
  optimizer: string = 'sgd';
  seed: number = 42;
  threads: number = 0;
  chunk_chars: number = 600;
  chunks_per_page: number = 20;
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

  // ---------------- 端上训练（远程 /v1/train） ----------------

  /** 阶段的中文标签，界面直接显示 */
  static trainStageLabel(stage: string): string {
    if (stage === 'prepare') {
      return '准备中';
    } else if (stage === 'dataset') {
      return '整理语料';
    } else if (stage === 'training') {
      return '训练中';
    } else if (stage === 'done') {
      return '已完成';
    } else if (stage === 'error') {
      return '失败';
    } else if (stage === 'cancelled') {
      return '已停止';
    }
    return '空闲';
  }

  /** 从错误体里取一句能看懂的话 */
  private static errorText(raw: string, code: number): string {
    try {
      const obj = JSON.parse(raw) as ESObject;
      const err = obj['error'] as ESObject;
      if (err !== undefined && err['message'] !== undefined) {
        return `${err['message']}`;
      }
      if (obj['message'] !== undefined) {
        return `${obj['message']}`;
      }
    } catch (e) {
      // 不是 JSON 就退回状态码
    }
    return `HTTP ${code}`;
  }

  /** GET /v1/train：查服务端训练状态（进度、loss、日志尾巴） */
  static async trainStatus(baseUrl: string, key: string): Promise<TrainStatus> {
    const req = http.createHttp();
    try {
      const res = await req.request(`${baseUrl}/train`, {
        method: http.RequestMethod.GET,
        header: ChatApi.headers(key),
        connectTimeout: 8000,
        readTimeout: 15000,
      });
      const raw = res.result as string;
      if (res.responseCode >= 400) {
        throw new Error(ChatApi.errorText(raw, res.responseCode));
      }
      return JSON.parse(raw) as TrainStatus;
    } finally {
      req.destroy();
    }
  }

  /** POST /v1/train：在服务端启动一次训练；urls / text 至少一种语料 */
  static async trainStart(
    baseUrl: string,
    key: string,
    model: string,
    urls: string[],
    text: string,
    options: TrainOptions,
  ): Promise<TrainStatus> {
    const req = http.createHttp();
    try {
      const payload = new TrainBody();
      payload.model = model;
      payload.urls = urls;
      payload.text = text;
      payload.epochs = options.epochs;
      payload.ctx = options.ctx;
      payload.lr = options.lr;
      payload.optimizer = options.optimizer;
      payload.seed = options.seed;
      payload.threads = options.threads;
      payload.chunk_chars = options.chunkChars;
      payload.chunks_per_page = options.chunksPerPage;
      const res = await req.request(`${baseUrl}/train`, {
        method: http.RequestMethod.POST,
        header: ChatApi.headers(key),
        extraData: JSON.stringify(payload),
        connectTimeout: 10000,
        readTimeout: 30000,
      });
      const raw = res.result as string;
      if (res.responseCode >= 400) {
        throw new Error(ChatApi.errorText(raw, res.responseCode));
      }
      return JSON.parse(raw) as TrainStatus;
    } finally {
      req.destroy();
    }
  }

  /** POST /v1/train/stop：中止训练，基座文件不受影响 */
  static async trainStop(baseUrl: string, key: string): Promise<TrainStatus> {
    const req = http.createHttp();
    try {
      const res = await req.request(`${baseUrl}/train/stop`, {
        method: http.RequestMethod.POST,
        header: ChatApi.headers(key),
        extraData: '{}',
        connectTimeout: 8000,
        readTimeout: 15000,
      });
      const raw = res.result as string;
      if (res.responseCode >= 400) {
        throw new Error(ChatApi.errorText(raw, res.responseCode));
      }
      return JSON.parse(raw) as TrainStatus;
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
    options: ChatOptions = new ChatOptions(),
  ): Promise<ChatReply> {
    const req = http.createHttp();
    try {
      const payload = ChatApi.body(model, messages, options, false);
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
        content: ChatApi.text(msg?.content),
        reasoning: ChatApi.text(msg?.reasoning_content),
      };
    } finally {
      req.destroy();
    }
  }

  /**
   * 流式对话：SSE 增量回调，首包只有 role 的分片会自动跳过；
   * 内容按 OpenAI 的 delta 逐个吐给界面，服务端不按 stream 回时也能拿到完整结果。
   */
  static async chatStream(
    baseUrl: string,
    key: string,
    model: string,
    messages: ChatMessage[],
    onReasoning: (piece: string) => void,
    onDelta: (piece: string) => void,
    options: ChatOptions = new ChatOptions(),
  ): Promise<ChatReply> {
    const req = http.createHttp();
    const decoder = util.TextDecoder.create('utf-8');
    let pending: string = '';
    let content: string = '';
    let reasoning: string = '';
    const consume = (raw: string): void => {
      const line: string = raw.trim();
      if (!line.startsWith('data:')) {
        return;
      }
      const data: string = line.substring(5).trim();
      if (data.length === 0 || data === '[DONE]') {
        return;
      }
      let choice: ESObject = undefined;
      try {
        const obj = JSON.parse(data) as ESObject;
        const choices = obj['choices'] as ESObject[];
        choice = choices !== undefined && choices.length > 0 ? choices[0] : undefined;
      } catch (e) {
        choice = undefined;
      }
      if (choice === undefined) {
        return;
      }
      // 首包只有 role，没有内容；content 可能是字符串也可能是多模态数组
      const delta: ESObject = choice['delta'] ?? choice['message'];
      if (delta === undefined) {
        return;
      }
      const r: string = ChatApi.text(delta['reasoning_content']);
      if (r.length > 0) {
        reasoning += r;
        onReasoning(r);
      }
      const c: string = ChatApi.text(delta['content']);
      if (c.length > 0) {
        content += c;
        onDelta(c);
      }
    };
    try {
      const payload = ChatApi.body(model, messages, options, true);
      req.on('dataReceive', (chunk: ArrayBuffer) => {
        pending += decoder.decodeWithStream(new Uint8Array(chunk), { stream: true });
        const lines: string[] = pending.split('\n');
        pending = lines.pop() ?? '';
        lines.forEach((l: string) => consume(l));
      });
      const code = await req.requestInStream(`${baseUrl}/chat/completions`, {
        method: http.RequestMethod.POST,
        header: ChatApi.headers(key),
        extraData: JSON.stringify(payload),
        connectTimeout: 10000,
        readTimeout: 300000,
      });
      if (code !== 200) {
        throw new Error(`HTTP ${code}`);
      }
      consume(pending); // 末尾可能没有换行
      return { content, reasoning };
    } finally {
      req.off('dataReceive');
      req.destroy();
    }
  }

  /** 请求体：流式与非流式只差一个 stream 字段 */
  private static body(
    model: string,
    messages: ChatMessage[],
    options: ChatOptions,
    stream: boolean,
  ): ChatBody {
    const payload = new ChatBody();
    payload.model = model;
    payload.messages = messages.map((m: ChatMessage) => ChatApi.encode(m));
    payload.stream = stream;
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
    return payload;
  }

  /** content 可能是字符串，也可能是多模态数组（甚至多层嵌套），统一拍平成文本 */
  static text(value: ESObject): string {
    if (value === undefined || value === null) {
      return '';
    }
    if (typeof value === 'string') {
      return value as string;
    }
    if (typeof value === 'number') {
      return `${value as number}`;
    }
    if (value instanceof Array) {
      const arr = value as ESObject[];
      return arr.map((v: ESObject) => ChatApi.text(v)).filter((s: string) => s.length > 0).join('\n');
    }
    const type: string = value['type'] !== undefined ? `${value['type']}`.toLowerCase() : '';
    if (type === 'text' || type === 'input_text' || type === 'output_text') {
      return value['text'] !== undefined ? `${value['text']}` : '';
    }
    if (type === 'image_url' || type === 'image' || type === 'input_image') {
      return '[图片]';
    }
    if (type === 'input_audio' || type === 'audio') {
      return '[音频]';
    }
    if (type === 'file' || type === 'input_file') {
      return '[文件]';
    }
    if (value['text'] !== undefined) {
      return ChatApi.text(value['text']);
    }
    if (value['content'] !== undefined) {
      return ChatApi.text(value['content']);
    }
    return '';
  }
}
