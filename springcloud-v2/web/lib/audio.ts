/**
 * 麦克风采集：getUserMedia → AudioWorklet 降采样 16k PCM16 → 回调。
 * 帧大小由浏览器 render quantum 决定（约 128 样本@48k ≈ 2.7ms），
 * WS 层自动排队，服务端按流处理，无需严格 100ms 对齐。
 */
export interface MicRecorder {
  stop: () => Promise<void>;
}

export async function createRecorder(onChunk: (pcm: ArrayBuffer) => void): Promise<MicRecorder> {
  const stream = await navigator.mediaDevices.getUserMedia({
    audio: {
      channelCount: 1,
      echoCancellation: true,
      noiseSuppression: true,
      autoGainControl: true,
    },
  });
  const ctx = new AudioContext();
  await ctx.resume();
  const source = ctx.createMediaStreamSource(stream);
  await ctx.audioWorklet.addModule("/worklet-processor.js");
  const node = new AudioWorkletNode(ctx, "pcm-resampler");
  node.port.onmessage = (ev: MessageEvent) => {
    const data = ev.data as { type?: string; buffer?: ArrayBuffer } | null;
    if (data?.type === "chunk" && data.buffer) onChunk(data.buffer);
  };
  source.connect(node);
  const silent = ctx.createGain();
  silent.gain.value = 0; // Worklet 需要下游连接才被调度；零增益避免回声
  node.connect(silent);
  silent.connect(ctx.destination);

  return {
    async stop() {
      try {
        node.disconnect();
        source.disconnect();
        stream.getTracks().forEach((track) => track.stop());
        await ctx.close();
      } catch {
        /* noop */
      }
    },
  };
}
