package com.beibei.voice;

import java.util.ArrayDeque;
import java.util.Arrays;

/** PCM giữ trong RAM lúc mở socket. Gọi dưới cùng một lock với chuyển trạng thái SESSION. */
final class ConnectAudioBuffer {
    private final ArrayDeque<byte[]> frames = new ArrayDeque<>();
    private final int maxBytes;
    private final int prefixBytes;
    private final int minSpeechBytes;
    private int bytes;
    private int speechBytes;
    private int quietAfterSpeech;

    ConnectAudioBuffer(int maxBytes, int prefixBytes, int minSpeechBytes) {
        this.maxBytes = maxBytes;
        this.prefixBytes = prefixBytes;
        this.minSpeechBytes = minSpeechBytes;
    }

    boolean addAndReady(byte[] source, int length, boolean speech) {
        if (speech) quietAfterSpeech = 0;
        else if (speechBytes > 0) {
            quietAfterSpeech += Math.min(source.length, length) & ~1;
            if (quietAfterSpeech >= prefixBytes) clear();
        }
        add(source, length, speech);
        return speechBytes >= minSpeechBytes;
    }

    void add(byte[] source, int length, boolean speech) {
        int n = Math.min(source.length, length) & ~1;
        if (n <= 0) return;
        boolean leading = !speech && speechBytes == 0;
        int limit = leading ? prefixBytes : maxBytes;
        if (leading) {
            while (!frames.isEmpty() && bytes + n > limit) bytes -= frames.removeFirst().length;
        }
        n = Math.min(n, limit - bytes);
        if (n <= 0) return;
        frames.addLast(Arrays.copyOf(source, n));
        bytes += n;
        if (speech) speechBytes += n;
    }

    /**
     * Dùng trong lúc CONNECTING: bỏ các tiếng bật ngắn (như đuôi "ơi" sau "Ly Ly")
     * nếu sau đó là khoảng lặng; khi đã đủ minSpeechBytes thì giữ trọn câu hỏi
     * và ghi nhận lượng im lặng cuối để tránh chờ thêm 1 giây thừa lúc gửi lên Gemini.
     */
    boolean addConnectFrame(byte[] source, int length, boolean speech) {
        int n = Math.min(source.length, length) & ~1;
        if (speech) {
            quietAfterSpeech = 0;
        } else if (speechBytes > 0) {
            quietAfterSpeech += n;
            if (speechBytes < minSpeechBytes && quietAfterSpeech >= prefixBytes) {
                clear();
            }
        }
        add(source, length, speech);
        return speechBytes >= minSpeechBytes;
    }

    int trailingQuietBytes() {
        return speechBytes >= minSpeechBytes ? quietAfterSpeech : 0;
    }

    ArrayDeque<byte[]> takeSpeech() {
        ArrayDeque<byte[]> out = speechBytes >= minSpeechBytes
                ? new ArrayDeque<>(frames) : new ArrayDeque<>();
        clear();
        return out;
    }

    /** Gộp các khung 20ms thành các gói lớn hơn (vd 100ms) để giảm overhead JSON WebSocket. */
    ArrayDeque<byte[]> takeSpeechChunked(int chunkBytes) {
        ArrayDeque<byte[]> raw = takeSpeech();
        if (raw.isEmpty() || chunkBytes <= 0) return raw;
        int limit = chunkBytes & ~1;
        if (limit <= 0) return raw;
        ArrayDeque<byte[]> merged = new ArrayDeque<>();
        byte[] acc = new byte[limit];
        int pos = 0;
        while (!raw.isEmpty()) {
            byte[] f = raw.removeFirst();
            int off = 0;
            while (off < f.length) {
                int copy = Math.min(f.length - off, limit - pos);
                System.arraycopy(f, off, acc, pos, copy);
                pos += copy;
                off += copy;
                if (pos == limit) {
                    merged.addLast(acc);
                    acc = new byte[limit];
                    pos = 0;
                }
            }
        }
        if (pos > 0) merged.addLast(Arrays.copyOf(acc, pos));
        return merged;
    }

    void clear() {
        frames.clear();
        speechBytes = bytes = quietAfterSpeech = 0;
    }
}
