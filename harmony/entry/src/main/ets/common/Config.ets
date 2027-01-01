/**
 * LocalLM 服务地址与默认参数。
 * 手机端只负责界面与 HTTP，推理跑在同一局域网里运行 LocalLM 服务的电脑/手机上。
 */
export class Config {
  static baseUrl: string = 'http://127.0.0.1:8080/v1';
  static apiKey: string = '';
  /** 默认走聚合接口：网关把请求路由到合适的基座实例 */
  static model: string = 'local';

  /** 连接方式：direct = 局域网直连，cloudflare = 隧道域名，easytier = 虚拟内网 IP */
  static mode: string = 'direct';
  static cloudflareUrl: string = '';
  static easyTierUrl: string = '';

  // 对话参数（聚合接口模型）
  static temperature: number = 0.7;
  static maxTokens: number = 768;
  static topP: number = 0.95;
  static topK: number = 40;
  static minP: number = 0.05;
  static repeatPenalty: number = 1.1;
  /** -1 表示每次随机 */
  static seed: number = -1;
  /** 思考链路：先输出思考过程再作答 */
  static thinking: boolean = true;
  /** 思考时联网补充资料：由服务端网关搜完再注入上下文 */
  static webSearch: boolean = false;
  /** 检索方式：pre = 先搜一次，think = 边想边搜（多轮） */
  static searchMode: string = 'pre';
  /** think 模式最多几轮检索 */
  static searchRounds: number = 2;
  /** 每次检索取几条结果 */
  static searchResults: number = 3;

  /** 切换连接方式时该填的地址 */
  static preset(mode: string): string {
    if (mode === 'cloudflare') {
      return Config.cloudflareUrl.length > 0 ? Config.cloudflareUrl : 'https://xxx.trycloudflare.com/v1';
    }
    if (mode === 'easytier') {
      return Config.easyTierUrl.length > 0 ? Config.easyTierUrl : 'http://10.0.0.2:8080/v1';
    }
    return Config.baseUrl;
  }

  /** 保存当前地址到对应的连接方式预设 */
  static savePreset(url: string, mode: string): void {
    if (mode === 'cloudflare') {
      Config.cloudflareUrl = url;
    } else if (mode === 'easytier') {
      Config.easyTierUrl = url;
    }
  }

  /** 一句话摘要，设置页顶部展示 */
  static summary(): string {
    let s: string = `T=${Config.temperature} · max=${Config.maxTokens} · top_p=${Config.topP} · top_k=${Config.topK}`;
    s += Config.thinking ? ' · 思考' : ' · 直答';
    if (Config.webSearch) {
      s += Config.searchMode === 'think' ? ` · 边想边搜×${Config.searchRounds}` : ' · 联网补充';
    }
    return s;
  }
}
