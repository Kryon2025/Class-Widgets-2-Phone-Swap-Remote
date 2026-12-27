# -*- coding: utf-8 -*-
"""CW2 Watch 协议层：长度前缀帧 + 分片/重组。

本文件是测试用的电脑端 Python 协议参照实现，与手机端 Java（src/.../ProtocolCodec.java）必须保持一致：

    帧 = 4 字节大端无符号长度 N + N 字节 UTF-8 JSON

BLE 的 GATT write / notify 每次能携带的字节数受 MTU 限制，所以一个帧在 GATT 层
会被切成多个 chunk 顺序发送；接收端把 chunk 追加进缓冲区，再按上面的格式取出完整帧。
协议本身不依赖 BLE 库，方便单测。
"""
from __future__ import annotations

import json
import struct
from typing import Any, Iterable

PROTOCOL_VERSION = 1

# 手表广播时放在 Scan Response 里的设备名前缀（后接 4 位设备码）
DEVICE_NAME_PREFIX = "CW2-Watch"

# 128-bit 自定义 GATT 服务
SERVICE_UUID = "c7a20001-3d8e-4b5a-9f61-2a4e8c1d5b70"
# 电脑 → 手表（central 写 peripheral 的特征值）
RX_CHAR_UUID = "c7a20002-3d8e-4b5a-9f61-2a4e8c1d5b70"
# 手表 → 电脑（peripheral notify）
TX_CHAR_UUID = "c7a20003-3d8e-4b5a-9f61-2a4e8c1d5b70"
CCCD_UUID = "00002902-0000-1000-8000-00805f9b34fb"

HEADER = struct.Struct(">I")
DEFAULT_CHUNK = 20  # 未协商 MTU 时的最小值（ATT MTU 23 - 3）
MAX_FRAME_BYTES = 512 * 1024
MAX_CHUNK_BYTES = 512


class ProtocolError(ValueError):
    """帧格式错误（长度不合法、缓冲区损坏等）。"""


def encode_frame_bytes(payload: bytes) -> bytes:
    """给 JSON 字节加上 4 字节大端长度头。"""
    if len(payload) > MAX_FRAME_BYTES:
        raise ProtocolError(f"frame too large: {len(payload)} bytes")
    return HEADER.pack(len(payload)) + payload


def encode_frame(obj: dict[str, Any]) -> bytes:
    """把消息对象编码成一个完整帧。"""
    payload = json.dumps(obj, ensure_ascii=False, separators=(",", ":")).encode("utf-8")
    return encode_frame_bytes(payload)


def decode_payload(payload: bytes) -> dict[str, Any]:
    """解析一帧的 JSON 负载，必须是 JSON 对象。"""
    try:
        value = json.loads(payload.decode("utf-8"))
    except (UnicodeDecodeError, json.JSONDecodeError) as exc:
        raise ProtocolError(f"invalid json payload: {exc}") from exc
    if not isinstance(value, dict):
        raise ProtocolError("frame payload must be a JSON object")
    return value


def chunk_bytes(data: bytes, chunk_size: int = DEFAULT_CHUNK) -> list[bytes]:
    """把字节流切成 GATT 可发送的分片（chunk_size 至少 1）。"""
    size = max(1, min(int(chunk_size), MAX_CHUNK_BYTES))
    return [data[i:i + size] for i in range(0, len(data), size)] or [b""]


class FrameDecoder:
    """增量帧解码器：喂入任意长度的 GATT chunk，取出完整消息。

    用法::

        decoder = FrameDecoder()
        for payload in decoder.feed(chunk):
            message = decode_payload(payload)
    """

    def __init__(self, max_frame_bytes: int = MAX_FRAME_BYTES) -> None:
        self._max = max_frame_bytes
        self._buffer = bytearray()
        self.frames_decoded = 0
        self.bytes_received = 0

    @property
    def pending_bytes(self) -> int:
        """当前缓冲里尚未组成完整帧的字节数。"""
        return len(self._buffer)

    def reset(self) -> None:
        self._buffer.clear()

    def feed(self, data: bytes | bytearray | memoryview) -> list[bytes]:
        """追加一次 GATT 写入的数据，返回本次凑齐的所有帧负载。"""
        if data:
            self._buffer.extend(data)
            self.bytes_received += len(data)
        frames: list[bytes] = []
        while len(self._buffer) >= 4:
            length = HEADER.unpack_from(self._buffer, 0)[0]
            if length == 0:
                raise ProtocolError("empty frame")
            if length > self._max:
                self._buffer.clear()
                raise ProtocolError(f"frame length {length} exceeds limit {self._max}")
            total = 4 + length
            if len(self._buffer) < total:
                break
            frames.append(bytes(self._buffer[4:total]))
            del self._buffer[:total]
            self.frames_decoded += 1
        return frames


def encode_messages(messages: Iterable[dict[str, Any]], chunk_size: int = DEFAULT_CHUNK) -> list[bytes]:
    """把一批消息编码并切分成 GATT 分片列表。"""
    chunks: list[bytes] = []
    for message in messages:
        chunks.extend(chunk_bytes(encode_frame(message), chunk_size))
    return chunks


def describe_error(exc: BaseException) -> str:
    """异常转成给日志/设置页看的一行文字。"""
    text = str(exc).strip() or exc.__class__.__name__
    return f"{exc.__class__.__name__}: {text}"
