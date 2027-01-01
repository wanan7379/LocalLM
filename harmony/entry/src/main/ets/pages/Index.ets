import { ChatApi, ChatMessage, ChatOptions, LogRow, TrainOptions, TrainStatus } from '../common/ChatApi';
import { Config } from '../common/Config';
import photoAccessHelper from '@ohos.file.photoAccessHelper';
import fs from '@ohos.file.fs';
import util from '@ohos.util';

/**
 * 对话页：设置服务地址后即可与 LocalLM 的统一入口网关对话。
 * 鸿蒙端不做本地推理，只作为局域网/隧道另一端的客户端。
 */
@Entry
@Component
struct Index {
  @State messages: ChatMessage[] = [];
  @State input: string = '';
  @State busy: boolean = false;
  @State baseUrl: string = Config.baseUrl;
  @State apiKey: string = Config.apiKey;
  @State model: string = Config.model;
  @State status: string = '未连接';
  @State webSearch: boolean = Config.webSearch;
  @State searchMode: string = Config.searchMode;
  @State searchRounds: string = `${Config.searchRounds}`;
  @State searchResults: string = `${Config.searchResults}`;
  @State thinking: boolean = Config.thinking;
  /** 服务端返回的基座模型（已过滤 mmproj 与 .bin） */
  @State models: string[] = [];
  /** 待发送图片（data URL），最多 3 张 */
  @State pendingImages: string[] = [];

  // 设置页
  @State showSettings: boolean = false;
  @State mode: string = Config.mode;
  @State logs: LogRow[] = [];
  @State temperature: string = `${Config.temperature}`;
  @State maxTokens: string = `${Config.maxTokens}`;
  @State topP: string = `${Config.topP}`;
  @State topK: string = `${Config.topK}`;
  @State minP: string = `${Config.minP}`;
  @State repeatPenalty: string = `${Config.repeatPenalty}`;
  @State seed: string = `${Config.seed}`;

  // 端上训练：鸿蒙只做客户端，训练由被连机器的 /v1/train 执行
  @State showTrain: boolean = false;
  @State trainStatus: TrainStatus = {
    stage: 'idle', busy: false, progress: 0, message: '', pages: 0, chars: 0, log: '',
  };
  @State trainModel: string = '';
  @State trainUrls: string = '';
  @State trainText: string = '';
  @State trainEpochs: string = '1';
  @State trainCtx: string = '512';
  @State trainLr: string = '1e-4';
  @State trainOptimizer: string = 'sgd';
  @State trainSeed: string = '42';
  @State trainThreads: string = '0';
  @State trainChunk: string = '600';
  @State trainPerPage: string = '20';
  @State trainNotice: string = '';
  private trainTimer: number = -1;

  private scroller: Scroller = new Scroller();

  aboutToDisappear(): void {
    this.stopTrainPolling();
  }

  /** 字符串 → 数字，非法时用默认值，避免输入过程中的空串把参数写成 NaN */
  private num(v: string, def: number): number {
    const n: number = parseFloat(v);
    return isNaN(n) ? def : n;
  }

  private options(): ChatOptions {
    const o = new ChatOptions();
    o.temperature = this.num(this.temperature, Config.temperature);
    o.maxTokens = Math.round(this.num(this.maxTokens, Config.maxTokens));
    o.topP = this.num(this.topP, Config.topP);
    o.topK = Math.round(this.num(this.topK, Config.topK));
    o.minP = this.num(this.minP, Config.minP);
    o.repeatPenalty = this.num(this.repeatPenalty, Config.repeatPenalty);
    o.seed = Math.round(this.num(this.seed, Config.seed));
    o.thinking = this.thinking;
    o.webSearch = this.webSearch;
    o.searchMode = this.searchMode;
    o.searchRounds = Math.round(this.num(this.searchRounds, Config.searchRounds));
    o.searchResults = Math.round(this.num(this.searchResults, Config.searchResults));
    return o;
  }

  /** 参数落盘，下次进设置页还是这套值 */
  private persist(): void {
    const o: ChatOptions = this.options();
    Config.temperature = o.temperature;
    Config.maxTokens = o.maxTokens;
    Config.topP = o.topP;
    Config.topK = o.topK;
    Config.minP = o.minP;
    Config.repeatPenalty = o.repeatPenalty;
    Config.seed = o.seed;
    Config.thinking = o.thinking;
    Config.webSearch = o.webSearch;
    Config.searchMode = o.searchMode;
    Config.searchRounds = o.searchRounds;
    Config.searchResults = o.searchResults;
  }

  async connect(): Promise<void> {
    this.busy = true;
    this.status = '连接中…';
    const list = await ChatApi.models(this.baseUrl, this.apiKey);
    this.busy = false;
    if (list.length === 0) {
      this.status = '连接失败：检查地址、API Key 与局域网访问';
      return;
    }
    this.models = list;
    this.status = `已连接 · ${list.length} 个模型`;
    if (this.model.length === 0 || this.model === 'local') {
      this.model = 'local';
    }
    this.logs = await ChatApi.logs(this.baseUrl, this.apiKey, 20);
  }

  async refreshLogs(): Promise<void> {
    this.logs = await ChatApi.logs(this.baseUrl, this.apiKey, 20);
  }

  // ---------------- 端上训练 ----------------

  private trainOptions(): TrainOptions {
    const o = new TrainOptions();
    o.epochs = Math.round(this.num(this.trainEpochs, 1));
    o.ctx = Math.round(this.num(this.trainCtx, 512));
    o.lr = this.trainLr.trim().length > 0 ? this.trainLr.trim() : '1e-4';
    o.optimizer = this.trainOptimizer;
    o.seed = Math.round(this.num(this.trainSeed, 42));
    o.threads = Math.round(this.num(this.trainThreads, 0));
    o.chunkChars = Math.round(this.num(this.trainChunk, 600));
    o.chunksPerPage = Math.round(this.num(this.trainPerPage, 20));
    return o;
  }

  /** 拉一次服务端训练状态；面板打开时每 2 秒一次 */
  async refreshTrain(): Promise<void> {
    try {
      this.trainStatus = await ChatApi.trainStatus(this.baseUrl, this.apiKey);
      this.trainNotice = '';
    } catch (e) {
      const msg = e instanceof Error ? e.message : `${e}`;
      this.trainNotice = `训练接口不可用：${msg}`;
    }
  }

  async startTrain(): Promise<void> {
    const links: string[] = this.trainUrls.split('\n')
      .map((s: string) => s.trim())
      .filter((s: string) => s.startsWith('http'));
    const text: string = this.trainText.trim();
    if (links.length === 0 && text.length < 40) {
      this.trainNotice = '给至少一个链接，或粘贴 40 字符以上的正文';
      return;
    }
    try {
      this.trainStatus = await ChatApi.trainStart(
        this.baseUrl, this.apiKey, this.trainModel, links, text, this.trainOptions());
      this.trainNotice = '';
    } catch (e) {
      const msg = e instanceof Error ? e.message : `${e}`;
      this.trainNotice = `启动失败：${msg}`;
    }
  }

  async stopTrain(): Promise<void> {
    try {
      this.trainStatus = await ChatApi.trainStop(this.baseUrl, this.apiKey);
      this.trainNotice = '';
    } catch (e) {
      const msg = e instanceof Error ? e.message : `${e}`;
      this.trainNotice = `停止失败：${msg}`;
    }
  }

  private startTrainPolling(): void {
    if (this.trainTimer !== -1) {
      return;
    }
    this.trainTimer = setInterval(() => {
      this.refreshTrain();
    }, 2000);
  }

  private stopTrainPolling(): void {
    if (this.trainTimer !== -1) {
      clearInterval(this.trainTimer);
      this.trainTimer = -1;
    }
  }

  private openTrain(): void {
    this.showSettings = false;
    this.showTrain = true;
    this.refreshTrain();
    this.startTrainPolling();
  }

  /** 训练参数输入框：按字段名写回，避免给 @Builder 传函数 */
  private setTrainParam(field: string, v: string): void {
    if (field === 'epochs') {
      this.trainEpochs = v;
    } else if (field === 'ctx') {
      this.trainCtx = v;
    } else if (field === 'lr') {
      this.trainLr = v;
    } else if (field === 'seed') {
      this.trainSeed = v;
    } else if (field === 'threads') {
      this.trainThreads = v;
    } else if (field === 'chunk_chars') {
      this.trainChunk = v;
    } else if (field === 'chunks_per_page') {
      this.trainPerPage = v;
    }
  }

  /** 相册选图，读成 base64 data URL 随消息发出（走服务端多模态） */
  async pickImage(): Promise<void> {
    if (this.pendingImages.length >= 3) {
      return;
    }
    try {
      const picker = new photoAccessHelper.PhotoViewPicker();
      const res = await picker.select({
        MIMEType: photoAccessHelper.PhotoViewMIMETypes.IMAGE_TYPE,
        maxSelectNumber: 1,
      });
      const uris: string[] = res.photoUris ?? [];
      if (uris.length === 0) {
        return;
      }
      const uri: string = uris[0];
      const stat = fs.statSync(uri);
      if (stat.size > 4 * 1024 * 1024) {
        this.messages.push({ role: 'assistant', content: '图片超过 4 MB，换一张小一点的' });
        return;
      }
      const file = fs.openSync(uri, fs.OpenMode.READ_ONLY);
      const buf = new ArrayBuffer(stat.size);
      fs.readSync(file.fd, buf);
      fs.closeSync(file);
      const b64 = new util.Base64Helper().encodeToStringSync(new Uint8Array(buf));
      this.pendingImages.push(`data:image/jpeg;base64,${b64}`);
    } catch (e) {
      const msg = e instanceof Error ? e.message : `${e}`;
      this.messages.push({ role: 'assistant', content: `选图失败：${msg}` });
    }
  }

  async send(): Promise<void> {
    const text = this.input.trim();
    const imgs: string[] = this.pendingImages.slice();
    if ((text.length === 0 && imgs.length === 0) || this.busy) {
      return;
    }
    this.input = '';
    this.pendingImages = [];
    this.persist();
    this.messages.push({ role: 'user', content: text, images: imgs });
    this.busy = true;
    const turns: ChatMessage[] = [
      { role: 'system', content: '你是运行在用户设备上的本地助手，回答简洁准确。' },
    ];
    this.messages.forEach((m: ChatMessage) => {
      if (m.role !== 'reasoning') {
        turns.push(m);
      }
    });
    try {
      // 流式：先占位再按 delta 填充，思考与答复各一个气泡
      this.messages.push({ role: 'reasoning', content: '' });
      const reasonIndex: number = this.messages.length - 1;
      this.messages.push({ role: 'assistant', content: '' });
      const replyIndex: number = this.messages.length - 1;
      await ChatApi.chatStream(this.baseUrl, this.apiKey, this.model, turns,
        (piece: string) => {
          this.messages[reasonIndex].content += piece;
          this.scroller.scrollEdge(Edge.Bottom);
        },
        (piece: string) => {
          this.messages[replyIndex].content += piece;
          this.scroller.scrollEdge(Edge.Bottom);
        },
        this.options());
      if (this.messages[replyIndex].content.length === 0) {
        this.messages[replyIndex].content = '（空回复）';
      }
      if (this.messages[reasonIndex].content.length === 0) {
        this.messages.splice(reasonIndex, 1);
      }
    } catch (e) {
      const msg = e instanceof Error ? e.message : `${e}`;
      if (this.messages.length > 0 && this.messages[this.messages.length - 1].content.length === 0) {
        this.messages[this.messages.length - 1].content = `请求失败：${msg}`;
      } else {
        this.messages.push({ role: 'assistant', content: `请求失败：${msg}` });
      }
    } finally {
      this.busy = false;
      this.scroller.scrollEdge(Edge.Bottom);
    }
  }

  @Builder
  paramRow(label: string, value: string, field: string) {
    Row({ space: 8 }) {
      Text(label)
        .fontSize(12)
        .fontColor('#9AA4B2')
        .width(96)
      TextInput({ text: value })
        .layoutWeight(1)
        .height(34)
        .fontSize(12)
        .backgroundColor('#1B2027')
        .fontColor('#E6EAF0')
        .onChange((v: string) => { this.setParam(field, v); })
    }
    .width('100%')
    .padding({ top: 4, bottom: 4 })
  }

  /** 按字段名写回参数，避免给 @Builder 传函数 */
  private setParam(field: string, v: string): void {
    if (field === 'temperature') {
      this.temperature = v;
    } else if (field === 'max_tokens') {
      this.maxTokens = v;
    } else if (field === 'top_p') {
      this.topP = v;
    } else if (field === 'top_k') {
      this.topK = v;
    } else if (field === 'min_p') {
      this.minP = v;
    } else if (field === 'repeat_penalty') {
      this.repeatPenalty = v;
    } else if (field === 'seed') {
      this.seed = v;
    } else if (field === 'web_search_rounds') {
      this.searchRounds = v;
    } else if (field === 'web_search_results') {
      this.searchResults = v;
    }
    this.persist();
  }

  @Builder
  searchModeButton(label: string, value: string) {
    Button(label)
      .height(30)
      .fontSize(11)
      .backgroundColor(this.searchMode === value ? '#8AB4F8' : '#1B2027')
      .fontColor(this.searchMode === value ? '#0F1318' : '#9AA4B2')
      .onClick(() => {
        this.searchMode = value;
        Config.searchMode = value;
      })
  }

  @Builder
  modeButton(label: string, value: string) {
    Button(label)
      .height(32)
      .fontSize(12)
      .backgroundColor(this.mode === value ? '#8AB4F8' : '#1B2027')
      .fontColor(this.mode === value ? '#0F1318' : '#9AA4B2')
      .onClick(() => {
        this.mode = value;
        Config.mode = value;
        this.baseUrl = Config.preset(value);
      })
  }

  @Builder
  trainParamRow(label: string, value: string, field: string) {
    Row({ space: 8 }) {
      Text(label)
        .fontSize(12)
        .fontColor('#9AA4B2')
        .width(104)
      TextInput({ text: value })
        .layoutWeight(1)
        .height(34)
        .fontSize(12)
        .backgroundColor('#1B2027')
        .fontColor('#E6EAF0')
        .onChange((v: string) => { this.setTrainParam(field, v); })
    }
    .width('100%')
    .padding({ top: 3, bottom: 3 })
  }

  @Builder
  trainBaseButton(label: string, value: string) {
    Button(label)
      .height(30)
      .fontSize(11)
      .backgroundColor(this.trainModel === value ? '#8AB4F8' : '#1B2027')
      .fontColor(this.trainModel === value ? '#0F1318' : '#9AA4B2')
      .onClick(() => { this.trainModel = value; })
  }

  @Builder
  optimizerButton(label: string) {
    Button(label)
      .height(30)
      .fontSize(11)
      .backgroundColor(this.trainOptimizer === label ? '#8AB4F8' : '#1B2027')
      .fontColor(this.trainOptimizer === label ? '#0F1318' : '#9AA4B2')
      .onClick(() => { this.trainOptimizer = label; })
  }

  @Builder
  trainPanel() {
    Column({ space: 8 }) {
      Row() {
        Button('返回')
          .height(32)
          .fontSize(12)
          .backgroundColor('#1B2027')
          .fontColor('#9AA4B2')
          .onClick(() => {
            this.stopTrainPolling();
            this.showTrain = false;
          })
        Text('端上训练')
          .fontSize(18)
          .fontWeight(FontWeight.Bold)
          .fontColor('#F2F4F8')
          .margin({ left: 12 })
        Blank()
        Button('刷新')
          .height(32)
          .fontSize(12)
          .onClick(() => { this.refreshTrain(); })
      }
      .width('100%')

      Row({ space: 8 }) {
        Text(ChatApi.trainStageLabel(this.trainStatus.stage))
          .fontSize(13)
          .fontColor(this.trainStatus.stage === 'error' ? '#F58A8A' : '#8AB4F8')
        Blank()
        Text(`${this.trainStatus.progress}%`)
          .fontSize(12)
          .fontColor('#9AA4B2')
      }
      .width('100%')

      Progress({ value: this.trainStatus.progress, total: 100, type: ProgressType.Linear })
        .width('100%')
        .height(6)

      Text(this.trainStatus.message.length > 0 ? this.trainStatus.message : '等待开始')
        .fontSize(11)
        .fontColor('#9AA4B2')
        .width('100%')
      Text(`语料 ${this.trainStatus.chars} 字符 · ${this.trainStatus.pages} 个来源` +
        (this.trainStatus.loss !== undefined ? ` · loss ${this.trainStatus.loss}` : ''))
        .fontSize(11)
        .fontColor('#8A94A6')
        .width('100%')
      if (this.trainNotice.length > 0) {
        Text(this.trainNotice)
          .fontSize(11)
          .fontColor('#F58A8A')
          .width('100%')
      }

      Text('基座模型（默认用服务端最近一个）')
        .fontSize(12)
        .fontColor('#9AA4B2')
        .width('100%')
      Scroll() {
        Row({ space: 8 }) {
          this.trainBaseButton('服务端默认', '')
          ForEach(this.models, (id: string, i: number) => {
            this.trainBaseButton(id, id)
          }, (id: string, i: number) => `tb-${i}-${id}`)
        }
      }
      .scrollable(ScrollDirection.Horizontal)
      .width('100%')

      Text('语料：链接（每行一个）')
        .fontSize(12)
        .fontColor('#9AA4B2')
        .width('100%')
      TextArea({ text: this.trainUrls, placeholder: 'https://example.com/doc1' })
        .height(64)
        .fontSize(12)
        .backgroundColor('#1B2027')
        .fontColor('#E6EAF0')
        .onChange((v: string) => { this.trainUrls = v; })
      Text('或直接粘贴正文（40 字符以上）')
        .fontSize(12)
        .fontColor('#9AA4B2')
        .width('100%')
      TextArea({ text: this.trainText, placeholder: '把要模型记住的正文粘到这里' })
        .height(80)
        .fontSize(12)
        .backgroundColor('#1B2027')
        .fontColor('#E6EAF0')
        .onChange((v: string) => { this.trainText = v; })

      this.trainParamRow('轮数 epochs', this.trainEpochs, 'epochs')
      this.trainParamRow('上下文 ctx', this.trainCtx, 'ctx')
      this.trainParamRow('学习率 lr', this.trainLr, 'lr')
      this.trainParamRow('seed', this.trainSeed, 'seed')
      this.trainParamRow('线程 threads', this.trainThreads, 'threads')
      this.trainParamRow('分块字符', this.trainChunk, 'chunk_chars')
      this.trainParamRow('每源段数', this.trainPerPage, 'chunks_per_page')
      Row({ space: 8 }) {
        Text('优化器')
          .fontSize(12)
          .fontColor('#9AA4B2')
          .width(104)
        this.optimizerButton('sgd')
        this.optimizerButton('adamw')
        Blank()
      }
      .width('100%')

      Row({ space: 8 }) {
        Button(this.trainStatus.busy ? '训练中…' : '开始训练')
          .height(36)
          .fontSize(13)
          .enabled(!this.trainStatus.busy)
          .onClick(() => { this.startTrain(); })
        Button('停止训练')
          .height(36)
          .fontSize(13)
          .backgroundColor('#1B2027')
          .fontColor('#F58A8A')
          .enabled(this.trainStatus.busy)
          .onClick(() => { this.stopTrain(); })
        Blank()
      }
      .width('100%')

      Text('训练日志')
        .fontSize(12)
        .fontColor('#9AA4B2')
        .width('100%')
      Scroll() {
        Text(this.trainStatus.log.length > 0 ? this.trainStatus.log : '开始训练后这里会滚动显示 llama-finetune 输出。')
          .fontSize(10)
          .fontColor('#8A94A6')
          .width('100%')
      }
      .height(140)
      .width('100%')

      Text('训练在被连的那台机器上跑，鸿蒙只负责下参数与看进度；训练期间那台机器的对话实例会被停掉腾内存。')
        .fontSize(11)
        .fontColor('#8A94A6')
        .width('100%')
    }
    .width('100%')
    .height('100%')
    .padding(12)
    .alignItems(HorizontalAlign.Start)
  }

  @Builder
  settingsPanel() {
    Column({ space: 8 }) {
      Row() {
        Button('返回')
          .height(32)
          .fontSize(12)
          .backgroundColor('#1B2027')
          .fontColor('#9AA4B2')
          .onClick(() => {
            this.persist();
            this.showSettings = false;
          })
        Text('对话参数')
          .fontSize(18)
          .fontWeight(FontWeight.Bold)
          .fontColor('#F2F4F8')
          .margin({ left: 12 })
        Blank()
        Button('刷新日志')
          .height(32)
          .fontSize(12)
          .onClick(() => { this.refreshLogs(); })
      }
      .width('100%')

      Text(Config.summary())
        .fontSize(11)
        .fontColor('#9AA4B2')
        .width('100%')

      Text('连接方式')
        .fontSize(12)
        .fontColor('#9AA4B2')
        .width('100%')
      Row({ space: 8 }) {
        this.modeButton('局域网直连', 'direct')
        this.modeButton('cloudflared', 'cloudflare')
        this.modeButton('EasyTier', 'easytier')
      }
      .width('100%')

      TextInput({ text: this.baseUrl, placeholder: 'http://192.168.1.23:8080/v1' })
        .height(36)
        .fontSize(12)
        .backgroundColor('#1B2027')
        .fontColor('#E6EAF0')
        .onChange((v: string) => { this.baseUrl = v; })
      TextInput({ text: this.apiKey, placeholder: 'API Key（可空）' })
        .height(36)
        .fontSize(12)
        .type(InputType.Password)
        .backgroundColor('#1B2027')
        .fontColor('#E6EAF0')
        .onChange((v: string) => {
          this.apiKey = v;
          Config.apiKey = v;
        })
      Row({ space: 8 }) {
        Button('连接并保存')
          .height(34)
          .fontSize(12)
          .enabled(!this.busy)
          .onClick(() => {
            Config.baseUrl = this.baseUrl;
            Config.savePreset(this.baseUrl, this.mode);
            this.connect();
          })
        Text(this.status)
          .fontSize(11)
          .fontColor('#9AA4B2')
          .layoutWeight(1)
      }
      .width('100%')

      Text('采样参数')
        .fontSize(12)
        .fontColor('#9AA4B2')
        .width('100%')
      this.paramRow('temperature', this.temperature, 'temperature')
      this.paramRow('max_tokens', this.maxTokens, 'max_tokens')
      this.paramRow('top_p', this.topP, 'top_p')
      this.paramRow('top_k', this.topK, 'top_k')
      this.paramRow('min_p', this.minP, 'min_p')
      this.paramRow('repeat_penalty', this.repeatPenalty, 'repeat_penalty')
      this.paramRow('seed（-1 随机）', this.seed, 'seed')

      Row({ space: 8 }) {
        Text('思考链路')
          .fontSize(12)
          .fontColor('#9AA4B2')
        Toggle({ type: ToggleType.Switch, isOn: this.thinking })
          .onChange((v: boolean) => {
            this.thinking = v;
            Config.thinking = v;
          })
        Blank()
      }
      .width('100%')

      Row({ space: 8 }) {
        Text('思考时联网补充')
          .fontSize(12)
          .fontColor('#9AA4B2')
        Toggle({ type: ToggleType.Switch, isOn: this.webSearch })
          .onChange((v: boolean) => {
            this.webSearch = v;
            Config.webSearch = v;
          })
        Blank()
      }
      .width('100%')

      if (this.webSearch) {
        Row({ space: 8 }) {
          Text('检索方式')
            .fontSize(12)
            .fontColor('#9AA4B2')
            .width(96)
          this.searchModeButton('先搜一次', 'pre')
          this.searchModeButton('边想边搜', 'think')
          Blank()
        }
        .width('100%')
        this.paramRow('web_search_rounds', this.searchRounds, 'web_search_rounds')
        this.paramRow('web_search_results', this.searchResults, 'web_search_results')
      }

      Text('链路日志（最近 20 条）')
        .fontSize(12)
        .fontColor('#9AA4B2')
        .width('100%')
      if (this.logs.length === 0) {
        Text('还没有记录。连接成功后这里会显示来源 IP、模型、状态码与耗时。')
          .fontSize(11)
          .fontColor('#8A94A6')
          .width('100%')
      } else {
        List({ space: 4 }) {
          ForEach(this.logs, (r: LogRow, i: number) => {
            ListItem() {
              Text(ChatApi.logLine(r))
                .fontSize(11)
                .fontColor(r.status < 300 ? '#BFD2CF' : '#F58A8A')
                .width('100%')
            }
            .key(`log-${i}-${r.time}`)
          }, (r: LogRow, i: number) => `log-${i}-${r.time}`)
        }
        .height(160)
        .width('100%')
      }

      Text('参数只作用于聚合接口模型；没网时联网补充会自动跳过，不经过第三方模型。')
        .fontSize(11)
        .fontColor('#8A94A6')
        .width('100%')
    }
    .width('100%')
    .height('100%')
    .padding(12)
    .alignItems(HorizontalAlign.Start)
  }

  @Builder
  chatPanel() {
    Column() {
      Row() {
        Column() {
          Text('LocalLM')
            .fontSize(22)
            .fontWeight(FontWeight.Bold)
            .fontColor('#F2F4F8')
          Text(this.status)
            .fontSize(12)
            .fontColor('#9AA4B2')
            .margin({ top: 2 })
        }
        .alignItems(HorizontalAlign.Start)
        .layoutWeight(1)
        Button('训练')
          .height(32)
          .fontSize(12)
          .backgroundColor('#1B2027')
          .fontColor('#9AA4B2')
          .margin({ right: 8 })
          .onClick(() => { this.openTrain(); })
        Button('设置')
          .height(32)
          .fontSize(12)
          .backgroundColor('#1B2027')
          .fontColor('#9AA4B2')
          .onClick(() => { this.showSettings = true; })
      }
      .width('100%')
      .padding({ left: 16, right: 12, top: 12, bottom: 8 })

      Row({ space: 8 }) {
        TextInput({ text: this.baseUrl, placeholder: 'http://192.168.1.23:8080/v1' })
          .layoutWeight(1)
          .height(38)
          .fontSize(12)
          .backgroundColor('#1B2027')
          .fontColor('#E6EAF0')
          .onChange((v: string) => { this.baseUrl = v; })
        Button('连接')
          .height(38)
          .fontSize(13)
          .enabled(!this.busy)
          .onClick(() => { this.connect(); })
      }
      .padding({ left: 12, right: 12, bottom: 6 })

      Row({ space: 8 }) {
        Text('联网补充')
          .fontSize(12)
          .fontColor('#9AA4B2')
        Toggle({ type: ToggleType.Switch, isOn: this.webSearch })
          .onChange((v: boolean) => {
            this.webSearch = v;
            Config.webSearch = v;
          })
        Text('思考')
          .fontSize(12)
          .fontColor('#9AA4B2')
        Toggle({ type: ToggleType.Switch, isOn: this.thinking })
          .onChange((v: boolean) => {
            this.thinking = v;
            Config.thinking = v;
          })
        Blank()
      }
      .width('100%')
      .padding({ left: 16, right: 16, bottom: 6 })

      // 模型只列聚合入口与运行中的基座；mmproj / .bin 在 ChatApi.models 里已过滤
      Scroll() {
        Row({ space: 8 }) {
          Button('聚合接口')
            .height(30)
            .fontSize(11)
            .backgroundColor(this.model === 'local' ? '#8AB4F8' : '#1B2027')
            .fontColor(this.model === 'local' ? '#0F1318' : '#9AA4B2')
            .onClick(() => {
              this.model = 'local';
              Config.model = 'local';
            })
          ForEach(this.models, (id: string, i: number) => {
            Button(id)
              .height(30)
              .fontSize(11)
              .backgroundColor(this.model === id ? '#8AB4F8' : '#1B2027')
              .fontColor(this.model === id ? '#0F1318' : '#9AA4B2')
              .onClick(() => {
                this.model = id;
                Config.model = id;
              })
          }, (id: string, i: number) => `m-${i}-${id}`)
        }
      }
      .scrollable(ScrollDirection.Horizontal)
      .width('100%')
      .padding({ left: 12, right: 12, bottom: 6 })

      List({ space: 8, scroller: this.scroller }) {
        ForEach(this.messages, (m: ChatMessage, i: number) => {
          ListItem() {
            Row() {
              Text(ChatApi.bubbleText(m))
                .fontSize(m.role === 'reasoning' ? 12 : 14)
                .fontColor(m.role === 'user' ? '#0F1318' : (m.role === 'reasoning' ? '#8A94A6' : '#E6EAF0'))
                .padding(10)
                .backgroundColor(m.role === 'user' ? '#8AB4F8' : '#1B2027')
                .borderRadius(10)
                .constraintSize({ maxWidth: '88%' })
            }
            .width('100%')
            .justifyContent(m.role === 'user' ? FlexAlign.End : FlexAlign.Start)
          }
          .key(`${i}-${m.role}`)
        }, (m: ChatMessage, i: number) => `${i}-${m.role}`)
      }
      .layoutWeight(1)
      .padding({ left: 12, right: 12 })

      Row({ space: 8 }) {
        Button('图片')
          .height(42)
          .fontSize(12)
          .backgroundColor('#1B2027')
          .fontColor('#9AA4B2')
          .onClick(() => { this.pickImage(); })
        TextInput({ text: this.input, placeholder: this.pendingImages.length > 0 ? `已选 ${this.pendingImages.length} 张图片，补充说明…` : '说点什么…' })
          .layoutWeight(1)
          .height(42)
          .fontSize(14)
          .backgroundColor('#1B2027')
          .fontColor('#E6EAF0')
          .onChange((v: string) => { this.input = v; })
          .onSubmit(() => { this.send(); })
        Button(this.busy ? '生成中' : '发送')
          .height(42)
          .fontSize(14)
          .enabled(!this.busy && (this.input.trim().length > 0 || this.pendingImages.length > 0))
          .onClick(() => { this.send(); })
      }
      .padding(12)
    }
    .width('100%')
    .height('100%')
  }

  build() {
    Column() {
      if (this.showSettings) {
        this.settingsPanel()
      } else if (this.showTrain) {
        this.trainPanel()
      } else {
        this.chatPanel()
      }
    }
    .width('100%')
    .height('100%')
    .backgroundColor('#0F1318')
  }
}
