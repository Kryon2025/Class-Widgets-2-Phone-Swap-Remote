import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import com.kryon.cw2watch.ProtocolCodec;

/**
 * 纯 Java 的协议互通测试探针（不需要 Android / org.json）：
 *   java ProtocolProbe selftest
 *   java ProtocolProbe encode <dir> <chunkSize>   // messages.txt(每行一条 JSON) → chunks.bin
 *   java ProtocolProbe decode <dir>               // chunks.bin → decoded.txt(每行一条 JSON)
 * 与 tests/protocol_interop_phone.py 配合，验证手机端 Java 与电脑端 Python 的帧格式完全一致。
 */
public final class ProtocolProbe {
    public static void main(String[] args) throws Exception {
        if (args.length < 1) throw new IllegalArgumentException("mode required");
        String mode = args[0];
        if ("selftest".equals(mode)) {
            selftest();
            return;
        }
        Path dir = Paths.get(args[1]);
        if ("encode".equals(mode)) {
            int chunkSize = args.length > 2 ? Integer.parseInt(args[2]) : 20;
            encode(dir, chunkSize);
        } else if ("decode".equals(mode)) {
            decode(dir);
        } else {
            throw new IllegalArgumentException("unknown mode " + mode);
        }
    }

    static void selftest() {
        ProtocolCodec.FrameAssembler asm = new ProtocolCodec.FrameAssembler();
        String a = "{\"t\":\"hello\",\"name\":\"OPPO Watch X2\"}";
        String b = "{\"t\":\"res\",\"message\":\"已互换「语文」与「数学」\"}";
        byte[] frame = ProtocolCodec.encodeFrame(a);
        if (frame.length != 4 + a.getBytes(StandardCharsets.UTF_8).length) throw new AssertionError("header length");
        List<String> got = new ArrayList<>();
        for (byte x : frame) got.addAll(asm.feed(new byte[]{x}));
        if (got.size() != 1 || !a.equals(got.get(0))) throw new AssertionError("byte-by-byte mismatch: " + got);
        byte[] fb = ProtocolCodec.encodeFrame(b);
        for (byte[] c : ProtocolCodec.chunk(fb, 7)) got.addAll(asm.feed(c));
        if (got.size() != 2 || !b.equals(got.get(1))) throw new AssertionError("chunked mismatch: " + got);
        // 先喂一帧的头部+1字节，再把剩下的半帧和第二个整帧一起喂进去：验证跨调用状态机
        byte[] fb2 = ProtocolCodec.encodeFrame(a);
        if (asm.feed(new byte[]{frame[0], frame[1], frame[2], frame[3], frame[4]}).size() != 0) throw new AssertionError("early frame");
        byte[] rest = new byte[frame.length - 5 + fb2.length];
        System.arraycopy(frame, 5, rest, 0, frame.length - 5);
        System.arraycopy(fb2, 0, rest, frame.length - 5, fb2.length);
        List<String> g2 = asm.feed(rest);
        if (g2.size() != 2) throw new AssertionError("combined mismatch: " + g2);
        // 非法长度
        boolean threw = false;
        try { asm.feed(new byte[]{0, 0, 0, 0}); } catch (IllegalArgumentException e) { threw = true; }
        if (!threw) throw new AssertionError("empty frame accepted");
        threw = false;
        try { asm.feed(new byte[]{0x7F, (byte)0xFF, (byte)0xFF, (byte)0xFF}); } catch (IllegalArgumentException e) { threw = true; }
        if (!threw) throw new AssertionError("oversize frame accepted");
        System.out.println("ProtocolProbe SELFTEST OK");
    }

    static void encode(Path dir, int chunkSize) throws Exception {
        List<String> lines = Files.readAllLines(dir.resolve("messages.txt"), StandardCharsets.UTF_8);
        try (DataOutputStream out = new DataOutputStream(new FileOutputStream(dir.resolve("chunks.bin").toFile()))) {
            for (String line : lines) {
                if (line.isEmpty()) continue;
                byte[] frame = ProtocolCodec.encodeFrame(line);
                for (byte[] c : ProtocolCodec.chunk(frame, chunkSize)) {
                    out.writeInt(c.length);
                    out.write(c);
                }
            }
        }
        System.out.println("encoded " + lines.size() + " messages");
    }

    static void decode(Path dir) throws Exception {
        ProtocolCodec.FrameAssembler asm = new ProtocolCodec.FrameAssembler();
        List<String> decoded = new ArrayList<>();
        try (DataInputStream in = new DataInputStream(new FileInputStream(dir.resolve("chunks.bin").toFile()))) {
            while (in.available() > 0) {
                int len = in.readInt();
                byte[] chunk = new byte[len];
                in.readFully(chunk);
                decoded.addAll(asm.feed(chunk));
            }
        }
        StringBuilder sb = new StringBuilder();
        for (String s : decoded) sb.append(s).append('\n');
        Files.write(dir.resolve("decoded.txt"), sb.toString().getBytes(StandardCharsets.UTF_8));
        System.out.println("decoded " + decoded.size() + " messages");
    }
}
