package com.kryon.cw2phone;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

/**
 * CW2 Watch BLE 协议（与电脑端 bridge/protocol.py 一一对应）。
 *
 *   GATT 服务 SERVICE_UUID：
 *     RX_CHAR_UUID  电脑(central) → 手机(peripheral) ：write（可 write with response）
 *     TX_CHAR_UUID  手机(peripheral) → 电脑(central) ：notify
 *     CCCD_UUID     订阅通知的描述符
 *
 *   帧 = 4 字节大端无符号长度 N + N 字节 UTF-8 JSON
 *   BLE 的每次 write / notify 只带一个分片，接收端用 FrameAssembler 增量重组。
 *
 * 本类不依赖 Android，可直接用 javac/java 做互通测试。
 */
public final class ProtocolCodec {
    public static final int PROTOCOL_VERSION = 1;
    public static final String SERVICE_UUID = "c7a20001-3d8e-4b5a-9f61-2a4e8c1d5b70";
    public static final String RX_CHAR_UUID = "c7a20002-3d8e-4b5a-9f61-2a4e8c1d5b70";
    public static final String TX_CHAR_UUID = "c7a20003-3d8e-4b5a-9f61-2a4e8c1d5b70";
    public static final String CCCD_UUID = "00002902-0000-1000-8000-00805f9b34fb";
    public static final String DEVICE_NAME_PREFIX = "CW2-Watch";
    public static final int MAX_FRAME_BYTES = 512 * 1024;
    public static final int DEFAULT_CHUNK = 20;

    private ProtocolCodec() {}

    /** 给 UTF-8 JSON 文本加上 4 字节大端长度头。 */
    public static byte[] encodeFrame(String json) {
        byte[] payload = json.getBytes(StandardCharsets.UTF_8);
        if (payload.length > MAX_FRAME_BYTES) {
            throw new IllegalArgumentException("frame too large: " + payload.length);
        }
        byte[] frame = new byte[4 + payload.length];
        frame[0] = (byte) ((payload.length >>> 24) & 0xFF);
        frame[1] = (byte) ((payload.length >>> 16) & 0xFF);
        frame[2] = (byte) ((payload.length >>> 8) & 0xFF);
        frame[3] = (byte) (payload.length & 0xFF);
        System.arraycopy(payload, 0, frame, 4, payload.length);
        return frame;
    }

    /** 按协商 MTU 把一帧切成 GATT 分片（chunkSize 至少 1，最多 512）。 */
    public static byte[][] chunk(byte[] data, int chunkSize) {
        int size = Math.max(1, Math.min(chunkSize, 512));
        if (data.length == 0) {
            return new byte[][] { new byte[0] };
        }
        int count = (data.length + size - 1) / size;
        byte[][] chunks = new byte[count][];
        for (int i = 0; i < count; i++) {
            int from = i * size;
            int len = Math.min(size, data.length - from);
            chunks[i] = new byte[len];
            System.arraycopy(data, from, chunks[i], 0, len);
        }
        return chunks;
    }

    /** 增量帧重组器。线程不安全：GattServer 的回调在同一 binder 线程中调用。 */
    public static final class FrameAssembler {
        private final byte[] header = new byte[4];
        private int headerLen = 0;
        private final ByteArrayOutputStream body = new ByteArrayOutputStream();
        private int bodyLen = -1;

        public void reset() {
            headerLen = 0;
            bodyLen = -1;
            body.reset();
        }

        /**
         * 喂入一段 GATT 数据，返回本次凑齐的所有完整 JSON 文本。
         * 帧长度非法时抛 IllegalArgumentException，并清空状态。
         */
        public java.util.List<String> feed(byte[] data) {
            java.util.ArrayList<String> out = new java.util.ArrayList<>();
            if (data == null) {
                return out;
            }
            int pos = 0;
            while (pos < data.length) {
                if (headerLen < 4) {
                    int need = 4 - headerLen;
                    int take = Math.min(need, data.length - pos);
                    System.arraycopy(data, pos, header, headerLen, take);
                    headerLen += take;
                    pos += take;
                    if (headerLen < 4) {
                        continue;
                    }
                    long len = ((long) (header[0] & 0xFF) << 24) | ((long) (header[1] & 0xFF) << 16)
                            | ((long) (header[2] & 0xFF) << 8) | (long) (header[3] & 0xFF);
                    if (len == 0 || len > MAX_FRAME_BYTES) {
                        reset();
                        throw new IllegalArgumentException("invalid frame length: " + len);
                    }
                    bodyLen = (int) len;
                    body.reset();
                }
                int need = bodyLen - body.size();
                int take = Math.min(need, data.length - pos);
                body.write(data, pos, take);
                pos += take;
                if (body.size() >= bodyLen) {
                    out.add(new String(body.toByteArray(), StandardCharsets.UTF_8));
                    headerLen = 0;
                    bodyLen = -1;
                    body.reset();
                }
            }
            return out;
        }
    }
}
