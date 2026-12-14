package com.beibei.voice;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Cao độ cơ bản (F0) bằng YIN rồi xếp người vừa gọi tên.
 *
 * Ngưỡng theo dải modal của tiếng nói (Titze, Traunmüller):
 * nam trưởng thành thường 85–155 Hz, nữ 165–255 Hz, trẻ em trước tuổi dậy thì
 * thường 250–450 Hz và có khi tới ~500 Hz.
 *   dưới 165 Hz → anh
 *   165–255 Hz   → chị
 *   trên 255 Hz  → bạn nhỏ
 * Không đủ khung hữu thanh, hoặc các khung không cùng một nhóm → unknown.
 * unknown không được đổi thành anh.
 *
 * YIN lấy đáy CMND đầu tiên dưới ngưỡng (lag nhỏ nhất), không lấy đỉnh tự tương
 * quan toàn cục. Đỉnh toàn cục hay rơi vào bội chu kỳ 2T/3T: giọng trẻ ~320 Hz
 * bị đọc thành ~160 Hz hoặc ~107 Hz rồi bị gọi là anh. Cửa lag phủ ~65–520 Hz
 * để giọng trẻ 400–500 Hz không bị đẩy ra ngoài (cửa cũ chỉ tới 400 Hz).
 */
public final class SpeakerPitch {
    public static final String ANH = "anh";
    public static final String CHI = "chị";
    public static final String BAN_NHO = "bạn nhỏ";
    public static final String UNKNOWN = "unknown";

    /** Dưới mức này là nam. 165 Hz là khe giữa trung bình nam (~120) và nữ (~210). */
    public static final double MALE_BELOW_HZ = 165;
    /** Trên mức này là trẻ em. 255 Hz là trần modal của nữ trưởng thành. */
    public static final double CHILD_ABOVE_HZ = 255;
    private static final double MIN_HZ = 70;
    private static final double MAX_HZ = 520;
    private static final double YIN_THRESHOLD = 0.15;
    private static final double YIN_CEILING = 0.20;

    private SpeakerPitch() {}

    public static final class Estimate {
        public final String address;
        public final double hz;
        public final int voicedFrames;

        public Estimate(String address, double hz, int voicedFrames) {
            this.address = address;
            this.hz = hz;
            this.voicedFrames = voicedFrames;
        }
    }

    public static boolean isCertain(String address) {
        return ANH.equals(address) || CHI.equals(address) || BAN_NHO.equals(address);
    }

    public static String addressForHz(double hz) {
        if (Double.isNaN(hz) || hz < MIN_HZ || hz > MAX_HZ) return UNKNOWN;
        if (hz < MALE_BELOW_HZ) return ANH;
        if (hz <= CHILD_ABOVE_HZ) return CHI;
        return BAN_NHO;
    }

    /**
     * PCM16 little-endian, cùng thứ tự byte với AudioRecord và vòng đệm gọi tên.
     */
    public static short[] pcm16le(byte[] pcm, int offset, int byteLength) {
        if (pcm == null || byteLength < 2 || offset < 0) return new short[0];
        int n = byteLength / 2;
        if (offset + n * 2 > pcm.length) n = Math.max(0, (pcm.length - offset) / 2);
        short[] x = new short[n];
        for (int i = 0; i < n; i++) {
            int idx = offset + i * 2;
            int lo = pcm[idx] & 0xff;
            int hi = pcm[idx + 1];
            x[i] = (short) ((hi << 8) | lo);
        }
        return x;
    }

    /**
     * Đoạn PCM mới nhất trong vòng đệm (pos = chỗ ghi tiếp, full = đã quay vòng).
     * maxBytes được làm tròn xuống số chẵn để không lệch mẫu 16-bit.
     */
    public static byte[] ringTail(byte[] ring, int pos, boolean full, int maxBytes) {
        if (ring == null || ring.length == 0 || maxBytes <= 0) return new byte[0];
        int total = full ? ring.length : Math.min(Math.max(pos, 0), ring.length);
        if ((total & 1) == 1) total--;
        if ((maxBytes & 1) == 1) maxBytes--;
        int n = Math.min(total, maxBytes);
        if (n <= 0) return new byte[0];
        byte[] out = new byte[n];
        int start = full ? Math.floorMod(pos - n, ring.length) : total - n;
        int first = Math.min(n, ring.length - start);
        System.arraycopy(ring, start, out, 0, first);
        if (first < n) System.arraycopy(ring, 0, out, first, n - first);
        return out;
    }

    public static Estimate classify(short[] samples, int sampleRate) {
        if (samples == null || sampleRate < 8000 || samples.length < sampleRate / 5) {
            return new Estimate(UNKNOWN, 0, 0);
        }
        int minLag = Math.max(2, (int) Math.floor(sampleRate / MAX_HZ));
        int maxLag = (int) Math.ceil(sampleRate / 65.0);
        int frame = Math.max(maxLag * 2, (sampleRate * 40) / 1000);
        if (frame <= maxLag) frame = maxLag + minLag + 1;
        int hop = Math.max(1, sampleRate / 100);
        if (samples.length < frame) return new Estimate(UNKNOWN, 0, 0);

        double maxRms = 0;
        for (int off = 0; off + frame <= samples.length; off += hop) {
            maxRms = Math.max(maxRms, rms(samples, off, frame));
        }
        // Dưới ~1% full-scale là nền phòng, không phải câu gọi tên.
        if (maxRms < 350) return new Estimate(UNKNOWN, 0, 0);
        double gate = Math.max(350, maxRms * 0.40);

        List<Double> pitches = new ArrayList<>();
        for (int off = 0; off + frame <= samples.length; off += hop) {
            if (rms(samples, off, frame) < gate) continue;
            double f0 = yin(samples, off, frame, sampleRate, minLag, maxLag);
            if (f0 >= MIN_HZ && f0 <= MAX_HZ) pitches.add(f0);
        }
        if (pitches.size() < 4) return new Estimate(UNKNOWN, 0, pitches.size());

        Collections.sort(pitches);
        double med = median(pitches);
        List<Double> folded = new ArrayList<>();
        for (double f : pitches) {
            double y = f;
            // Khung bị nhận một hoặc hai quãng tám thấp hơn trung vị thì kéo lên.
            // Không kéo khung cao xuống: trung vị thấp sai không được nuốt khung đúng.
            if (med > 0 && nearRatio(f * 2, med)) y = f * 2;
            else if (med > 0 && f * 3 <= MAX_HZ && nearRatio(f * 3, med)) y = f * 3;
            folded.add(y);
        }
        Collections.sort(folded);
        double med2 = median(folded);
        List<Double> kept = new ArrayList<>();
        for (double f : folded) {
            double ratio = med2 == 0 ? 0 : f / med2;
            // ±18%: ngữ điệu một câu gọi tên, vẫn tách bạch với lỗi quãng tám (×2).
            if (ratio >= 0.82 && ratio <= 1.22) kept.add(f);
        }
        if (kept.size() < 4 || kept.size() < pitches.size() * 0.6) {
            return new Estimate(UNKNOWN, med2, kept.size());
        }
        Collections.sort(kept);
        double hz = median(kept);
        return new Estimate(addressForHz(hz), hz, kept.size());
    }

    private static boolean nearRatio(double value, double target) {
        return target > 0 && Math.abs(value - target) / target <= 0.12;
    }

    private static double median(List<Double> sorted) {
        int n = sorted.size();
        if (n == 0) return Double.NaN;
        if ((n & 1) == 1) return sorted.get(n / 2);
        return 0.5 * (sorted.get(n / 2 - 1) + sorted.get(n / 2));
    }

    private static double rms(short[] x, int off, int len) {
        double e = 0;
        for (int i = 0; i < len; i++) {
            double s = x[off + i];
            e += s * s;
        }
        return Math.sqrt(e / len);
    }

    /**
     * F0 của một khung, hoặc NaN nếu không hữu thanh.
     * sampleRate là tốc độ của chính các mẫu này, không phải số HAL báo lệch.
     */
    private static double yin(short[] x, int off, int frame, int sampleRate, int minLag, int maxLag) {
        int window = frame - maxLag;
        if (window < 16) return Double.NaN;
        double mean = 0;
        for (int i = 0; i < frame; i++) mean += x[off + i];
        mean /= frame;
        double[] s = new double[frame];
        for (int i = 0; i < frame; i++) s[i] = x[off + i] - mean;

        double[] d = new double[maxLag + 1];
        for (int tau = 1; tau <= maxLag; tau++) {
            double sum = 0;
            for (int j = 0; j < window; j++) {
                double diff = s[j] - s[j + tau];
                sum += diff * diff;
            }
            d[tau] = sum;
        }
        double[] cmnd = new double[maxLag + 1];
        cmnd[0] = 1;
        double running = 0;
        for (int tau = 1; tau <= maxLag; tau++) {
            running += d[tau];
            cmnd[tau] = running == 0 ? 1 : d[tau] * tau / running;
        }

        int tau = -1;
        for (int t = minLag; t < maxLag; t++) {
            if (cmnd[t] < YIN_THRESHOLD) {
                while (t + 1 < maxLag && cmnd[t + 1] < cmnd[t]) t++;
                tau = t;
                break;
            }
        }
        if (tau < 0) {
            double best = YIN_CEILING;
            for (int t = minLag + 1; t < maxLag; t++) {
                if (cmnd[t] <= cmnd[t - 1] && cmnd[t] <= cmnd[t + 1] && cmnd[t] < best) {
                    best = cmnd[t];
                    tau = t;
                }
            }
        }
        if (tau < 0 || cmnd[tau] > YIN_CEILING) return Double.NaN;
        tau = preferFundamental(cmnd, tau, minLag, maxLag);
        if (cmnd[tau] > 0.30) return Double.NaN;

        double better = tau;
        if (tau > 1 && tau < maxLag) {
            double s0 = d[tau - 1];
            double s1 = d[tau];
            double s2 = d[tau + 1];
            double denom = s0 - 2 * s1 + s2;
            if (denom != 0) {
                double delta = 0.5 * (s0 - s2) / denom;
                if (delta > -1 && delta < 1) better = tau + delta;
            }
        }
        if (better < minLag) return Double.NaN;
        return sampleRate / better;
    }

    /**
     * Nếu lag đang chọn là bội của một chu kỳ ngắn hơn mà chu kỳ ngắn vẫn là
     * một đáy CMND rõ, lấy chu kỳ ngắn. Đây là lối thoát khi đáy đầu tiên
     * vừa nhỉnh trên ngưỡng còn bội 2T thì rất thấp (nữ/trẻ bị đọc thành nam).
     */
    private static int preferFundamental(double[] cmnd, int tau, int minLag, int maxLag) {
        int best = tau;
        for (int div = 2; div <= 3; div++) {
            int guess = best / div;
            if (guess <= minLag) continue;
            int radius = Math.max(2, guess / 40);
            int from = Math.max(minLag + 1, guess - radius);
            int to = Math.min(maxLag - 1, guess + radius);
            int local = -1;
            double localCm = 1;
            for (int t = from; t <= to; t++) {
                if (cmnd[t] <= cmnd[t - 1] && cmnd[t] <= cmnd[t + 1] && cmnd[t] < localCm) {
                    localCm = cmnd[t];
                    local = t;
                }
            }
            if (local >= 0 && localCm <= 0.22 && localCm <= cmnd[best] + 0.10) best = local;
        }
        return best;
    }
}
