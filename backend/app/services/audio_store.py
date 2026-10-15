"""流式 WAV 写入：占位 44 字节头 + 结束时补写真实长度。

- 帧数据直接 append，不驻留内存
- 每 PATCH_INTERVAL 秒顺带 patch 一次头，进程崩溃时最多丢 10 秒的头部正确性
"""
import struct
from pathlib import Path

PATCH_INTERVAL_SEC = 10.0


class WavWriter:
    def __init__(self, path: Path, sample_rate: int = 16000, channels: int = 1, sampwidth: int = 2):
        self.path = path
        self.sample_rate = sample_rate
        self.channels = channels
        self.sampwidth = sampwidth
        self.data_bytes = 0
        self._f = open(path, "wb")
        self._f.write(b"\x00" * 44)  # 占位头
        self._last_patch = 0.0

    def _header(self) -> bytes:
        byte_rate = self.sample_rate * self.channels * self.sampwidth
        block_align = self.channels * self.sampwidth
        return struct.pack(
            "<4sI4s4sIHHIIHH4sI",
            b"RIFF", 36 + self.data_bytes, b"WAVE",
            b"fmt ", 16, 1, self.channels, self.sample_rate,
            byte_rate, block_align, self.sampwidth * 8,
            b"data", self.data_bytes,
        )

    def write(self, frame: bytes) -> None:
        self._f.write(frame)
        self.data_bytes += len(frame)
        if self.data_bytes / (self.sample_rate * self.channels * self.sampwidth) - self._last_patch >= PATCH_INTERVAL_SEC:
            self.patch_header()
            self._last_patch = self.data_bytes / (self.sample_rate * self.channels * self.sampwidth)

    def patch_header(self) -> None:
        pos = self._f.tell()
        self._f.seek(0)
        self._f.write(self._header())
        self._f.seek(pos)

    def finish(self) -> int:
        """收尾补头并关闭，返回总字节数。幂等。"""
        if not self._f.closed:
            self.patch_header()
            self._f.close()
        return self.data_bytes

    def abort(self) -> None:
        """异常场景：尽力补头后关闭。"""
        try:
            self.finish()
        except Exception:
            pass
