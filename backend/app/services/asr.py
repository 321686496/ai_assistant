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

from ..config import get_settings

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
        settings = get_settings()
        try:
            import dashscope
            from dashscope.audio.asr import Recognition, RecognitionCallback, RecognitionResult

            if settings.dashscope_api_key:
                dashscope.api_key = settings.dashscope_api_key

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
                    model=settings.asr_model,
                    format="pcm",
                    sample_rate=self.sample_rate,
                    language_hints=settings.asr_language_hint_list or None,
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
