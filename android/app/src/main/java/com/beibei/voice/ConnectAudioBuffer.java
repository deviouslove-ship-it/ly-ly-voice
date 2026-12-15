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

    ArrayDeque<byte[]> takeSpeech() {
        ArrayDeque<byte[]> out = speechBytes >= minSpeechBytes
                ? new ArrayDeque<>(frames) : new ArrayDeque<>();
        clear();
        return out;
    }

    void clear() {
        frames.clear();
        speechBytes = bytes = quietAfterSpeech = 0;
    }
}
