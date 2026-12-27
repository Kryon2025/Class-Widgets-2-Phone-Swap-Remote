# -*- coding: utf-8 -*-
"""手机端 Java(ProtocolCodec) ↔ 电脑端 Python 协议（tests/protocol_ref.py，与插件 bridge/protocol.py 相同）互通测试。

运行：python tests/protocol_interop_phone.py
需要 JDK 的 javac/java（JAVA_HOME 或默认路径）。全部文件都放在临时目录。
"""
from __future__ import annotations

import json
import os
import shutil
import subprocess
import sys
import tempfile
from pathlib import Path

HERE = Path(__file__).resolve().parent
ROOT = HERE.parent
SRC_PKG = ROOT / 'src' / 'com' / 'kryon' / 'cw2phone'
sys.path.insert(0, str(HERE))
from protocol_ref import FrameDecoder, decode_payload, encode_frame, encode_messages  # noqa: E402

JAVA_HOME = Path(os.environ.get("JAVA_HOME") or r"C:\Program Files\Java\jdk-17.0.4")
JAVAC = str(JAVA_HOME / "bin" / "javac.exe") if (JAVA_HOME / "bin" / "javac.exe").is_file() else "javac"
JAVA = str(JAVA_HOME / "bin" / "java.exe") if (JAVA_HOME / "bin" / "java.exe").is_file() else "java"


def main() -> int:
    tmp = Path(tempfile.mkdtemp(prefix="cw2watch_interop_"))
    try:
        classes = tmp / "classes"; classes.mkdir()
        # javac 在中文路径下可能无法读取源文件：先复制到 ASCII 临时目录
        src = tmp / "src" / "com" / "kryon" / "cw2phone"; src.mkdir(parents=True)
        shutil.copyfile(SRC_PKG / "ProtocolCodec.java", src / "ProtocolCodec.java")
        probe_src = (HERE / "ProtocolProbe.java").read_text(encoding="utf-8").replace("com.kryon.cw2watch.ProtocolCodec", "com.kryon.cw2phone.ProtocolCodec"); (tmp / "src" / "ProtocolProbe.java").write_text(probe_src, encoding="utf-8")
        subprocess.run([JAVAC, "-J-Duser.language=en", "-J-Duser.country=US", "-encoding", "UTF-8", "-d", str(classes),
                        str(src / "ProtocolCodec.java"), str(tmp / "src" / "ProtocolProbe.java")], check=True)
        cp = str(classes)
        out = subprocess.run([JAVA, "-cp", cp, "ProtocolProbe", "selftest"], capture_output=True, text=True, encoding="utf-8", errors="replace")
        print(out.stdout.strip() or out.stderr.strip())
        if out.returncode != 0 or "SELFTEST OK" not in out.stdout:
            return 1

        messages = [
            {"t": "hello", "proto": 1, "device": "p-abc123", "name": "realme RMX5200", "token": ""},
            {"t": "res", "id": 3, "ok": True, "message": "已互换「语文」与「数学」 — 中文/emoji 🕐", "state": {"today": {"entries": [{"name": "物理", "color": "#ffb74d"}] * 8}}},
            {"t": "event", "event": "state", "state": {"days": [{"date": "2026-12-20", "weekdayName": "周日"}] * 5}},
            {"t": "pair", "device": "p-abc123", "name": "手机", "code": "123456"},
        ]
        # 1) Python 编码 → Java 解码
        (tmp / "messages.txt").write_text("\n".join(json.dumps(m, ensure_ascii=False, separators=(",", ":")) for m in messages) + "\n", encoding="utf-8", newline="\n")
        for chunk in (20, 7, 517):
            out = subprocess.run([JAVA, "-cp", cp, "ProtocolProbe", "encode", str(tmp), str(chunk)], capture_output=True, text=True, encoding="utf-8", errors="replace")
            assert out.returncode == 0, out.stdout + out.stderr
            # Java 编码的 chunks → Python 解码
            data = (tmp / "chunks.bin").read_bytes()
            decoder = FrameDecoder()
            pos = 0
            decoded = []
            while pos < len(data):
                n = int.from_bytes(data[pos:pos + 4], "big"); pos += 4
                chunk_bytes = data[pos:pos + n]; pos += n
                if chunk == 7:
                    assert n <= 7
                for payload in decoder.feed(chunk_bytes):
                    decoded.append(decode_payload(payload))
            assert decoded == messages, (chunk, decoded[:1])
            print(f"Java encode({chunk} byte chunks) -> Python decode: OK ({len(decoded)} messages)")

        # 2) Python 编码 → Java 解码（Chunk 长度由 Java FrameAssembler 自己累积）
        frame_bytes = b"".join(encode_frame(m) for m in messages)
        for chunk in (20, 3, 511):
            chunks = [frame_bytes[i:i + chunk] for i in range(0, len(frame_bytes), chunk)]
            with open(tmp / "chunks.bin", "wb") as fh:
                for c in chunks:
                    fh.write(len(c).to_bytes(4, "big")); fh.write(c)
            out = subprocess.run([JAVA, "-cp", cp, "ProtocolProbe", "decode", str(tmp)], capture_output=True, text=True, encoding="utf-8", errors="replace")
            assert out.returncode == 0, out.stdout + out.stderr
            got_lines = (tmp / "decoded.txt").read_text(encoding="utf-8").splitlines()
            got = [json.loads(line) for line in got_lines]
            assert got == messages, chunk
            print(f"Python encode -> Java decode({chunk} byte chunks): OK ({len(got)} messages)")
        print("INTEROP ALL OK")
        return 0
    finally:
        shutil.rmtree(tmp, ignore_errors=True)


if __name__ == "__main__":
    sys.exit(main())
