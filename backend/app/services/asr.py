"""阿里云 DashScope Paraformer 实时语音识别封装。

SDK（Recognition）是同步回调模型：
- 在独立 worker 线程中持有 Recognition 实例并消费音频队列
- 回调事件通过 loop.call_soon_threadsafe 单向投递回 asyncio 事件循环
- stop() 的阻塞语义全部发生在 worker 线程内，绝不阻塞事件循环
"""
import asyncio
import logging
import queue
import threading
import time
from dataclasses import dataclass, field
from typing import Any, Callable

from . import dbconfig

logger = logging.getLogger("asr")

# 事件类型：投递给 asyncio 侧
EV_OPEN = "open"
EV_PARTIAL = "partial"      # 中间结果
EV_SENTENCE = "sentence"    # 句尾确定结果
EV_ERROR = "error"
EV_COMPLETE = "complete"
EV_CLOSED = "closed"


@dataclass
class ASREvent:
    type: str
    text: str = ""
    begin_ms: int = 0
    end_ms: int = 0
    message: str = ""


def _apply_ws_endpoint(dashscope_mod: Any) -> None:
    """按后台配置覆盖 DashScope WebSocket 端点（下一场面试生效）。

    配置了 dashscope_base_url 则指向该地址（需 DashScope 协议兼容的网关），
    留空则回落 SDK 默认（官方 wss://dashscope.aliyuncs.com）。
    """
    ws_base = (dbconfig.cfg("dashscope_base_url") or "").strip()
    if ws_base:
        dashscope_mod.base_websocket_api_url = ws_base
    else:
        from dashscope.common import env as ds_env

        dashscope_mod.base_websocket_api_url = ds_env.base_websocket_api_url


@dataclass
class ASRWorker:
    """每个面试会话一个实例。start() 后调用 send_audio()；finish() 收尾。"""

    loop: asyncio.AbstractEventLoop
    out_queue: asyncio.Queue  # asyncio 侧消费 ASREvent

    sample_rate: int = 16000
    _audio_q: queue.Queue = field(default_factory=queue.Queue, init=False)
    _thread: threading.Thread | None = field(default=None, init=False)
    _started: bool = field(default=False, init=False)
    _stopping: bool = field(default=False, init=False)
    _fatal: bool = field(default=False, init=False)  # 401/403 等不可恢复错误，跳过重连

    MAX_RESTARTS = 3  # 识别流中断后的自动重建次数上限

    def start(self) -> None:
        self._thread = threading.Thread(target=self._run, name=f"asr-{id(self)}", daemon=True)
        self._thread.start()

    def send_audio(self, frame: bytes) -> None:
        # 未就绪/重连期间的帧先入队，恢复后统一补发（保证转写连续性）
        if not self._stopping:
            self._audio_q.put(frame)

    def finish(self) -> None:
        """请求收尾：清空队列、发哨兵；worker 内调用 recognition.stop()。"""
        self._stopping = True
        self._audio_q.put(None)

    # ---------- worker 线程 ----------
    def _run(self) -> None:  # pragma: no cover - 需要真实 SDK/网络，单测中 mock
        try:
            import dashscope
            from dashscope.audio.asr import Recognition, RecognitionCallback, RecognitionResult

            api_key = dbconfig.cfg("dashscope_api_key")
            if api_key:
                dashscope.api_key = api_key
            _apply_ws_endpoint(dashscope)

            worker = self

            class _Callback(RecognitionCallback):
                def on_open(self) -> None:
                    worker._post(ASREvent(EV_OPEN))

                def on_event(self, result: Any) -> None:
                    try:
                        sentence = result.get_sentence()
                        if not sentence or "text" not in sentence:
                            return
                        text = sentence.get("text", "")
                        begin = int(sentence.get("begin_time", 0) or 0)
                        end = int(sentence.get("end_time", 0) or 0)
                        if RecognitionResult.is_sentence_end(sentence):
                            worker._post(ASREvent(EV_SENTENCE, text=text, begin_ms=begin, end_ms=end))
                        else:
                            worker._post(ASREvent(EV_PARTIAL, text=text))
                    except Exception:  # noqa: BLE001
                        logger.exception("asr on_event parse failed")

                def on_error(self, message: Any) -> None:
                    # 注意：不能写 getattr(message, "message", str(message))——
                    # 默认值急切求值会触发 SDK 的 __str__ bug（缺 headers 属性），
                    # 异常会炸掉 SDK 接收线程并吞掉真实错误原因
                    try:
                        code = getattr(message, "code", None)
                        status = getattr(message, "status_code", None)
                        msg = getattr(message, "message", None)
                        text = str(msg or code or "未知 ASR 错误")
                        if str(status) in ("401", "403"):  # 鉴权失败，重连无意义
                            worker._fatal = True
                        logger.error("asr error: status=%s code=%s message=%s", status, code, msg)
                        worker._post(ASREvent(EV_ERROR, message=text))
                    except Exception:  # noqa: BLE001
                        logger.exception("asr on_error parse failed")
                        worker._post(ASREvent(EV_ERROR, message="语音识别服务返回错误"))

                def on_complete(self) -> None:
                    worker._post(ASREvent(EV_COMPLETE))

                def on_close(self) -> None:
                    worker._post(ASREvent(EV_CLOSED))

            def _create() -> Any:
                rec = Recognition(
                    model=dbconfig.cfg("asr_model"),
                    format="pcm",
                    sample_rate=self.sample_rate,
                    language_hints=dbconfig.cfg_list("asr_language_hints") or None,
                    callback=_Callback(),
                )
                rec.start()
                return rec

            recognition = _create()
            self._started = True

            while True:
                frame = self._audio_q.get()
                if frame is None:
                    break
                try:
                    recognition.send_audio_frame(frame)
                except Exception:  # noqa: BLE001
                    # 识别流已断（网络抖动/服务端断开）：自动重建，保证长面试可用
                    logger.exception("send_audio_frame failed, restarting asr")
                    self._started = False
                    recognition = None
                    if self._fatal:  # 鉴权类错误（401/403）：重连无意义，立即终止
                        worker._post(ASREvent(EV_ERROR, message="语音识别鉴权失败（401/403）：百炼 APIKey 未配置或无效。请到 管理后台→系统配置→「阿里云百炼 APIKey」填入有效 key，保存后下一场面试生效"))
                        while True:  # 丢弃积压帧
                            try:
                                if self._audio_q.get_nowait() is None:
                                    break
                            except queue.Empty:
                                break
                        break
                    restarted = False
                    for attempt in range(self.MAX_RESTARTS):
                        if self._stopping:
                            break
                        worker._post(ASREvent(EV_ERROR, message=f"语音识别连接中断，正在重连（{attempt + 1}/{self.MAX_RESTARTS}）…"))
                        time.sleep(min(2 * (attempt + 1), 5))
                        if self._stopping:
                            break
                        try:
                            recognition = _create()
                            self._started = True
                            restarted = True
                            break
                        except Exception:  # noqa: BLE001
                            logger.exception("asr restart failed (attempt %s)", attempt + 1)
                    if not restarted:
                        worker._post(ASREvent(EV_ERROR, message="语音识别已断开且重连失败，本次转写终止（录音仍在保存，结束后仍可生成复盘报告）"))
                        while True:  # 丢弃积压帧
                            try:
                                if self._audio_q.get_nowait() is None:
                                    break
                            except queue.Empty:
                                break
                        break
                    # 重连成功：_create 内 start() 触发 on_open → EV_OPEN 恢复前端状态

            self._started = False
            if recognition is not None:
                try:
                    recognition.stop()  # 阻塞直到 on_complete/on_error，仅在 worker 线程
                except Exception:  # noqa: BLE001
                    logger.exception("recognition.stop failed")
        except Exception as e:  # noqa: BLE001
            logger.exception("asr worker crashed")
            self._post(ASREvent(EV_ERROR, message=f"ASR 启动失败: {e}"))
        finally:
            self._post(ASREvent(EV_CLOSED))

    def _post(self, ev: ASREvent) -> None:
        self.loop.call_soon_threadsafe(self.out_queue.put_nowait, ev)


# ---------- REST 整段转写模式 ----------
# 适用于 OpenAI 兼容的 /v1/audio/transcriptions 接口（如自建 MaaS 平台）。
# 无流式增量：按静音切段积累音频，整段 POST 转写后以 EV_SENTENCE 事件返回。

def _rms(frame: bytes) -> float:
    """16bit PCM 帧的均方根幅值（0~32768），用于静音检测。"""
    import array

    n = len(frame) // 2
    if n == 0:
        return 0.0
    arr = array.array("h")
    arr.frombytes(frame[: n * 2])
    return (sum(x * x for x in arr) / n) ** 0.5


def _pcm_to_wav(frames: list[bytes], sample_rate: int) -> bytes:
    import io
    import wave

    buf = io.BytesIO()
    with wave.open(buf, "wb") as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(sample_rate)
        for f in frames:
            w.writeframes(f)
    return buf.getvalue()


class _Segmenter:
    """按静音把连续 PCM 帧切成段（线程内增量状态机）。

    静音超过 silence_sec 且段长 >= min_seg_sec 时切段；
    段长达到 max_seg_sec 强制切段；不足 min_seg_sec 的尾部丢弃（噪声过滤）。
    返回 (段帧列表, begin_ms, end_ms)，时间为累计音频时钟。
    """

    def __init__(
        self, sample_rate: int = 16000, silence_rms: float = 600.0,
        silence_sec: float = 0.8, max_seg_sec: float = 30.0, min_seg_sec: float = 0.5,
    ) -> None:
        self.sample_rate = sample_rate
        self.silence_rms = silence_rms
        self.silence_sec = silence_sec
        self.max_seg_sec = max_seg_sec
        self.min_seg_sec = min_seg_sec
        self.buf: list[bytes] = []
        self.sil = 0.0
        self.total_ms = 0

    def _total_sec(self) -> float:
        return sum(len(f) // 2 for f in self.buf) / self.sample_rate

    def feed(self, frame: bytes) -> list[tuple[list[bytes], int, int]]:
        dur_ms = round(len(frame) // 2 / self.sample_rate * 1000)
        self.total_ms += dur_ms
        self.buf.append(frame)
        if _rms(frame) < self.silence_rms:
            self.sil += dur_ms / 1000
        else:
            self.sil = 0.0
        total = self._total_sec()
        if (self.sil >= self.silence_sec and total >= self.min_seg_sec) or total >= self.max_seg_sec:
            out = self._emit()
            return [out] if out else []
        return []

    def flush(self) -> list[tuple[list[bytes], int, int]]:
        if self._total_sec() >= self.min_seg_sec:
            out = self._emit()
            return [out] if out else []
        self.buf = []
        return []

    def _emit(self) -> tuple[list[bytes], int, int] | None:
        chunk, self.buf, self.sil = self.buf, [], 0.0
        # 纯静音段直接丢弃：麦克风无声/未说话时不送转写，避免平台把静音转写成"嗯"
        if max((_rms(f) for f in chunk), default=0.0) < self.silence_rms:
            return None
        end_ms = self.total_ms
        begin_ms = end_ms - round(sum(len(f) // 2 for f in chunk) / self.sample_rate * 1000)
        return chunk, begin_ms, end_ms


_FILLER_CHARS = set("嗯呃啊哦噢唔唉诶哈嘿emmo")  # 语气填充词字符集

PARTIAL_INTERVAL_SEC = 2.0  # 说话中伪流式预览的转写间隔


def _is_filler(text: str) -> bool:
    """整段仅由语气填充词构成（如"嗯。"、"呃……啊"）视为无意义转写，不上屏。"""
    import re

    stripped = re.sub(r"[\s，。,.!！?？…、~～·]", "", text).lower()
    return bool(stripped) and all(ch in _FILLER_CHARS for ch in stripped)


@dataclass
class RestTranscriber:
    """REST 整段转写 ASR：与 ASRWorker 同接口（start/send_audio/finish + out_queue 事件）。"""

    loop: asyncio.AbstractEventLoop
    out_queue: asyncio.Queue

    sample_rate: int = 16000
    _audio_q: queue.Queue = field(default_factory=queue.Queue, init=False)
    _thread: threading.Thread | None = field(default=None, init=False)
    _stopping: bool = field(default=False, init=False)
    _fatal: bool = field(default=False, init=False)

    def start(self) -> None:
        self._thread = threading.Thread(target=self._run, name=f"asr-rest-{id(self)}", daemon=True)
        self._thread.start()

    def send_audio(self, frame: bytes) -> None:
        if not self._stopping:
            self._audio_q.put(frame)

    def finish(self) -> None:
        self._stopping = True
        self._audio_q.put(None)

    def _run(self) -> None:  # pragma: no cover - 线程体，转写与切句逻辑另有单测
        self._post(ASREvent(EV_OPEN))  # 立即就绪：REST 模式无需握手
        seg = _Segmenter(self.sample_rate)
        last_partial_ms = -1e9
        try:
            while True:
                frame = self._audio_q.get()
                if frame is None:
                    for chunk, b, e in seg.flush():
                        if not self._handle_segment(chunk, b, e):
                            break
                    break
                fatal = False
                for chunk, b, e in seg.feed(frame):
                    if not self._handle_segment(chunk, b, e):
                        fatal = True
                        break
                if fatal:
                    self._drain()
                    break
                # 伪流式预览：说话中每 PARTIAL_INTERVAL_SEC 秒把当前积累音频转写一次，
                # 以 asr_partial 推送前端实时显示；停顿定稿后由 utterance 替换。
                if (
                    seg.buf and seg._total_sec() >= 1.0
                    and seg.total_ms - last_partial_ms >= PARTIAL_INTERVAL_SEC * 1000
                ):
                    last_partial_ms = seg.total_ms
                    if not self._handle_partial(list(seg.buf)):
                        self._drain()
                        break
        except Exception as e:  # noqa: BLE001
            logger.exception("rest transcriber crashed")
            self._post(ASREvent(EV_ERROR, message=f"语音识别异常: {e}"))
        finally:
            self._post(ASREvent(EV_CLOSED))

    def _handle_partial(self, chunk: list[bytes]) -> bool:
        """说话中的预览转写（不定稿、不入库）。返回 False 表示鉴权失败应终止。"""
        try:
            text = self._transcribe_one(_pcm_to_wav(chunk, self.sample_rate))
        except RuntimeError as e:
            logger.warning("partial transcribe failed: %s", e)
            if self._fatal:
                self._post(ASREvent(EV_ERROR, message=str(e)))
                return False
            return True  # 网络抖动：预览失败静默，定稿时仍会转写
        except Exception as e:  # noqa: BLE001
            logger.debug("partial transcribe skipped: %s", e)
            return True
        if text and not _is_filler(text):
            self._post(ASREvent(EV_PARTIAL, text=text))
        return True

    def _handle_segment(self, chunk: list[bytes], begin_ms: int, end_ms: int) -> bool:
        """转写一段音频。返回 False 表示鉴权失败、应当终止。"""
        try:
            text = self._transcribe_one(_pcm_to_wav(chunk, self.sample_rate))
        except RuntimeError as e:
            logger.error("rest transcribe failed: %s", e)
            if self._fatal:
                self._post(ASREvent(EV_ERROR, message=str(e)))
                return False
            self._post(ASREvent(EV_ERROR, message=f"一段语音转写失败：{e}（后续段落继续尝试）"))
            return True
        if text and not _is_filler(text):
            self._post(ASREvent(EV_SENTENCE, text=text, begin_ms=begin_ms, end_ms=end_ms))
        return True

    def _transcribe_one(self, wav_bytes: bytes) -> str:
        """调用 OpenAI 兼容转写接口；复用 LLM 的平台地址与 Key。401/403 置 _fatal。"""
        import httpx

        base = (dbconfig.cfg("llm_base_url") or "").rstrip("/")
        key = dbconfig.cfg("llm_api_key")
        model = (dbconfig.cfg("asr_model") or "").strip()
        if not base or not key:
            self._fatal = True
            raise RuntimeError("REST 转写未配置：请到 管理后台→系统配置 填写 LLM 平台地址与 Key（REST 模式复用同一平台），保存后下一场面试生效")
        if not model:
            self._fatal = True
            raise RuntimeError("未配置转写模型：请到 管理后台→系统配置 设置「语音识别模型名」（如 qwen3-asr-flash-realtime）")

        url = f"{base}/audio/transcriptions"
        last_err: Exception | None = None
        for attempt in range(2):  # 网络抖动重试一次
            try:
                resp = httpx.post(
                    url,
                    headers={"Authorization": f"Bearer {key}"},
                    files={"file": ("seg.wav", wav_bytes, "audio/wav")},
                    data={"model": model},
                    timeout=60.0,
                )
                break
            except httpx.HTTPError as e:
                last_err = e
                if attempt == 0:
                    time.sleep(1)
        else:
            raise RuntimeError(f"转写请求失败：{last_err}")

        if resp.status_code in (401, 403):
            self._fatal = True
            raise RuntimeError(f"转写鉴权失败（{resp.status_code}）：平台 API Key 无效或无权限，请到 管理后台→系统配置 检查")
        if resp.status_code >= 400:
            raise RuntimeError(f"转写接口返回 HTTP {resp.status_code}")
        data = resp.json()
        return (data.get("text") or "").strip()

    def _drain(self) -> None:
        """终止后丢弃积压帧。"""
        while True:
            try:
                if self._audio_q.get_nowait() is None:
                    break
            except queue.Empty:
                break

    def _post(self, ev: ASREvent) -> None:
        self.loop.call_soon_threadsafe(self.out_queue.put_nowait, ev)


# 会话侧统一类型：两种 provider 任一
ASRClient = ASRWorker | RestTranscriber


def create_asr(loop: asyncio.AbstractEventLoop, out_queue: asyncio.Queue, sample_rate: int = 16000) -> ASRClient:
    """按后台配置创建语音识别客户端（下一场面试生效）。"""
    if (dbconfig.cfg("asr_provider") or "").strip() == "rest":
        return RestTranscriber(loop=loop, out_queue=out_queue, sample_rate=sample_rate)
    return ASRWorker(loop=loop, out_queue=out_queue, sample_rate=sample_rate)
