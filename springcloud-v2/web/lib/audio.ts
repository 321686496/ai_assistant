/**
 * 麦克风采集：getUserMedia → AudioWorklet 降采样 16k PCM16 → 回调。
 * 帧大小由浏览器 render quantum 决定（约 128 样本@48k ≈ 2.7ms），
 * WS 层自动排队，服务端按流处理，无需严格 100ms 对齐。
 */
export interface MicRecorder {
  stop: () => Promise<void>;
}

export async function createRecorder(onChunk: (pcm: ArrayBuffer) => void): Promise<MicRecorder> {
  if (!window.isSecureContext) {
    throw new Error("当前地址无法访问麦克风。请使用 HTTPS 打开网站；本机开发可使用 http://localhost。");
  }
  const mediaDevices = navigator.mediaDevices;
  if (typeof mediaDevices?.getUserMedia !== "function" ||
      typeof AudioContext !== "function" || typeof AudioWorkletNode !== "function") {
    throw new Error("当前浏览器不支持网页录音，请使用最新版 Chrome、Edge 或 Firefox 打开。");
  }

  let stream: MediaStream;
  try {
    stream = await mediaDevices.getUserMedia({
      audio: {
        channelCount: 1,
        echoCancellation: true,
        noiseSuppression: true,
        autoGainControl: true,
      },
    });
  } catch (error) {
    const name = error instanceof Error ? error.name : "";
    if (name === "NotAllowedError" || name === "SecurityError") {
      throw new Error("麦克风访问未获授权。请在浏览器和系统权限设置中允许访问麦克风，再重试。");
    }
    if (name === "NotFoundError") {
      throw new Error("未检测到麦克风。请连接或启用麦克风后重试。");
    }
    if (name === "NotReadableError" || name === "AbortError") {
      throw new Error("无法使用麦克风。请检查设备是否被其他应用占用，再重试。");
    }
    throw new Error("无法获取麦克风音频，请检查设备和权限后重试。");
  }

  let ctx: AudioContext | undefined;
  let node: AudioWorkletNode | undefined;
  let stopped = false;
  async function stop() {
    if (stopped) return;
    stopped = true;
    if (node) node.port.onmessage = null;
    stream.getTracks().forEach((track) => track.stop());
    if (ctx && ctx.state !== "closed") await ctx.close().catch(() => {});
  }

  try {
    ctx = new AudioContext();
    await ctx.resume();
    const source = ctx.createMediaStreamSource(stream);
    await ctx.audioWorklet.addModule(`${process.env.NEXT_PUBLIC_BASE_PATH ?? ""}/worklet-processor.js`);
    node = new AudioWorkletNode(ctx, "pcm-resampler");
    node.port.onmessage = (ev: MessageEvent) => {
      const data = ev.data as { type?: string; buffer?: ArrayBuffer } | null;
      if (data?.type === "chunk" && data.buffer) onChunk(data.buffer);
    };
    source.connect(node);
    const silent = ctx.createGain();
    silent.gain.value = 0; // Worklet 需要下游连接才被调度；零增益避免回声
    node.connect(silent);
    silent.connect(ctx.destination);
    return { stop };
  } catch {
    await stop();
    throw new Error("录音组件初始化失败，请刷新页面后重试。");
  }
}
