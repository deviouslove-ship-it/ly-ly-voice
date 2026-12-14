package com.beibei.voice;

import org.junit.Test;

import java.util.Random;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

public class SpeakerPitchTest {
    @Test
    public void thresholdsSplitMaleFemaleAndChild() {
        assertEquals(SpeakerPitch.ANH, SpeakerPitch.addressForHz(110));
        assertEquals(SpeakerPitch.ANH, SpeakerPitch.addressForHz(164.9));
        assertEquals(SpeakerPitch.CHI, SpeakerPitch.addressForHz(165));
        assertEquals(SpeakerPitch.CHI, SpeakerPitch.addressForHz(210));
        assertEquals(SpeakerPitch.CHI, SpeakerPitch.addressForHz(255));
        assertEquals(SpeakerPitch.BAN_NHO, SpeakerPitch.addressForHz(255.1));
        assertEquals(SpeakerPitch.BAN_NHO, SpeakerPitch.addressForHz(320));
        assertEquals(SpeakerPitch.BAN_NHO, SpeakerPitch.addressForHz(450));
        assertEquals(SpeakerPitch.UNKNOWN, SpeakerPitch.addressForHz(50));
        assertEquals(SpeakerPitch.UNKNOWN, SpeakerPitch.addressForHz(600));
        assertEquals(SpeakerPitch.UNKNOWN, SpeakerPitch.addressForHz(Double.NaN));
    }

    @Test
    public void sineAndGlottalAtRealRates() {
        int[] rates = {16000, 44100, 48000};
        double[] hz = {110, 210, 320};
        for (int rate : rates) {
            for (double f0 : hz) {
                assertClass(f0, rate, sine(f0, rate, 0.8, 12000));
                assertClass(f0, rate, glottal(f0, rate, 0.8));
            }
        }
    }

    @Test
    public void highChildPitchIsNotFoldedIntoMale() {
        // Cửa lag cũ dừng ở 400 Hz (lag 40 @ 16 kHz) nên 450 Hz rơi xuống bội chu kỳ.
        assertClass(450, 16000, sine(450, 16000, 0.8, 12000));
        assertClass(450, 16000, glottal(450, 16000, 0.8));
        assertClass(320, 16000, saw(320, 16000, 0.8));
    }

    @Test
    public void sampleRateIsPartOfThePitchMath() {
        short[] childAt48k = sine(320, 48000, 0.8, 12000);
        SpeakerPitch.Estimate right = SpeakerPitch.classify(childAt48k, 48000);
        assertEquals(describe(320, right), SpeakerPitch.BAN_NHO, right.address);
        // Cùng byte mà tính như 16 kHz thì chu kỳ 150 mẫu thành ~107 Hz → anh.
        SpeakerPitch.Estimate wrong = SpeakerPitch.classify(childAt48k, 16000);
        assertEquals(describe(107, wrong), SpeakerPitch.ANH, wrong.address);
    }

    @Test
    public void silenceOrTooShortIsUnknownNotAnh() {
        SpeakerPitch.Estimate quiet = SpeakerPitch.classify(new short[16000], 16000);
        assertEquals(SpeakerPitch.UNKNOWN, quiet.address);
        assertNotEquals(SpeakerPitch.ANH, quiet.address);
        short[] brief = sine(320, 16000, 0.1, 12000);
        assertEquals(SpeakerPitch.UNKNOWN, SpeakerPitch.classify(brief, 16000).address);
    }

    @Test
    public void wakeWordAtTheEndIsNotPulledDownBySilence() {
        short[] buf = new short[16000];
        short[] tone = glottal(320, 16000, 0.5);
        System.arraycopy(tone, 0, buf, buf.length - tone.length, tone.length);
        SpeakerPitch.Estimate e = SpeakerPitch.classify(buf, 16000);
        assertEquals(describe(320, e), SpeakerPitch.BAN_NHO, e.address);
    }

    @Test
    public void pcm16leRoundTripIncludingNegatives() {
        short[] src = {0, 1, -1, 32767, -32768, 16000, -4000};
        byte[] raw = new byte[src.length * 2];
        for (int i = 0; i < src.length; i++) {
            raw[i * 2] = (byte) (src[i] & 0xff);
            raw[i * 2 + 1] = (byte) ((src[i] >> 8) & 0xff);
        }
        assertArrayEquals(src, SpeakerPitch.pcm16le(raw, 0, raw.length));
    }

    @Test
    public void ringTailIsTheNewestAudioNotTheOldest() {
        byte[] ring = new byte[10];
        for (int i = 0; i < 10; i++) ring[i] = (byte) i;
        assertArrayEquals(new byte[]{2, 3, 4, 5},
                SpeakerPitch.ringTail(ring, 6, false, 4));
        assertArrayEquals(new byte[]{6, 7, 8, 9},
                SpeakerPitch.ringTail(ring, 0, true, 4));
        // pos 4: thứ tự thời gian 4,5,6,7,8,9,0,1,2,3 — bốn mẫu mới nhất là 0..3.
        assertArrayEquals(new byte[]{0, 1, 2, 3},
                SpeakerPitch.ringTail(ring, 4, true, 4));
    }

    private static void assertClass(double expectedHz, int sampleRate, short[] samples) {
        SpeakerPitch.Estimate e = SpeakerPitch.classify(samples, sampleRate);
        assertEquals(sampleRate + " Hz signal " + expectedHz + " → " + describe(expectedHz, e),
                SpeakerPitch.addressForHz(expectedHz), e.address);
        assertTrue("measured " + e.hz + " vs " + expectedHz,
                Math.abs(e.hz - expectedHz) / expectedHz < 0.08);
        assertTrue(e.voicedFrames >= 4);
    }

    private static String describe(double expected, SpeakerPitch.Estimate e) {
        return "expected " + expected + " measured " + e.hz + " frames " + e.voicedFrames
                + " address " + e.address;
    }

    private static short[] sine(double hz, int sampleRate, double seconds, int amp) {
        int n = (int) Math.round(sampleRate * seconds);
        short[] x = new short[n];
        for (int i = 0; i < n; i++) {
            double s = Math.sin(2 * Math.PI * hz * i / sampleRate);
            x[i] = (short) Math.max(-32767, Math.min(32767, Math.round(s * amp)));
        }
        return x;
    }

    /** Xung thanh quản Rosenberg + một chút nhiễu, dễ gây lỗi bội chu kỳ với tự tương quan. */
    private static short[] glottal(double hz, int sampleRate, double seconds) {
        int n = (int) Math.round(sampleRate * seconds);
        short[] x = new short[n];
        Random rng = new Random(1);
        double phase = 0;
        double inc = hz / sampleRate;
        for (int i = 0; i < n; i++) {
            double p = phase;
            double g;
            if (p < 0.5) {
                double q = p / 0.5;
                g = Math.sin(Math.PI * q / 2);
            } else {
                double q = (p - 0.5) / 0.5;
                g = Math.cos(Math.PI * q / 2);
                g = g * g;
            }
            double s = g * 0.85 + rng.nextGaussian() * 0.015;
            if (s > 1) s = 1;
            if (s < -1) s = -1;
            x[i] = (short) (s * 14000);
            phase += inc;
            if (phase >= 1) phase -= 1;
        }
        return x;
    }

    private static short[] saw(double hz, int sampleRate, double seconds) {
        int n = (int) Math.round(sampleRate * seconds);
        short[] x = new short[n];
        for (int i = 0; i < n; i++) {
            double p = (i * hz / sampleRate) % 1.0;
            x[i] = (short) ((2 * p - 1) * 12000);
        }
        return x;
    }
}
