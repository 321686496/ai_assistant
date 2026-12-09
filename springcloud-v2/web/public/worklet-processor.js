/**
 * AudioWorklet：48k/44.1k 降采样 → 16k PCM16，主线程按帧取走。
 * 通过 port.postMessage({type:'chunk', buffer:ArrayBuffer}) 输出。
 */
class PCMResampler extends AudioWorkletProcessor {
  constructor() {
    super();
    this.ratio = sampleRate / 16000;
    this.pos = 0; // 累积输入样本的小数指针
    this.pending = new Float32Array(0);
  }

  process(inputs) {
    const input = inputs[0];
    if (!input || !input[0]) return true;
    const ch = input[0];
    const out = new Int16Array(Math.ceil(ch.length / this.ratio) + 4);
    let o = 0;
    for (let i = 0; i < ch.length; i++) {
      // 线性插值降采样
      const idx = Math.floor(this.pos);
      if (idx >= ch.length) break;
      const frac = this.pos - idx;
      const s0 = ch[idx];
      const s1 = idx + 1 < ch.length ? ch[idx + 1] : s0;
      const v = s0 + (s1 - s0) * frac;
      out[o++] = Math.max(-1, Math.min(1, v)) * 32767;
      this.pos += this.ratio;
    }
    this.pos -= ch.length;
    if (this.pos < 0) this.pos = 0;
    if (o > 0) {
      this.port.postMessage({ type: "chunk", buffer: out.slice(0, o).buffer }, [out.slice(0, o).buffer]);
    }
    return true;
  }
}

registerProcessor("pcm-resampler", PCMResampler);
