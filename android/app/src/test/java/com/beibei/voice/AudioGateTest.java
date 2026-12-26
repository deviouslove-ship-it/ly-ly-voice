package com.beibei.voice;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class AudioGateTest {
    @Test
    public void echoIsSilentUntilTheUserActuallyCutsIn() {
        double gate = AudioGate.noiseGate(100);
        assertTrue(AudioGate.echoCut(gate, 800) >= AudioGate.MODEL_ECHO_FLOOR);
        assertTrue(AudioGate.replaceWithSilence(true, false, 0, 400, 800, gate));
        // 1200–2000 là vọng loa M21, không phải người chen. Bản cũ từng gửi lên Gemini.
        assertTrue(AudioGate.replaceWithSilence(true, false, 1, 1200, 800, gate));
        assertTrue(AudioGate.replaceWithSilence(true, false, 0, 2000, 800, gate));
        assertFalse(AudioGate.replaceWithSilence(true, false, 1, 4000, 800, gate));
        assertFalse(AudioGate.replaceWithSilence(true, false, 0, 8000, 800, gate));
    }

    @Test
    public void greetingIsNotFlushedByAnEarlyInterrupt() {
        long start = 1_000_000L;
        assertFalse(AudioGate.flushOnInterrupt(false, start + 200, start + 800));
        assertTrue(AudioGate.flushOnInterrupt(false, start + 900, start + 800));
        assertTrue(AudioGate.flushOnInterrupt(true, start + 200, start + 800));
    }

    @Test
    public void storyInterruptionSurvivesAfterTheEchoBaselineRises() {
        double gate = AudioGate.noiseGate(100);
        // Vài giây loa: baseline ngồi trên vọng ~2000. Vọng vẫn bị thay im lặng,
        // lời nói đè loa (~3200) vẫn được gửi và vẫn nằm dưới ngưỡng chen đã kẹp.
        assertTrue(AudioGate.replaceWithSilence(true, false, 0, 2000, 2000, gate));
        assertFalse(AudioGate.replaceWithSilence(true, false, 0, 3200, 2000, gate));
        assertTrue(AudioGate.bargeLevel(2000) > 2000);
        assertTrue(AudioGate.bargeLevel(2000) <= 3400);
        assertTrue(AudioGate.echoCut(gate, 800) >= AudioGate.MODEL_ECHO_FLOOR);
    }

    @Test
    public void idleTimerIgnoresGatedNoise() {
        assertFalse(AudioGate.refreshIdle(false, false));
        assertTrue(AudioGate.refreshIdle(false, true));
        assertTrue(AudioGate.refreshIdle(true, false));
    }

    @Test
    public void admitsSofterVoiceOnlyOnCalibratedQuietRoute() {
        double gate = AudioGate.noiseGate(100);
        assertTrue(AudioGate.bargeCandidateLevel(1200, gate, true) <= 2200);
        assertTrue(AudioGate.bargeCandidateLevel(1200, gate, false) > 2200);
        assertTrue(AudioGate.bargeCandidateLevel(2000, gate, true) > 2200);
        assertTrue(AudioGate.bargeCandidateLevel(1400, gate, true) > 2000);
    }
    @Test public void quietVoiceGetsGainWithoutBoostingVeryQuietRoom() {
        assertTrue(AudioGate.wakeGain(200) > 1);
        assertTrue(AudioGate.wakeGain(110) == 1);
        assertTrue(AudioGate.noiseGate(100) < 260);
        assertTrue(AudioGate.echoCut(AudioGate.noiseGate(100), 1200) >= 2600);
    }

    @Test public void ambientNoiseFloorAdaptsBothWaysAndLiveGainLiftsFarFieldVoice() {
        double floor = 120.0;
        for (int i = 0; i < 200; i++) floor = AudioGate.adaptAmbientNoiseFloor(floor, 280.0);
        assertTrue("Noisy room floor should rise above 220", floor > 220.0);
        double steady = floor;
        assertTrue("Loud speech burst should not inflate floor",
                AudioGate.adaptAmbientNoiseFloor(steady, 2000.0) == steady);
        for (int i = 0; i < 200; i++) floor = AudioGate.adaptAmbientNoiseFloor(floor, 40.0);
        assertTrue("Quiet room floor should drop below 70", floor < 70.0);
        assertTrue("Far-field voice 145 RMS passes liveSpeechGate in quiet room",
                145.0 >= AudioGate.liveSpeechGate(floor));
        assertTrue("liveGain boosts distant speech above floor",
                AudioGate.liveGain(160.0, floor) > 2.0);
        assertTrue("liveGain does not boost pure room noise",
                AudioGate.liveGain(80.0, floor) == 1.0);
    }
    @Test public void quietVoiceBandPassesButFanRumbleDoesNot() {
        byte[] voice = tone(180, 180);
        byte[] fan = tone(55, 1900);
        assertTrue(AudioGate.hasSpeechBandEnergy(voice, voice.length));
        assertFalse(AudioGate.hasSpeechBandEnergy(fan, fan.length));
        assertFalse(AudioGate.hasSpeechBandEnergy(new byte[640], 640));
    }

    private static byte[] tone(int hz, int peak) {
        byte[] pcm = new byte[640];
        for (int i = 0; i < pcm.length / 2; i++) {
            int sample = (int) (peak * Math.sin(2 * Math.PI * hz * i / 16000));
            pcm[2*i] = (byte) sample;
            pcm[2*i+1] = (byte) (sample >> 8);
        }
        return pcm;
    }
    @Test public void commandAsrCanHearSofterVoiceWithoutAutomaticEchoBarge() {
        double gate = AudioGate.noiseGate(100);
        assertTrue(AudioGate.localCommandLevel(800, gate, true, true) < 1100);
        assertTrue(AudioGate.bargeCandidateLevel(800, gate, true) >= 1250);
        assertTrue(AudioGate.localCommandLevel(1600, gate, true, false) > 1600);
        assertTrue(AudioGate.localCommandLevel(800, gate, false, true) >= 2600);
        assertTrue(AudioGate.bargeCandidateLevel(800, gate, false) >= 3000);
    }
}
