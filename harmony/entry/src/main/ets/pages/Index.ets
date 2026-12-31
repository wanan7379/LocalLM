import { ChatApi, ChatMessage } from '../common/ChatApi';
import { Config } from '../common/Config';
import photoAccessHelper from '@ohos.file.photoAccessHelper';
import fs from '@ohos.file.fs';
import util from '@ohos.util';

/**
 * 对话页：设置服务地址后即可与 LocalLM 的统一入口网关对话。
 * 鸿蒙端不做本地推理，只作为局域网里的客户端。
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
  /** 待发送图片（data URL），最多 3 张 */
  @State pendingImages: string[] = [];
  private scroller: Scroller = new Scroller();

  async connect(): Promise<void> {
    this.busy = true;
    this.status = '连接中…';
    const list = await ChatApi.models(this.baseUrl, this.apiKey);
    this.busy = false;
    if (list.length === 0) {
      this.status = '连接失败：检查地址、API Key 与局域网访问';
      return;
    }
    this.status = `已连接 · ${list.length} 个模型`;
    if (this.model === 'local') {
      this.model = list[0];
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
      const reply = await ChatApi.chat(this.baseUrl, this.apiKey, this.model, turns, this.webSearch);
      if (reply.reasoning.length > 0) {
        this.messages.push({ role: 'reasoning', content: reply.reasoning });
      }
      this.messages.push({ role: 'assistant', content: reply.content.length > 0 ? reply.content : '（空回复）' });
    } catch (e) {
      const msg = e instanceof Error ? e.message : `${e}`;
      this.messages.push({ role: 'assistant', content: `请求失败：${msg}` });
    } finally {
      this.busy = false;
      this.scroller.scrollEdge(Edge.Bottom);
    }
  }

  build() {
    Column() {
      Text('LocalLM')
        .fontSize(22)
        .fontWeight(FontWeight.Bold)
        .fontColor('#F2F4F8')
        .width('100%')
        .padding({ left: 16, top: 12, bottom: 4 })

      Text(this.status)
        .fontSize(12)
        .fontColor('#9AA4B2')
        .width('100%')
        .padding({ left: 16, bottom: 8 })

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
        Text('联网搜索')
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
      .padding({ left: 16, right: 16, bottom: 6 })

      Row({ space: 8 }) {
        TextInput({ text: this.model, placeholder: '模型名，如 qwen2.5-0.5b-instruct' })
          .layoutWeight(1)
          .height(36)
          .fontSize(12)
          .backgroundColor('#1B2027')
          .fontColor('#E6EAF0')
          .onChange((v: string) => { this.model = v; })
        TextInput({ text: this.apiKey, placeholder: 'API Key（可空）' })
          .layoutWeight(1)
          .height(36)
          .fontSize(12)
          .type(InputType.Password)
          .backgroundColor('#1B2027')
          .fontColor('#E6EAF0')
          .onChange((v: string) => { this.apiKey = v; })
      }
      .padding({ left: 12, right: 12, bottom: 8 })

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
    .backgroundColor('#0F1318')
  }
}
