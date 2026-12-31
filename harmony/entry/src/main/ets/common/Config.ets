/**
 * LocalLM 服务地址与默认参数。
 * 手机端只负责界面与 HTTP，推理跑在同一局域网里运行 LocalLM 服务的电脑/手机上。
 */
export class Config {
  static baseUrl: string = 'http://127.0.0.1:8080/v1';
  static apiKey: string = '';
  static model: string = 'local';
  static webSearch: boolean = false;
}
