package com.beibei.voice;

/** Monotonic response monitor; silence alone never starts a timer. */
final class ResponseWatchdog {
    static final long STALL_MS = 45_000L;
    private long last = -1;
    synchronized void expect(long now) { last = now; }
    synchronized void progress(long now) { if (last >= 0) last = now; }
    synchronized boolean stalled(long now) { return last >= 0 && now - last >= STALL_MS; }
    synchronized void clear() { last = -1; }
}