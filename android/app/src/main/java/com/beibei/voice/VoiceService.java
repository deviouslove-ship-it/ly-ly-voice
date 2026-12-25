package com.beibei.voice;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.AudioTrack;
import android.media.MediaRecorder;
import android.media.audiofx.AcousticEchoCanceler;
import android.media.audiofx.NoiseSuppressor;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.os.PowerManager;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.util.Base64;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;
import org.vosk.Model;
import org.vosk.Recognizer;
import org.vosk.android.StorageService;

import java.io.ByteArrayOutputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import com.beibei.voice.VoiceControls.State;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;
import okio.ByteString;

/**
 * Trái tim của Ly Ly Voice:
 * - Nghe từ khóa "Ly Ly ơi" trên máy bằng Vosk (offline, màn hình tắt vẫn nghe).
 * - Khi được gọi: xin token tạm thời từ Vercel, nối thẳng Gemini Live trò chuyện hai chiều.
 * - Đến giờ nhắc: đọc lời nhắc bằng giọng máy, nghe anh xác nhận (biết rồi / hoãn 5 phút),
 *   không phản hồi thì nhắc lại tối đa 3 lần, ghi nhật ký local.
 */
public class VoiceService extends Service {
    public static final String ACTION_START_LISTEN = "com.beibei.voice.START_LISTEN";
    public static final String ACTION_STOP = "com.beibei.voice.STOP";
    public static final String ACTION_END_TALK = "com.beibei.voice.END_TALK";
    public static final String ACTION_UPDATE_MIC = "com.beibei.voice.UPDATE_MIC";
    public static final String ACTION_REMINDERS_CHANGED = "com.beibei.voice.REMINDERS_CHANGED";
    public static final String ACTION_TALK = "com.beibei.voice.TALK";
    public static final String ACTION_REMIND = "com.beibei.voice.REMIND";
    public static final String ACTION_ACK = "com.beibei.voice.ACK";
    public static final String ACTION_SNOOZE = "com.beibei.voice.SNOOZE";
    public static final String ACTION_STATUS = "com.beibei.voice.STATUS";

    private static final String TAG = "LyLyVoice";
    private static final int NOTIF_ID = 1001;
    private static final String CHANNEL = "beibei";
    private static final int SAMPLE_RATE = 16000;
    private static final long CONFIRM_WINDOW_MS = 25_000;
    private static final int MAX_REMIND_REPEATS = 3;
    private static final long CONNECT_TIMEOUT_MS = 12_000L;
    /** Câu chào vừa ra loa: vọng micro chưa được tính là chen lời. */
    private static final long BARGE_GUARD_MS = 800L;
    private static final int PCM_BATCH_BYTES = SAMPLE_RATE * 2 * 80 / 1000;     // 80ms
    private static final int CONNECT_CHUNK_BYTES = SAMPLE_RATE * 2 * 100 / 1000; // 100ms
    private static final int SPEECH_HANGOVER_FRAMES = 12;                       // 240ms
    private static final int STORY_CONTINUE_LOW_WATER_BYTES = 24_000 * 2 * 4;   // 4s
    private static final String CHANNEL_ALERT = "beibei_alert";
    private static final int NOTIF_FACE = 1003;
    private static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");

    public static volatile State state = State.STOPPED;
    public static volatile String lastStatus = "Chưa bật";
    public static volatile String lastTranscript = "";
    /** Biên độ tiếng đang phát (0..1) để miệng Ly Ly cử động khớp tiếng. */
    public static volatile float mouthLevel = 0f;
    /** Biên độ giọng người nói vào micro (0..1) để vòng sóng nghe phản hồi theo giọng. */
    public static volatile float micLevel = 0f;
    /** True khi Ly Ly đang suy nghĩ / gọi công cụ (think_deep, tra trí nhớ, lịch nhắc). */
    public static volatile boolean isThinking = false;
    public static volatile boolean ttsSpeakingPublic = false;
    /** Gợi ý giọng người vừa gọi tên: "anh", "chị", "bạn nhỏ", hoặc "unknown". */
    public static volatile String speakerAddress = "";
    public static volatile double speakerPitchHz = 0;
    public static volatile String micInfo = "Micro: chưa rõ";
    public static volatile boolean bluetoothSpeakerMode = false;
    private final byte[] recentPcm = new byte[16000 * 2 * 3]; // 3 giây PCM16 16kHz
    private int recentPos = 0;
    private boolean recentFull = false;

    private final Handler main = new Handler(Looper.getMainLooper());
    // Unpack can return an owned native object even after cancellation. Always drain and close it.
    private final Handler modelResult = new Handler(Looper.getMainLooper());
    private SharedPreferences prefs;
    private Model model;
    private static volatile VoiceService currentInstance;
    private volatile boolean shuttingDown;
    private volatile boolean audioReady;
    private boolean modelLoading;
    static volatile boolean sessionInputOpen;
    private boolean audioStarting;
    private volatile boolean recoveringCapture;
    private long lastCaptureRecoveryAt;
    private int captureRecoveryAttempts;
    private volatile boolean micChangePending;
    private final Runnable syncTick = this::syncLoop;
    private Recognizer recognizer;        // nghe gọi tên, ngữ pháp giới hạn cụm kích hoạt
    private Recognizer confirmRecognizer; // nghe xác nhận nhắc lịch, ngữ pháp giới hạn
    private int reportedCaptureRate = SAMPLE_RATE;
    private double smoothGain = 1.0;
    private double smoothLiveGain = 1.0;
    private volatile int speechHangoverFrames = 0;
    private final ByteArrayOutputStream pcmBatch = new ByteArrayOutputStream(PCM_BATCH_BYTES);
    private final StringBuilder userTurnText = new StringBuilder();
    private final StringBuilder modelTurnText = new StringBuilder();
    private final StoryPlayback story = new StoryPlayback();
    // Assigned when the first input transcription fragment arrives. A barge-in invalidates it.
    private int storyInputTicket = -1;
    private volatile int storyRecoveryTicket;
    private final ResponseWatchdog responseWatchdog = new ResponseWatchdog();
    private volatile long connectStartedAt;
    private volatile long firstSpeechAt;
    /** Phiên đang nối có khôi phục hội thoại cũ hay không. */
    private volatile boolean connectingIsResume = false;
    private volatile AudioRecord recorder;
    private Thread audioThread;
    private volatile boolean audioRunning = false;
    private TextToSpeech tts;
    private volatile boolean ttsReady = false;
    private PowerManager.WakeLock wakeLock;

    // Phiên Gemini Live
    private OkHttpClient http;
    private volatile WebSocket ws;
    private final Object connectAudioLock = new Object();
    private volatile boolean wakePending;
    // Giữ tối đa 6 giây PCM khi kết nối chậm; bỏ qua các tiếng bật ngắn <350ms (như đuôi "ơi").
    private final ConnectAudioBuffer connectAudio = new ConnectAudioBuffer(
            SAMPLE_RATE * 2 * 6, SAMPLE_RATE * 2 / 5, SAMPLE_RATE * 2 * 350 / 1000);
    private volatile boolean setupComplete = false;
    private final WakeTurnGate wakeTurn = new WakeTurnGate(1_800L, 4_500L);
    private final Runnable sleepWhenIdle = this::checkSessionIdle;
    private volatile boolean firstAddressedTurn;
    private volatile boolean quietEnding;
    private volatile boolean reconnectWithoutGreeting;
    private boolean userActivityConfirmed;
    private volatile boolean endAfterTurn = false;
    private volatile AudioTrack track;
    private final LinkedBlockingQueue<byte[]> playQueue = new LinkedBlockingQueue<>();
    private Thread playThread;
    private volatile int playGen;
    private volatile boolean flushPlaybackRequested;
    private int queuedPlaybackBytes;
    private static final int MAX_PLAYBACK_BYTES = 24_000 * 2 * 120;
    private volatile byte[] pendingPitchPcm;
    private volatile int pendingPitchRate = SAMPLE_RATE;
    private volatile String pendingRecentContext = "";
    private volatile CompletableFuture<Void> prepFuture;

    // Lời nhắc đang xử lý
    private Db.Reminder currentReminder;
    private long currentLogId = -1;
    private int remindRepeat = 0;
    private volatile boolean ttsSpeaking = false;
    private volatile boolean confirmListening;
    static volatile boolean reminderActionsReady;
    private int remindGen = 0;
    private boolean reminderResolved;
    private long utteranceSequence;
    private String activeUtterance = "";
    private final Object audioLock = new Object();
    private AcousticEchoCanceler echoCanceler;
    private volatile boolean captureAecVerified;
    private volatile boolean cachedBuiltInAecRoute;
    private volatile boolean bluetoothScoActive;
    private NoiseSuppressor noiseSuppressor;
    private volatile int sessionGen = 0;
    private String resumeHandle;
    private int reconnectAttempts = 0;
    private volatile boolean sessionEndRequested = false;
    private volatile boolean pendingTalk = false;
    private volatile boolean resetRecognizers = false;
    private boolean resumeLiveAfterReminder = false;
    private final ArrayDeque<Long> reminderQueue = new ArrayDeque<>();
    private boolean audioRouteOverridden = false;
    private int savedAudioMode = AudioManager.MODE_NORMAL;
    private boolean savedSpeakerphone = false;
    private android.media.AudioFocusRequest audioFocus;
    private boolean vietnameseTts = false;
    private int ttsGen = 0;
    private PowerManager.WakeLock screenLock;

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public void onCreate() {
        super.onCreate();
        currentInstance = this;
        // Giờ mặc định GMT+7 cho mọi tính toán lịch, tránh sai giờ khi máy đặt vùng khác.
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("Asia/Ho_Chi_Minh"));
        prefs = getSharedPreferences("beibei", MODE_PRIVATE);
        http = new OkHttpClient.Builder()
                .pingInterval(20, TimeUnit.SECONDS)
                .readTimeout(0, TimeUnit.MILLISECONDS)
                .build();
        createChannel();
        initTts();
        main.postDelayed(syncTick, 5000);
    }

    private void syncLoop() {
        if (shuttingDown) return;
        syncRemindersFromVercel();
        syncMemorySeed();
        main.postDelayed(syncTick, 15 * 60 * 1000L);
    }

    /** Trí nhớ bổ sung anh dặn Bei Bei ghi trên Vercel, đồng bộ về máy. */
    private void syncMemorySeed() {
        String base = ServerAddress.resolve(prefs.getString("vercel_url", ""));
        String secret = prefs.getString("device_secret", "").trim();
        if (shuttingDown || secret.isEmpty() || !ServerAddress.isValidHttpsBase(base)) return;
        final String url = base + "/api/memory-seed";
        new Thread(() -> {
            try {
                okhttp3.OkHttpClient syncHttp = http.newBuilder()
                        .readTimeout(20, TimeUnit.SECONDS)
                        .callTimeout(30, TimeUnit.SECONDS)
                        .build();
                okhttp3.Request req = new okhttp3.Request.Builder().url(url)
                        .header("x-device-secret", secret).build();
                try (okhttp3.Response resp = syncHttp.newCall(req).execute()) {
                    if (shuttingDown || !resp.isSuccessful() || resp.body() == null) return;
                    JSONArray arr = new JSONObject(resp.body().string())
                            .optJSONArray("memories");
                    if (arr == null) return;
                    int added = 0;
                    for (int i = 0; i < arr.length(); i++) {
                        if (shuttingDown) return;
                        JSONObject o = arr.getJSONObject(i);
                        String content = o.optString("content", "").trim();
                        if (content.isEmpty()) continue;
                        String extId = o.optString("id", "seed" + i);
                        if (Db.get(this).hasMemoryExternalId(extId)) continue;
                        String emb = fetchEmbedding(content);
                        long id = Db.get(this).addMemory(
                                o.optString("person", "gia_dinh"),
                                o.optString("type", "hieu_biet"),
                                content, emb, "vercel", extId);
                        if (id > 0) added++;
                    }
                    if (added > 0) Log.i(TAG, "Đồng bộ trí nhớ bổ sung: " + added + " mục");
                }
            } catch (Exception e) {
                Log.w(TAG, "Đồng bộ trí nhớ lỗi", e);
            }
        }, "beibei-memory-sync").start();
    }

    /** Lịch nhắc quản lý trên Vercel; máy tự đồng bộ, anh không cần vào app đặt lịch. */
    private void syncRemindersFromVercel() {
        String base = ServerAddress.resolve(prefs.getString("vercel_url", ""));
        String secret = prefs.getString("device_secret", "").trim();
        if (shuttingDown || secret.isEmpty() || !ServerAddress.isValidHttpsBase(base)) return;
        final String url = base + "/api/reminders";
        new Thread(() -> {
            try {
                // Client riêng: client Live để readTimeout = 0 cho WebSocket.
                okhttp3.OkHttpClient syncHttp = http.newBuilder()
                        .readTimeout(20, TimeUnit.SECONDS)
                        .callTimeout(30, TimeUnit.SECONDS)
                        .build();
                okhttp3.Request req = new okhttp3.Request.Builder().url(url)
                        .header("x-device-secret", secret).build();
                try (okhttp3.Response resp = syncHttp.newCall(req).execute()) {
                    if (shuttingDown || !resp.isSuccessful() || resp.body() == null) return;
                    JSONObject root = new JSONObject(resp.body().string());
                    JSONArray arr = root.optJSONArray("reminders");
                    if (arr == null) return;
                    java.util.List<Object[]> items = new java.util.ArrayList<>();
                    long nowMs = System.currentTimeMillis();
                    for (int i = 0; i < arr.length(); i++) {
                        if (shuttingDown) return;
                        JSONObject o = arr.getJSONObject(i);
                        if (!o.optBoolean("enabled", true)) continue;
                        String ext = o.optString("id", "r" + i);
                        String title = o.optString("title", "").trim();
                        String time = o.optString("time", "");
                        if (title.isEmpty() || !time.matches("\\d{1,2}:\\d{2}")) continue;
                        String[] hm = time.split(":");
                        int hour = Integer.parseInt(hm[0]);
                        int minute = Integer.parseInt(hm[1]);
                        if (!ScheduleMath.validClock(hour, minute)) continue;
                        boolean daily = ScheduleMath.isDailyRepeat(o.optString("repeat", ""));
                        // Một lần có date, kể cả khi không có repeat, đặt đúng ngày đó.
                        long at = ScheduleMath.vercelTriggerAt(
                                o.optString("repeat", ""), o.optString("date", ""),
                                hour, minute, nowMs);
                        if (at < 0) continue;
                        items.add(new Object[]{ext, title, at, daily});
                    }
                    java.util.List<Long> removed = Db.get(this).syncManagedReminders(items);
                    // Lệnh xóa từ Vercel: chỉ lịch có external id, còn hạn.
                    JSONArray del = root.optJSONArray("delete_keywords");
                    if (del != null) {
                        String today = new java.text.SimpleDateFormat("yyyy-MM-dd",
                                java.util.Locale.US).format(new java.util.Date());
                        for (int i = 0; i < del.length(); i++) {
                            JSONObject d = del.getJSONObject(i);
                            String kw = d.optString("keyword", "").trim().toLowerCase(
                                    new Locale("vi", "VN"));
                            String exp = d.optString("expires", "9999-12-31");
                            if (kw.isEmpty() || today.compareTo(exp) > 0) continue;
                            for (Db.Reminder r : Db.get(this).listReminders(false)) {
                                if (!ScheduleMath.shouldApplyDeleteKeyword(r.externalId, r.title, kw))
                                    continue;
                                Db.get(this).deleteReminder(r.id);
                                removed.add(r.id);
                                Log.i(TAG, "Xóa lịch Vercel theo từ khóa: " + r.title);
                            }
                        }
                    }
                    for (long id : removed) Alarms.cancel(this, id);
                    Alarms.rescheduleAll(this);
                    Log.i(TAG, "Đồng bộ lịch Vercel: " + items.size() + " lịch");
                    main.post(this::notifyRemindersChanged);
                }
            } catch (Exception e) {
                Log.w(TAG, "Đồng bộ lịch lỗi", e);
            }
        }, "beibei-sync").start();
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : null;
        if (shuttingDown) {
            // A reminder arriving during teardown must not be swallowed.
            if (ACTION_REMIND.equals(action)) {
                long id = intent.getLongExtra("reminder_id", -1);
                if (id >= 0) Alarms.scheduleAt(this, id, System.currentTimeMillis() + 5_000L, true);
            }
            stopSelfResult(startId);
            return START_NOT_STICKY;
        }
        if (ACTION_STOP.equals(action)) {
            if (state != State.REMINDING) {
                prefs.edit().putBoolean("listening_enabled", false).apply();
                shutdown();
                stopSelfResult(startId);
                return START_NOT_STICKY;
            }
            return START_STICKY;
        }
        if ((state == State.STOPPED || state == State.STOPPING)
                && (ACTION_END_TALK.equals(action) || ACTION_UPDATE_MIC.equals(action)
                    || ACTION_ACK.equals(action) || ACTION_SNOOZE.equals(action))) {
            stopSelfResult(startId);
            return START_NOT_STICKY;
        }
        if (ACTION_END_TALK.equals(action)) {
            if (VoiceControls.canEndTalk(state)) endSession(wakeStatus());
            return START_STICKY;
        }
        if (ACTION_UPDATE_MIC.equals(action)) {
            micChangePending = true;
            return START_STICKY;
        }
        if (ACTION_ACK.equals(action)) { onConfirmResponse(true); return START_STICKY; }
        if (ACTION_SNOOZE.equals(action)) { onConfirmResponse(false); return START_STICKY; }
        boolean reminder = ACTION_REMIND.equals(action);
        boolean talk = ACTION_TALK.equals(action);
        boolean enabled = prefs.getBoolean("listening_enabled", false);
        if (!reminder && !talk && !ACTION_START_LISTEN.equals(action) && !(action == null && enabled)) {
            stopSelfResult(startId);
            return START_NOT_STICKY;
        }
        if (!startForegroundWith(lastStatus)) {
            shutdown("Android chưa cho chạy micro nền. Mở app rồi thử lại.");
            stopSelfResult(startId);
            return START_NOT_STICKY;
        }
        if (reminder) {
            long id = intent.getLongExtra("reminder_id", -1);
            beginReminder(id);
            if (state == State.REMINDING || enabled) ensureListening();
            else {
                stopSelfResult(startId);
                return START_NOT_STICKY;
            }
            return START_STICKY;
        }
        if (talk && (VoiceControls.canEndTalk(state) || state == State.REMINDING || pendingTalk)) {
            return START_STICKY;  // a duplicate TALK never becomes END_TALK
        }
        if (talk && prefs.getString("device_secret", "").trim().isEmpty()) {
            setStatus("Chưa nhập mật khẩu ghép nối trong app");
            if (!enabled) stopSelfResult(startId);
            return enabled ? START_STICKY : START_NOT_STICKY;
        }
        prefs.edit().putBoolean("listening_enabled", true).apply();
        if (talk) pendingTalk = true;
        ensureListening();
        startPendingTalk();
        return START_STICKY;
    }

    @Override public void onDestroy() {
        shutdown();
        super.onDestroy();
    }

    private static String wakeStatus() {
        return "Đang chờ gọi tên — “Ly Ly” hoặc “Ly Ly ơi”";
    }

    private void startPendingTalk() {
        if (!shuttingDown && audioReady && pendingTalk && state == State.WAKE) {
            pendingTalk = false;
            startFreshTalk();
        }
    }

    // ---------- Trạng thái / thông báo ----------

    private void setStatus(String s) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            if (!shuttingDown) main.post(() -> setStatus(s));
            return;
        }
        if (shuttingDown || currentInstance != this) return;
        publishStatus(s);
    }

    private void publishStatus(String value) {
        lastStatus = value;
        Log.i(TAG, value);
        sendBroadcast(new Intent(ACTION_STATUS).setPackage(getPackageName()));
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null && state != State.STOPPED && !shuttingDown) {
            try { nm.notify(NOTIF_ID, buildNotification(value)); }
            catch (RuntimeException e) { Log.w(TAG, "Không cập nhật được thông báo", e); }
        }
    }

    private void notifyRemindersChanged() {
        if (!shuttingDown) sendBroadcast(new Intent(ACTION_REMINDERS_CHANGED).setPackage(getPackageName()));
    }

    private void createChannel() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null && Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL, "Ly Ly Voice", NotificationManager.IMPORTANCE_LOW);
            ch.setDescription("Nghe gọi tên và nhắc lịch bằng giọng nói");
            nm.createNotificationChannel(ch);
            NotificationChannel alert = new NotificationChannel(
                    CHANNEL_ALERT, "Gọi và nhắc của Ly Ly", NotificationManager.IMPORTANCE_HIGH);
            alert.setDescription("Bật màn hình khi được gọi tên hoặc đến giờ nhắc");
            alert.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
            nm.createNotificationChannel(alert);
        }
    }

    private Notification buildNotification(String text) {
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent openPi = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL)
                : new Notification.Builder(this);
        b.setContentTitle("Ly Ly Voice 🩵")
                .setContentText(text)
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setContentIntent(openPi)
                .setOngoing(true)
                .setOnlyAlertOnce(true);
        State st = state;
        if (st == State.REMINDING) {
            if (confirmListening) {
                b.addAction(actionBtn("Biết rồi", ACTION_ACK, 11));
                b.addAction(actionBtn("Hoãn 5 phút", ACTION_SNOOZE, 12));
            }
        } else {
            if (VoiceControls.canEndTalk(st)) {
                b.addAction(actionBtn(VoiceControls.talkLabel(st), ACTION_END_TALK, 15));
            } else if (st == State.WAKE) {
                b.addAction(actionBtn("Nói chuyện ngay", ACTION_TALK, 13));
            }
            if (VoiceControls.canStop(st)) b.addAction(actionBtn("Dừng nghe", ACTION_STOP, 14));
        }
        return b.build();
    }

    private Notification.Action actionBtn(String label, String action, int code) {
        Intent i = new Intent(this, VoiceService.class);
        i.setAction(action);
        PendingIntent pi = PendingIntent.getService(this, code, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Action.Builder(null, label, pi).build();
    }

    private boolean startForegroundWith(String text) {
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                startForeground(NOTIF_ID, buildNotification(text),
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
            } else {
                startForeground(NOTIF_ID, buildNotification(text));
            }
            return true;
        } catch (RuntimeException e) {
            Log.w(TAG, "startForeground lỗi", e);
            return false;
        }
    }

    public static void postTapToStartNotification(Context c, String text) {
        NotificationManager nm = (NotificationManager) c.getSystemService(NOTIFICATION_SERVICE);
        if (nm == null) return;
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL, "Ly Ly Voice", NotificationManager.IMPORTANCE_DEFAULT);
            nm.createNotificationChannel(ch);
        }
        Intent open = new Intent(c, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(c, 99, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(c, CHANNEL) : new Notification.Builder(c);
        b.setContentTitle("Ly Ly Voice 🩵").setContentText(text)
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setContentIntent(pi).setAutoCancel(true);
        try { nm.notify(1002, b.build()); } catch (Exception ignored) { }
    }

    // ---------- Khởi tạo nghe ----------

    private void ensureListening() {
        holdListenLocks();
        if (!shuttingDown && prefs.getBoolean("listening_enabled", false)) {
            main.removeCallbacks(audioWatchdog);
            main.postDelayed(audioWatchdog, 30_000L);
        }
        if (shuttingDown || audioReady || audioStarting || modelLoading) return;
        if (state == State.STOPPED) {
            state = State.LOADING;
            lastTranscript = "";
        }
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            listenFailed("Chưa có quyền micro trong cài đặt.");
            return;
        }
        if (model != null) {
            startAudio();
            return;
        }
        modelLoading = true;
        main.postDelayed(() -> {
            if (modelLoading && !shuttingDown && !audioReady) {
                listenFailed("Nạp bộ nghe quá lâu. Bấm Bật nghe để thử lại.");
            }
        }, 60_000L);
        if (state == State.LOADING) setStatus("Đang nạp bộ nghe tiếng Việt…");
        try {
            StorageService.unpack(this, "model-vn", "model",
                    m -> modelResult.post(() -> {
                        if (shuttingDown || currentInstance != this) {
                            new Thread(() -> closeModel(m), "lyly-late-model").start();
                            return;
                        }
                        modelLoading = false;
                        model = m;
                        startAudio();
                    }),
                    e -> main.post(() -> {
                        if (shuttingDown) return;
                        modelLoading = false;
                        listenFailed("Không nạp được bộ nghe tiếng Việt. Kiểm tra gói model Vosk.");
                    }));
        } catch (RuntimeException e) {
            modelLoading = false;
            listenFailed("Không khởi động được bộ nghe tiếng Việt.");
        }
    }

    private void listenFailed(String reason) {
        if (shuttingDown) return;
        audioStarting = false;
        audioReady = false;
        pendingTalk = false;
        if (state == State.REMINDING) {
            setStatus(reason + " Lịch vẫn đọc; dùng nút để xác nhận.");
            return;
        }
        prefs.edit().putBoolean("listening_enabled", false).apply();
        shutdown(reason);
        stopSelf();
    }

    /** Tạo bộ Vosk. Trả false và báo trạng thái nếu model không mở được. */
    private boolean createRecognizers() {
        if (model == null) return false;
        try {
            if (recognizer != null) {
                try { recognizer.close(); } catch (Exception ignored) { }
            }
            if (confirmRecognizer != null) {
                try { confirmRecognizer.close(); } catch (Exception ignored) { }
            }
            recognizer = new Recognizer(model, SAMPLE_RATE,
                    "[\"ly ly\", \"ly ly ơi\", \"li li\", \"li li ơi\", \"lý lý\", \"lì lì\", "
                    + "\"ly ly im lặng\", \"ly ly giữ trật tự\", \"ly ly ơi im lặng\", "
                    + "\"ly ly ơi giữ trật tự\", \"ly ly yên lặng\", "
                    + "\"ly ly giữ im lặng\", \"ly ly đừng nói nữa\", \"[unk]\"]");
            recognizer.setMaxAlternatives(3);
            recognizer.setEndpointerDelays(5.0f, 0.7f, 12.0f);
            confirmRecognizer = new Recognizer(model, SAMPLE_RATE,
                    "[\"biết rồi\", \"được rồi\", \"ô kê\", \"cảm ơn\", \"ừ\", \"rồi\", "
                    + "\"hoãn\", \"năm phút\", \"nhắc lại\", \"để sau\", \"chút nữa\", \"[unk]\"]");
            confirmRecognizer.setMaxAlternatives(3);
            confirmRecognizer.setEndpointerDelays(6.0f, 1.0f, 15.0f);
            return true;
        } catch (Exception e) {
            Log.w(TAG, "Không tạo được bộ nhận diện", e);
            return false;
        }
    }

    private void startAudio() {
        if (shuttingDown || audioStarting || audioReady) return;
        audioStarting = true;
        audioRunning = true;
        audioThread = new Thread(() -> {
            try {
                if (shuttingDown) return;
                if (!createRecognizers() || !openRecorder()) {
                    main.post(() -> listenFailed("Không mở được bộ nghe hoặc micro."));
                    return;
                }
                if (shuttingDown) return;
                applyInputRoute();
                recorder.startRecording();
                if (recorder.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) {
                    throw new IllegalStateException("Micro chưa vào trạng thái ghi");
                }
                noteCaptureRate();
                updateRoutedMicrophone();
                lastAudioBeatAt = SystemClock.elapsedRealtime();
                main.post(() -> {
                    if (shuttingDown) return;
                    audioStarting = false;
                    audioReady = true;
                    if (state == State.LOADING) {
                        state = State.WAKE;
                        setStatus(wakeStatus());
                    } else if (state == State.SESSION) {
                        setStatus("Micro đã khôi phục — em nghe đây");
                    }
                    startPendingTalk();
                });
                audioLoop();
            } catch (RuntimeException e) {
                Log.w(TAG, "Luồng micro dừng ngoài dự kiến", e);
                if (!shuttingDown && !recoveringCapture) main.post(() -> {
                    if (audioReady && prefs.getBoolean("listening_enabled", false)
                            && state != State.REMINDING) recoverCapture();
                    else if (!recoveringCapture) listenFailed("Micro không ghi được. Anh thử bật lại.");
                });
            } finally {
                audioRunning = false;
                releaseRecorder();
                closeRecognizers();
            }
        }, "lyly-audio");
        audioThread.start();
    }

    private void closeRecognizers() {
        if (recognizer != null) {
            try { recognizer.close(); } catch (RuntimeException ignored) { }
            recognizer = null;
        }
        if (confirmRecognizer != null) {
            try { confirmRecognizer.close(); } catch (RuntimeException ignored) { }
            confirmRecognizer = null;
        }
        closeModel(model);
        model = null;
    }

    private static void closeModel(Model value) {
        if (value != null) try { value.close(); } catch (RuntimeException ignored) { }
    }

    /** Mở AudioRecord đã xin 16 kHz. Trả false nếu không nguồn nào khởi tạo. Bộ cũ được release. */
    private boolean openRecorder() {
        int minBuf = AudioRecord.getMinBufferSize(SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        int bufSize = Math.max(minBuf, SAMPLE_RATE);
        int[] sources = {
                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                MediaRecorder.AudioSource.MIC
        };
        SecurityException denied = null;
        synchronized (audioLock) {
            if (shuttingDown) return false;
            releaseRecorderLocked();
            for (int source : sources) {
                AudioRecord candidate = null;
                try {
                    candidate = new AudioRecord(source, SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO,
                            AudioFormat.ENCODING_PCM_16BIT, bufSize);
                    if (candidate.getState() != AudioRecord.STATE_INITIALIZED) {
                        Log.w(TAG, "AudioRecord nguồn " + source + " không khởi tạo");
                    } else {
                        int rate = 0;
                        try { rate = candidate.getSampleRate(); } catch (Exception ignored) { }
                        if (CaptureChecks.reportedRateUsable(rate)) {
                            if (rate != 0 && rate != SAMPLE_RATE) {
                                Log.w(TAG, "HAL báo " + rate + " Hz nhưng vẫn dùng nguồn "
                                        + source + " đã xin 16 kHz (Samsung hay báo sai)");
                            }
                            recorder = candidate;
                            attachEffects(recorder.getAudioSessionId());
                            return true;
                        }
                        Log.w(TAG, "Bỏ nguồn " + source + " vì tần số báo " + rate);
                    }
                } catch (SecurityException e) {
                    denied = e;
                } catch (Exception e) {
                    Log.w(TAG, "AudioRecord source " + source, e);
                }
                if (candidate != null && candidate != recorder) {
                    try { candidate.release(); } catch (Exception ignored) { }
                }
            }
            recorder = null;
        }
        if (denied != null) setStatus("Chưa có quyền micro — anh cấp quyền trong app giúp em");
        return false;
    }

    private void attachEffects(int session) {
        releaseEffects();
        try {
            if (AcousticEchoCanceler.isAvailable()) {
                echoCanceler = AcousticEchoCanceler.create(session);
                if (echoCanceler != null) {
                    captureAecVerified = echoCanceler.setEnabled(true) == 0 && echoCanceler.getEnabled();
                }
            }
            if (NoiseSuppressor.isAvailable()) {
                noiseSuppressor = NoiseSuppressor.create(session);
                if (noiseSuppressor != null) noiseSuppressor.setEnabled(true);
            }
            // Không bật AGC: nó khuếch đại nhiễu nền khiến Gemini tưởng có người nói.
        } catch (Exception ignored) { }
    }

    private void releaseEffects() {
        captureAecVerified = false;
        if (echoCanceler != null) {
            try { echoCanceler.release(); } catch (Exception ignored) { }
            echoCanceler = null;
        }
        if (noiseSuppressor != null) {
            try { noiseSuppressor.release(); } catch (Exception ignored) { }
            noiseSuppressor = null;
        }
    }

    private void releaseRecorderLocked() {
        releaseEffects();
        if (recorder != null) {
            try { recorder.release(); } catch (Exception ignored) { }
            recorder = null;
        }
    }

    private void releaseRecorder() {
        synchronized (audioLock) { releaseRecorderLocked(); }
    }

    /** Gọi trên luồng audio khi read() lỗi. Không tạo luồng mới. */
    private void reopenRecorder() {
        if (!audioRunning) return;
        boolean ok = openRecorder();
        if (!ok) return;
        applyInputRoute();
        try {
            if (shuttingDown) return;
            recorder.startRecording();
            if (recorder.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) {
                throw new IllegalStateException("Micro chưa vào trạng thái ghi");
            }
            noteCaptureRate();
            updateRoutedMicrophone();
        } catch (Exception e) {
            Log.w(TAG, "mở lại micro lỗi", e);
            releaseRecorder();
        }
    }

    /** getSampleRate() trên M21 hay báo 0 hoặc 44100/48000 dù PCM vẫn là 16 kHz. */
    private void noteCaptureRate() {
        int reported = 0;
        AudioRecord rec = recorder;
        if (rec != null) {
            try { reported = rec.getSampleRate(); } catch (Exception ignored) { }
        }
        reportedCaptureRate = reported;
        Log.i(TAG, "Micro xin " + SAMPLE_RATE + " Hz, HAL báo " + reported
                + " Hz, cao độ dùng " + CaptureChecks.pcmRateForPitch(SAMPLE_RATE, reported) + " Hz");
    }

    /** Chọn micro: USB > có dây > Bluetooth > micro máy, rồi chỉnh đường loa. */
    private void applyInputRoute() {
        AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
        android.media.AudioDeviceInfo chosenMic = chooseInputDevice(am);
        if (recorder != null && chosenMic != null) {
            try { recorder.setPreferredDevice(chosenMic); } catch (Exception ignored) { }
        }
        boolean btSpeaker = hasBluetoothSpeaker(am);
        boolean micIsBluetooth = chosenMic != null
                && chosenMic.getType() == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO;
        bluetoothSpeakerMode = btSpeaker && !micIsBluetooth;
        if (am != null && !shuttingDown && state != State.REMINDING) {
            if (micIsBluetooth) {
                try {
                    rememberAudioRoute();
                    am.setMode(AudioManager.MODE_IN_COMMUNICATION);
                    am.startBluetoothSco();
                    am.setBluetoothScoOn(true);
                    bluetoothScoActive = true;
                } catch (Exception e) {
                    Log.w(TAG, "Bật Bluetooth SCO lỗi", e);
                }
            } else {
                if (bluetoothScoActive) {
                    try {
                        am.setBluetoothScoOn(false);
                        am.stopBluetoothSco();
                    } catch (Exception ignored) { }
                    bluetoothScoActive = false;
                }
                // Chỉ ép MODE_IN_COMMUNICATION khi đang kết nối/hội thoại;
                // ở chế độ chờ WAKE giữ MODE_NORMAL để Samsung không làm nhỏ tiếng nói từ xa.
                if (state == State.CONNECTING || state == State.SESSION) {
                    rememberAudioRoute();
                    // Loa máy trực tiếp: giữ chế độ thường để tiếng phát loa ngoài
                    // hết công suất; chế độ đàm thoại đẩy tiếng vào loa trong rất nhỏ.
                    am.setMode(AudioManager.MODE_NORMAL);
                    am.setSpeakerphoneOn(false);
                    int maxVol = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
                    if (am.getStreamVolume(AudioManager.STREAM_MUSIC) < maxVol * 0.4) {
                        try { am.setStreamVolume(AudioManager.STREAM_MUSIC,
                                (int) (maxVol * 0.7), 0); } catch (Exception ignored) { }
                    }
                }
            }
        }
        cachedBuiltInAecRoute = hasBuiltInAecRoute();
    }

    private void updateRoutedMicrophone() {
        AudioRecord input = recorder;
        android.media.AudioDeviceInfo actual = null;
        if (input != null) try { actual = input.getRoutedDevice(); } catch (RuntimeException ignored) { }
        if (shuttingDown) return;
        AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
        if (am != null) {
            boolean btSpeaker = hasBluetoothSpeaker(am);
            boolean micIsBt = actual != null
                    && actual.getType() == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO;
            bluetoothSpeakerMode = btSpeaker && !micIsBt;
        }
        cachedBuiltInAecRoute = hasBuiltInAecRoute();
        micInfo = actual == null ? "Micro: chưa xác nhận đường thu"
                : "Micro đang dùng: " + deviceLabel(actual);
    }

    private String deviceLabel(android.media.AudioDeviceInfo d) {
        String name = d.getProductName() != null ? d.getProductName().toString() : "";
        switch (d.getType()) {
            case android.media.AudioDeviceInfo.TYPE_USB_DEVICE:
            case android.media.AudioDeviceInfo.TYPE_USB_HEADSET:
                return "USB " + name;
            case android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET:
                return "có dây " + name;
            case android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO:
                return "Bluetooth " + name;
            case android.media.AudioDeviceInfo.TYPE_BUILTIN_MIC:
                return "micro của máy";
            default:
                return name.isEmpty() ? "thiết bị ngoài" : name;
        }
    }

    private android.media.AudioDeviceInfo chooseInputDevice(AudioManager am) {
        if (am == null) return null;
        String pref = prefs.getString("mic_pref", "auto");
        android.media.AudioDeviceInfo usb = null, wired = null, bt = null, builtin = null;
        for (android.media.AudioDeviceInfo d : am.getDevices(AudioManager.GET_DEVICES_INPUTS)) {
            switch (d.getType()) {
                case android.media.AudioDeviceInfo.TYPE_USB_DEVICE:
                case android.media.AudioDeviceInfo.TYPE_USB_HEADSET:
                    if (usb == null) usb = d; break;
                case android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET:
                    if (wired == null) wired = d; break;
                case android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO:
                    if (bt == null) bt = d; break;
                case android.media.AudioDeviceInfo.TYPE_BUILTIN_MIC:
                    if (builtin == null) builtin = d; break;
                default: break;
            }
        }
        switch (pref) {
            case "usb": return usb != null ? usb : builtin;
            case "wired": return wired != null ? wired : builtin;
            case "bluetooth": return bt != null ? bt : builtin;
            case "builtin": return builtin;
            default:
                if (usb != null) return usb;
                if (wired != null) return wired;
                if (builtin != null) return builtin;
                return bt;
        }
    }

    private boolean hasBluetoothSpeaker(AudioManager am) {
        if (am == null) return false;
        for (android.media.AudioDeviceInfo d : am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
            if (d.getType() == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
                    || d.getType() == android.media.AudioDeviceInfo.TYPE_BLE_SPEAKER) return true;
        }
        return false;
    }

    private volatile long lastAudioBeatAt;

    /** Canh luồng micro: ngủ lâu Samsung có thể treo luồng đọc mà không báo lỗi.
        Nhịp tim cũ quá 15 giây thì tự dựng lại bộ nghe. */
    private final Runnable audioWatchdog = new Runnable() {
        @Override public void run() {
            if (shuttingDown) return;
            if (prefs.getBoolean("listening_enabled", false)) {
                holdListenLocks();
                long stale = SystemClock.elapsedRealtime() - lastAudioBeatAt;
                if (audioReady && lastAudioBeatAt > 0 && stale > 15_000L
                        && (state == State.WAKE || state == State.SESSION || state == State.CONNECTING)) {
                    Log.w(TAG, "Luồng micro treo " + stale + "ms, dựng lại bộ nghe");
                    recoverCapture();
                } else if (!recoveringCapture && !audioReady && !audioStarting && !modelLoading) {
                    ensureListening();
                }
            }
            if (!shuttingDown) main.postDelayed(this, 30_000L);
        }
    };

    private void recoverCapture() {
        if (shuttingDown || recoveringCapture || state == State.REMINDING
                || !prefs.getBoolean("listening_enabled", false)) return;
        long now = SystemClock.elapsedRealtime();
        if (now - lastCaptureRecoveryAt > 120_000L) captureRecoveryAttempts = 0;
        lastCaptureRecoveryAt = now;
        if (++captureRecoveryAttempts > 2) {
            listenFailed("Micro không ổn định sau hai lần tự khôi phục. Đã dừng nghe.");
            return;
        }
        recoveringCapture = true;
        audioReady = false;
        audioRunning = false;
        audioStarting = true;
        lastAudioBeatAt = 0;
        setStatus("Đang khôi phục micro…");
        final Thread previous = audioThread;
        new Thread(() -> {
            synchronized (audioLock) {
                AudioRecord input = recorder;
                if (input != null) try { input.stop(); } catch (RuntimeException ignored) { }
            }
            if (previous != null) {
                previous.interrupt();
                try { previous.join(4000L); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            }
            final boolean released = previous == null || !previous.isAlive();
            main.post(() -> {
                if (shuttingDown || !prefs.getBoolean("listening_enabled", false)) return;
                recoveringCapture = false;
                audioStarting = false;
                if (released) ensureListening();
                else listenFailed("Micro chưa nhả sau khi thử khôi phục. Đã yêu cầu dừng.");
            });
        }, "lyly-audio-recover").start();
    }

    private void audioLoop() {
        short[] samples = new short[SAMPLE_RATE / 50];
        byte[] buf = new byte[samples.length * 2];
        int consecutiveFailures = 0;
        int routeRefresh = 0;
        while (audioRunning && !shuttingDown) {
            if (micChangePending && state == State.WAKE) {
                micChangePending = false;
                // setPreferredDevice on the running recorder; don't tear down the service.
                applyInputRoute();
                updateRoutedMicrophone();
                main.post(() -> setStatus(wakeStatus()));
            }
            if (resetRecognizers) {
                resetRecognizers = false;
                try {
                    if (recognizer != null) recognizer.reset();
                    if (confirmRecognizer != null) confirmRecognizer.reset();
                } catch (Exception e) {
                    Log.w(TAG, "reset recognizer", e);
                }
            }
            AudioRecord rec = recorder;
            if (rec == null) {
                if (++consecutiveFailures >= 5) throw new IllegalStateException("Mất micro");
                try { Thread.sleep(400); } catch (InterruptedException e) { break; }
                if (!audioRunning) break;
                reopenRecorder();
                continue;
            }
            int n;
            try {
                int read = rec.read(samples, 0, samples.length, AudioRecord.READ_BLOCKING);
                n = read <= 0 ? read : read * 2;
                for (int i = 0; i < read; i++) {
                    buf[2 * i] = (byte) samples[i];
                    buf[2 * i + 1] = (byte) (samples[i] >> 8);
                }
            } catch (Exception e) {
                Log.w(TAG, "AudioRecord.read", e);
                n = -1;
            }
            if (!audioRunning || shuttingDown) break;
            if (n < 0) {
                if (++consecutiveFailures >= 5) throw new IllegalStateException("Micro không phản hồi");
                Log.w(TAG, "Micro lỗi " + n + ", mở lại");
                try { Thread.sleep(300); } catch (InterruptedException e) { break; }
                if (!audioRunning) break;
                reopenRecorder();
                continue;
            }
            if (n == 0) {
                if (++consecutiveFailures >= 100) throw new IllegalStateException("Micro không có dữ liệu");
                try { Thread.sleep(20); } catch (InterruptedException e) { break; }
                continue;
            }
            consecutiveFailures = 0;
            lastAudioBeatAt = SystemClock.elapsedRealtime();
            if (++routeRefresh >= 50) {
                routeRefresh = 0;
                String previous = micInfo;
                updateRoutedMicrophone();
                if (!previous.equals(micInfo)) main.post(() -> {
                    if (!shuttingDown) sendBroadcast(new Intent(ACTION_STATUS).setPackage(getPackageName()));
                });
            }
            if (state == State.CONNECTING || wakePending) {
                synchronized (connectAudioLock) {
                    if (state == State.CONNECTING || wakePending) {
                        if (!ttsSpeaking && (wakePending || firstAddressedTurn)) {
                            connectAudio.addConnectFrame(buf, n,
                                    rms(buf, n) >= AudioGate.noiseGate(noiseFloor));
                        }
                        continue;
                    }
                }
            }
            if (state == State.WAKE && !ttsSpeaking) {
                appendRecent(buf, n);
                noiseFloor = AudioGate.adaptAmbientNoiseFloor(noiseFloor, rms(buf, n));
            }
            try {
                switch (state) {
                    case WAKE:
                        // Đang đọc TTS thì không đưa tiếng loa vào Vosk, tránh tự gọi tên.
                        if (!ttsSpeaking) feedVosk(buf, n, true);
                        break;
                    case REMINDING:
                        if (!ttsSpeaking) {
                            appendRecent(buf, n);
                            byte[] norm = normalizeGain(buf, n);
                            if (prefs.getBoolean("listening_enabled", false)) feedVoskNormalized(norm, true);
                            if (confirmListening) feedVoskNormalized(norm, false);
                        }
                        break;
                    case SESSION:
                        if (setupComplete && ws != null) {
                            processLiveMic(buf, n);
                        }
                        break;
                    default:
                        break;
                }
            } catch (Exception e) {
                Log.w(TAG, "audioLoop", e);
            }
        }
    }

    private double rms(byte[] buf, int n) {
        long sum = 0;
        int samples = n / 2;
        for (int i = 0; i + 1 < n; i += 2) {
            int v = (buf[i] & 0xff) | (buf[i + 1] << 8);
            sum += (long) v * v;
        }
        return samples == 0 ? 0 : Math.sqrt((double) sum / samples);
    }

    /** Khuếch đại thích ứng: giọng ở xa nhỏ thì nâng lên, giọng gần to thì hạ xuống, tránh vỡ tiếng. */
    private byte[] normalizeGain(byte[] buf, int n) {
        double r = rms(buf, n);
        double want = AudioGate.wakeGain(r);
        smoothGain += (want - smoothGain) * 0.25;
        if (Math.abs(smoothGain - 1.0) < 0.05) {
            byte[] copy = new byte[n];
            System.arraycopy(buf, 0, copy, 0, n);
            return copy;
        }
        byte[] out = new byte[n];
        for (int i = 0; i + 1 < n; i += 2) {
            int v = (buf[i] & 0xff) | (buf[i + 1] << 8);
            int g = (int) Math.round(v * smoothGain);
            g = Math.max(-32000, Math.min(32000, g));
            out[i] = (byte) (g & 0xff);
            out[i + 1] = (byte) ((g >> 8) & 0xff);
        }
        return out;
    }

    private void feedVosk(byte[] buf, int n, boolean wakeMode) {
        feedVoskNormalized(normalizeGain(buf, n), wakeMode);
    }

    private void feedVoskNormalized(byte[] norm, boolean wakeMode) {
        Recognizer rec = wakeMode ? recognizer : confirmRecognizer;
        if (rec == null) rec = recognizer;
        if (rec == null) return;
        boolean endpoint = rec.acceptWaveForm(norm, norm.length);
        String partial = extract(rec.getPartialResult(), "partial");
        if (!partial.isEmpty()) {
            // In standby wait for a final result: tentative “Ly Ly” can be
            // background noise or the beginning of a quiet command.
            if (wakeMode && state == State.SESSION && WakeMatch.accept(partial, true, Double.NaN)) {
                onWakeWord(partial);
                return;
            }
            if (!wakeMode && checkConfirm(partial, false)) return;
        }
        if (endpoint) {
            String resultJson = rec.getResult();
            List<String> texts = WakeMatch.extractTexts(resultJson);
            String text = texts.isEmpty() ? "" : texts.get(0);
            if (!text.isEmpty()) Log.i(TAG, "Nghe được: " + text);
            if (wakeMode && wakeAccepted(resultJson)) {
                onWakeWord(text);
            } else if (!wakeMode) {
                for (String candidate : texts) {
                    if (checkConfirm(candidate, true)) break;
                }
            }
        }
    }

    /** Kết quả cuối: đúng cụm gọi tên. Điểm n-best của Vosk không phải xác suất 0..1. */
    private boolean wakeAccepted(String resultJson) {
        return state == State.SESSION ? WakeMatch.acceptResultJson(resultJson)
                : WakeMatch.acceptStandbyResult(resultJson);
    }

    private String extract(String json, String key) {
        try {
            return new JSONObject(json).optString(key, "").trim().toLowerCase(new Locale("vi", "VN"));
        } catch (Exception e) {
            return "";
        }
    }

    private void appendRecent(byte[] buf, int n) {
        if ((n & 1) == 1) n--;
        if (n <= 0) return;
        for (int i = 0; i < n; i++) {
            recentPcm[recentPos] = buf[i];
            recentPos++;
            if (recentPos >= recentPcm.length) { recentPos = 0; recentFull = true; }
        }
    }

    /** Xóa tiếng người nói trước, để lần gọi tên sau không đo nhầm giọng cũ. */
    private void clearRecentPcm() {
        recentPos = 0;
        recentFull = false;
    }

    /** Sao chép nhanh 1,2 giây PCM mới nhất (<0.1ms) để đo cao độ ở luồng nền, không nghẽn luồng thu âm. */
    private byte[] snapshotRecentPcmForPitch() {
        int rate = CaptureChecks.pcmRateForPitch(SAMPLE_RATE, reportedCaptureRate);
        int maxBytes = rate * 2 * 6 / 5;
        return SpeakerPitch.ringTail(recentPcm, recentPos, recentFull, maxBytes);
    }

    /** Chạy YIN trên bản sao PCM để xác định xưng hô (anh / chị / bạn nhỏ / unknown). */
    private String classifyPitchSnapshot(byte[] pcm, int rate) {
        if (pcm == null || pcm.length < 2) {
            speakerPitchHz = 0;
            return SpeakerPitch.UNKNOWN;
        }
        SpeakerPitch.Estimate estimate = SpeakerPitch.classify(
                SpeakerPitch.pcm16le(pcm, 0, pcm.length), rate);
        speakerPitchHz = estimate.hz;
        Log.i(TAG, "Cao độ giọng người gọi: " + Math.round(estimate.hz) + " Hz ("
                + estimate.voicedFrames + " khung) → " + estimate.address);
        return estimate.address;
    }

    /** Nút "nói chuyện ngay": đo lại giọng ở nền, không khôi phục cách gọi của người trước. */
    private void startFreshTalk() {
        pendingPitchPcm = snapshotRecentPcmForPitch();
        pendingPitchRate = CaptureChecks.pcmRateForPitch(SAMPLE_RATE, reportedCaptureRate);
        speakerAddress = SpeakerPitch.UNKNOWN;
        resumeHandle = null;
        // Button press is already an explicit address; do not wait for a
        // generated greeting before accepting the first spoken request.
        startSession(true, false, false);
    }

    private void onWakeWord(String heard) {
        if (state == State.SESSION) {
            if (quietEnding) return;
            boolean wasPlaying = playbackPending()
                    || System.currentTimeMillis() - lastPlaybackAt < 350
                    || !playQueue.isEmpty();
            if (wasPlaying || story.active(SystemClock.elapsedRealtime())) {
                // Người dùng gọi "Ly Ly" khi đang nói/kể chuyện hoặc giữa hai đoạn: hủy cả lượt nối.
                triggerBargeIn();
            }
            synchronized (wakeTurn) {
                if (state != State.SESSION || !setupComplete || quietEnding) return;
                long now = SystemClock.elapsedRealtime();
                wakeTurn.address(now);
                sessionInputOpen = wakeTurn.openTurn(now);
                liveOnset.clear();
            }
            pcmBatch.reset();
            speechHangoverFrames = 0;
            clearBargeOnset();
            if (!bluetoothSpeakerMode) lastPlaybackAt = 0;
            try { if (recognizer != null) recognizer.reset(); } catch (Exception ignored) { }
            main.removeCallbacks(sleepWhenIdle);
            main.postDelayed(sleepWhenIdle, WakeTurnGate.SESSION_IDLE_MS);
            main.post(() -> {
                if (state == State.SESSION) setStatus("Em nghe đây");
            });
            return;
        }
        byte[] pitchSnap = snapshotRecentPcmForPitch();
        int pitchRate = CaptureChecks.pcmRateForPitch(SAMPLE_RATE, reportedCaptureRate);
        synchronized (connectAudioLock) {
            connectAudio.clear();
            wakePending = true;
        }
        try {
            if (recognizer != null) recognizer.reset();
            if (confirmRecognizer != null) confirmRecognizer.reset();
        } catch (Exception e) {
            Log.w(TAG, "reset sau từ khóa", e);
        }
        main.post(() -> handleWakeOnMain(heard, pitchSnap, pitchRate));
    }

    private void handleWakeOnMain(String heard, byte[] pitchSnap, int pitchRate) {
        if (shuttingDown) return;
        pendingPitchPcm = pitchSnap;
        pendingPitchRate = pitchRate;
        speakerAddress = SpeakerPitch.UNKNOWN;
        // Người vừa gọi có thể khác người của phiên trước. Nối lại hội thoại cũ
        // giữ cách gọi "anh". Mỗi lần gọi tên là một phiên mới.
        resumeHandle = null;
        Log.i(TAG, "Từ khóa kích hoạt: " + heard);
        if (state == State.REMINDING && currentReminder != null) {
            // Giữ lịch (hoãn 5 phút), không tính là đã xong, rồi vào trò chuyện.
            long id = currentReminder.id;
            Db.get(this).updateLog(currentLogId, "anh gọi Ly Ly, nhắc lại sau", remindRepeat);
            remindGen++;
            long at = System.currentTimeMillis() + 5 * 60 * 1000L;
            prefs.edit().putLong("snooze_until_" + id, at).apply();
            Alarms.scheduleAt(this, id, at, true);
            resumeLiveAfterReminder = false;
            // Đừng đọc nhắc đang xếp hàng trước cuộc nói chuyện anh vừa gọi.
            finishReminder(false);
        }
        if (state == State.WAKE) startSession(true);
        synchronized (connectAudioLock) {
            if (wakePending) {
                wakePending = false;
                connectAudio.clear();
            }
        }
    }

    // ---------- Phiên Gemini Live ----------

    @SuppressWarnings("deprecation")
    private void showFace() {
        try {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            if (pm != null) {
                if (screenLock == null) {
                    screenLock = pm.newWakeLock(
                            PowerManager.SCREEN_BRIGHT_WAKE_LOCK | PowerManager.ACQUIRE_CAUSES_WAKEUP,
                            "beibei:screen");
                    screenLock.setReferenceCounted(false);
                }
                screenLock.acquire(15_000L);
            }
        } catch (Exception e) {
            Log.w(TAG, "Không bật được màn hình", e);
        }
        Intent i = new Intent(this, FaceActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        PendingIntent pi = PendingIntent.getActivity(this, 21, i, flags);
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) {
            Notification.Builder b = Build.VERSION.SDK_INT >= 26
                    ? new Notification.Builder(this, CHANNEL_ALERT)
                    : new Notification.Builder(this);
            boolean alarm = state == State.REMINDING;
            b.setContentTitle(alarm ? "Đến giờ nhắc" : "Ly Ly đang nghe")
                    .setContentText(alarm && currentReminder != null
                            ? currentReminder.title : "Chạm để mở Ly Ly")
                    .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                    .setCategory(alarm ? Notification.CATEGORY_ALARM : Notification.CATEGORY_CALL)
                    .setVisibility(Notification.VISIBILITY_PUBLIC)
                    .setFullScreenIntent(pi, true)
                    .setContentIntent(pi)
                    .setAutoCancel(true);
            try { nm.notify(NOTIF_FACE, b.build()); } catch (Exception e) {
                Log.w(TAG, "Thông báo toàn màn hình lỗi", e);
            }
        }
        try { startActivity(i); } catch (Exception e) {
            Log.w(TAG, "Không mở được màn hình khuôn mặt", e);
        }
    }

    private void dismissFaceNotification() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) nm.cancel(NOTIF_FACE);
    }

    private static String deviceNowIso() {
        return OffsetDateTime.now(VN).truncatedTo(ChronoUnit.SECONDS).toString();
    }

    private void startSession() {
        startSession(false);
    }

    private void startSession(boolean addressed) {
        startSession(addressed, false, addressed);
    }

    private void startSession(boolean addressed, boolean reopenInput, boolean greet) {
        if (shuttingDown || !audioReady || state != State.WAKE) return;
        String base = ServerAddress.resolve(prefs.getString("vercel_url", ""));
        String secret = prefs.getString("device_secret", "").trim();
        if (!ServerAddress.isValidHttpsBase(base)) {
            setStatus("Địa chỉ máy chủ không hợp lệ. Kiểm tra Cấu hình máy chủ.");
            return;
        }
        if (secret.isEmpty()) {
            setStatus("Chưa nhập mật khẩu ghép nối trong app");
            speak("Anh ơi, em chưa được cấu hình địa chỉ máy chủ. Anh mở app nhập mật khẩu ghép nối giúp em nhé.", "info");
            return;
        }
        synchronized (wakeTurn) {
            long now = SystemClock.elapsedRealtime();
            if (addressed) wakeTurn.address(now);
            if (wakeTurn.remaining(now) == 0) return;
            wakeTurn.closeTurn();
            firstAddressedTurn = addressed || reopenInput;
            reconnectWithoutGreeting = !greet;
        }
        sessionEndRequested = false;
        quietEnding = false;
        connectStartedAt = SystemClock.elapsedRealtime();
        firstSpeechAt = 0;
        responseWatchdog.clear();
        final int gen = ++sessionGen;
        synchronized (connectAudioLock) {
            if (!wakePending) connectAudio.clear();
            wakePending = false;
            state = State.CONNECTING;
        }
        scheduleSessionSleep();
        showFace();
        sessionInputOpen = false;
        setStatus(reconnectAttempts > 0 ? "Mất mạng, em nối lại…" : "Đang kết nối máy chủ…");
        acquireWakeLock(10 * 60 * 1000L);
        requestConversationFocus();
        final String url = base + "/api/token";
        final String handle = resumeHandle;
        connectingIsResume = handle != null && !handle.isEmpty();
        if (!connectingIsResume && storyRecoveryTicket == 0) {
            story.reset();
            synchronized (wakeTurn) { wakeTurn.finishStory(SystemClock.elapsedRealtime()); }
        }
        main.postDelayed(() -> {
            if (gen == sessionGen && state == State.CONNECTING && !setupComplete) {
                Log.w(TAG, "Hết thời gian chờ nối phiên");
                failAndMaybeReconnect(gen, ws, true);
            }
        }, CONNECT_TIMEOUT_MS);
        // Chạy YIN đo cao độ và đọc ngữ cảnh SQLite song song trong lúc chờ /api/token (0ms trễ thêm).
        final byte[] pitchSnap = pendingPitchPcm;
        final int pitchRate = pendingPitchRate;
        pendingPitchPcm = null;
        pendingRecentContext = "";
        final CompletableFuture<Void> prep = CompletableFuture.runAsync(() -> {
            if (pitchSnap != null) {
                String detected = classifyPitchSnapshot(pitchSnap, pitchRate);
                if (gen == sessionGen) {
                    speakerAddress = SpeakerPitch.isCertain(detected) ? detected : SpeakerPitch.UNKNOWN;
                }
            }
            try {
                String ctx = Db.get(this).recentChatContext();
                if (gen == sessionGen) pendingRecentContext = ctx;
            } catch (Exception ignored) { }
        });
        prepFuture = prep;
        new Thread(() -> {
            try {
                JSONObject resp = postJson(url, secret, handle);
                String token = resp.getString("token");
                JSONObject setup = resp.getJSONObject("setup");
                main.post(() -> {
                    if (gen != sessionGen || state == State.STOPPED || state == State.REMINDING) return;
                    connectLive(token, setup, gen);
                });
            } catch (Exception e) {
                Log.w(TAG, "Xin token lỗi", e);
                String message = e.getMessage();
                main.post(() -> {
                    if (gen != sessionGen) return;
                    boolean canRetry = !sessionEndRequested && reconnectAttempts < 2
                            && state != State.STOPPED && state != State.REMINDING;
                    failAndMaybeReconnect(gen, null, true);
                    if (!canRetry && state == State.WAKE) {
                        setStatus("Không nối được máy chủ cấp token (" + message
                                + "). Em vẫn đang nghe gọi tên.");
                        speak("Anh ơi, em chưa nối được máy chủ. Anh kiểm tra mạng giúp em nhé.", "info");
                    }
                });
            }
        }, "beibei-token").start();
    }

    private JSONObject postJson(String url, String secret, String resume) throws Exception {
        JSONObject body = new JSONObject();
        body.put("voice", prefs.getString("voice_name", "Callirrhoe"));
        if (resume != null && !resume.isEmpty()) body.put("resume_handle", resume);
        okhttp3.Request req = new okhttp3.Request.Builder()
                .url(url)
                .header("x-device-secret", secret)
                .post(okhttp3.RequestBody.create(body.toString(),
                        okhttp3.MediaType.parse("application/json; charset=utf-8")))
                .build();
        // Tái sử dụng connection pool của OkHttp để tránh lặp bắt tay TLS mỗi lần gọi tên.
        okhttp3.OkHttpClient tokenHttp = http.newBuilder()
                .connectTimeout(8, TimeUnit.SECONDS)
                .readTimeout(12, TimeUnit.SECONDS)
                .callTimeout(15, TimeUnit.SECONDS)
                .build();
        try (okhttp3.Response resp = tokenHttp.newCall(req).execute()) {
            int code = resp.code();
            String raw = resp.body() != null ? resp.body().string() : "";
            if (raw.isEmpty()) throw new Exception("http_" + code);
            JSONObject json = new JSONObject(raw);
            if (!resp.isSuccessful()) {
                String err = json.optString("error", "http_" + code);
                if ("missing_config".equals(err))
                    throw new Exception("Vercel chưa đặt biến môi trường " + json.optJSONArray("missing"));
                if ("unauthorized".equals(err))
                    throw new Exception("mật khẩu ghép nối chưa khớp");
                throw new Exception(err + " (" + code + ")");
            }
            return json;
        }
    }

    private void failAndMaybeReconnect(int gen, WebSocket socket, boolean failed) {
        if (gen != sessionGen) return;
        // Socket đã mở mà setup chưa xong: handle tiếp nối bị từ chối hoặc hết hạn.
        // Lượt nối lại phải là phiên mới, không gửi lại đúng handle đó.
        boolean resumeNotAccepted = socket != null && !setupComplete
                && resumeHandle != null && !resumeHandle.isEmpty();
        boolean hadActiveAddress;
        synchronized (wakeTurn) {
            hadActiveAddress = firstAddressedTurn || wakeTurn.isOpen() || wakeTurn.isAwaitingGreeting();
        }
        boolean keepBuffered = !setupComplete && hadActiveAddress;
        boolean stillOwesGreeting = firstAddressedTurn && !reconnectWithoutGreeting
                && !setupComplete;
        setupComplete = false;
        sessionInputOpen = false;
        micLevel = 0f;
        isThinking = false;
        if (socket != null && ws == socket) ws = null;
        if (socket != null) {
            try { socket.close(1000, "done"); } catch (Exception ignored) { }
        }
        stopPlayback();
        if (state == State.STOPPED || state == State.REMINDING || shuttingDown) return;
        // A real disconnect must not silently discard an explicitly requested story.
        // Interruptions/new user speech invalidate the story and its ticket.
        if (!story.pending(storyRecoveryTicket, SystemClock.elapsedRealtime())) {
            storyRecoveryTicket = story.recover(SystemClock.elapsedRealtime(), modelTurnText.toString());
        }
        if (storyRecoveryTicket == 0) pauseStory();
        boolean retry = !sessionEndRequested && reconnectAttempts < 2
                && (state == State.SESSION || state == State.CONNECTING);
        // Hủy token / socket của lượt này trước khi nối lại, để callback muộn không đè phiên mới.
        sessionGen++;
        if (socket == null || ws == socket) {
            WebSocket old = ws;
            ws = null;
            if (old != null && old != socket) {
                try { old.close(1000, "done"); } catch (Exception ignored) { }
            }
        }
        if (retry) {
            if (resumeNotAccepted) resumeHandle = null;
            reconnectAttempts++;
            state = State.CONNECTING;
            setStatus("Mất mạng, đang kết nối lại…");
            final int retryGen = sessionGen;
            main.postDelayed(() -> {
                if (shuttingDown || sessionGen != retryGen || sessionEndRequested
                        || state != State.CONNECTING) return;
                synchronized (connectAudioLock) {
                    if (keepBuffered) wakePending = true;
                }
                state = State.WAKE;
                startSession(false, hadActiveAddress, stillOwesGreeting);
            }, 1200);
            return;
        }
        reconnectAttempts = 0;
        storyRecoveryTicket = 0;
        pauseStory();
        if (state == State.SESSION || state == State.CONNECTING) state = State.WAKE;
        setStatus(failed
                ? "Phiên nói chuyện bị ngắt mạng. Em vẫn đang nghe gọi tên."
                : "Đang nghe — anh gọi “Ly Ly” hoặc “Ly Ly ơi” nhé");
        releaseWakeLock();
        restoreAudioRoute();
        abandonAudioFocus();
        if (state == State.WAKE) drainQueuedReminder();
    }

    private void connectLive(String token, JSONObject setup, int gen) {
        if (gen != sessionGen || state == State.STOPPED || state == State.REMINDING) return;
        final String encodedToken;
        try {
            encodedToken = URLEncoder.encode(token, "UTF-8");
        } catch (java.io.UnsupportedEncodingException e) {
            failAndMaybeReconnect(gen, null, true);
            return;
        }
        String wsUrl = "wss://generativelanguage.googleapis.com/ws/"
                + "google.ai.generativelanguage.v1beta.GenerativeService."
                + "BidiGenerateContentConstrained?access_token="
                + encodedToken;
        setupComplete = false;
        endAfterTurn = false;
        Request req = new Request.Builder().url(wsUrl).build();
        WebSocket opened = http.newWebSocket(req, new WebSocketListener() {
            @Override public void onOpen(WebSocket webSocket, Response response) {
                if (gen != sessionGen) {
                    try { webSocket.close(1000, "stale"); } catch (Exception ignored) { }
                    return;
                }
                try {
                    JSONObject msg = new JSONObject();
                    msg.put("setup", setup);
                    webSocket.send(msg.toString());
                } catch (Exception e) {
                    Log.w(TAG, "Gửi setup lỗi", e);
                }
            }

            @Override public void onMessage(WebSocket webSocket, String text) {
                handleServerMessage(text, gen, webSocket);
            }

            @Override public void onMessage(WebSocket webSocket, ByteString bytes) {
                handleServerMessage(bytes.utf8(), gen, webSocket);
            }

            @Override public void onFailure(WebSocket webSocket, Throwable t, Response r) {
                Log.w(TAG, "WebSocket lỗi", t);
                main.post(() -> {
                    if (gen != sessionGen || (ws != null && ws != webSocket)) return;
                    failAndMaybeReconnect(gen, webSocket, true);
                });
            }

            @Override public void onClosed(WebSocket webSocket, int code, String reason) {
                main.post(() -> {
                    if (gen != sessionGen || (ws != null && ws != webSocket)) return;
                    if (sessionEndRequested) return;
                    failAndMaybeReconnect(gen, webSocket, false);
                });
            }
        });
        if (gen != sessionGen) {
            try { opened.close(1000, "stale"); } catch (Exception ignored) { }
            return;
        }
        ws = opened;
    }

    private void handleServerMessage(String text, int gen, WebSocket socket) {
        if (gen != sessionGen || shuttingDown || quietEnding) return;
        try {
            JSONObject msg = new JSONObject(text);
            JSONObject resume = msg.optJSONObject("sessionResumptionUpdate");
            if (resume != null) {
                String handle = resume.optString("newHandle", "");
                if (!handle.isEmpty()) resumeHandle = handle;
            }
            if (msg.has("setupComplete")) {
                if (state == State.STOPPED || state == State.REMINDING) return;
                CompletableFuture<Void> prep = prepFuture;
                if (prep != null) {
                    try { prep.get(400, TimeUnit.MILLISECONDS); } catch (Exception ignored) { }
                }
                reconnectAttempts = 0;
                // Silence from an interrupted old socket must not mute the new session.
                suppressModelAudio = false;
                String addr = SpeakerPitch.isCertain(speakerAddress)
                        ? speakerAddress : SpeakerPitch.UNKNOWN;
                if (speakerPitchHz > 0 && SpeakerPitch.isCertain(addr)) {
                    setStatus("Nghe giọng " + Math.round(speakerPitchHz) + " Hz → " + addr);
                } else if (speakerPitchHz > 0) {
                    setStatus("Cao độ " + Math.round(speakerPitchHz)
                            + " Hz chưa chắc — em tự nghe, không gọi anh");
                } else {
                    setStatus("Chưa đo được cao độ — em tự nghe giọng, không mặc định gọi anh");
                }
                String greetText = SpeakerHint.liveHint(addr, connectingIsResume);
                String ctx = pendingRecentContext;
                greetText += "\n(Giờ thiết bị hiện tại " + deviceNowIso()
                        + ", múi Asia/Ho_Chi_Minh. Dùng mốc này để tính nhắc lịch. Không đọc giờ này lên nếu không được hỏi.)";
                if (ctx != null && !ctx.isEmpty()) {
                    greetText += "\n(Ngữ cảnh các cuộc trò chuyện trước trong nhà, để em hiểu mạch chuyện dài "
                            + "và các ý nối tiếp như \"cái đó\", \"lúc nãy\". Chỉ dùng khi liên quan, "
                            + "không đọc lại nguyên văn, không nhắc là em được cấp ngữ cảnh. Nhật ký truyện cũ chỉ dùng để tránh lặp; "
                            + "chỉ kể lại hoặc tiếp nối khi người nghe yêu cầu rõ. "
                            + SpeakerHint.LOG_LABEL_NOTE + "\n" + ctx + ")";
                }
                // Không ép câu chào nếu người dùng đã nói trong lúc mở socket.
                if (!startPlayback(gen)) {
                    main.post(() -> {
                        if (gen == sessionGen) {
                            endSession("Không mở được loa. Em vẫn chờ gọi tên.");
                        }
                    });
                    return;
                }
                boolean awaitingGreet = false;
                synchronized (connectAudioLock) {
                    if (gen != sessionGen || state != State.CONNECTING) return;
                    int trailingQuietBytes = connectAudio.trailingQuietBytes();
                    ArrayDeque<byte[]> pending = connectAudio.takeSpeechChunked(CONNECT_CHUNK_BYTES);
                    WebSocket out = socket != null ? socket : ws;
                    if (out == null) return;
                    userTurnText.setLength(0);
                    modelTurnText.setLength(0);
                    storyInputTicket = -1;
                    userActivityConfirmed = false;
                    endAfterTurn = false;
                    synchronized (wakeTurn) {
                        long now = SystemClock.elapsedRealtime();
                        if (wakeTurn.remaining(now) == 0) {
                            main.post(() -> checkSessionIdle());
                            return;
                        }
                        if (firstAddressedTurn && wakeTurn.openTurn(now)) {
                            sessionInputOpen = true;
                            if (!pending.isEmpty()) {
                                // Vẫn nạp gợi ý giọng + giờ máy + ngữ cảnh trước âm thanh (turnComplete=false để không phát "Dạ" thừa).
                                if (!sendContextSilent(out, greetText
                                        + "\n(Người dùng đã hỏi liền sau khi gọi tên; nghe âm thanh ngay sau đây và trả lời trực tiếp.)")) {
                                    main.post(() -> failAndMaybeReconnect(gen, out, true));
                                    return;
                                }
                                for (byte[] frame : pending) {
                                    if (!sendPcm(out, frame)) {
                                        main.post(() -> failAndMaybeReconnect(gen, out, true));
                                        return;
                                    }
                                }
                                long quietMs = trailingQuietBytes * 1000L / (SAMPLE_RATE * 2L);
                                wakeTurn.recordedBufferedSpeech(now, quietMs);
                                firstSpeechAt = now;
                                responseWatchdog.expect(now);
                            } else if (!connectingIsResume && !reconnectWithoutGreeting) {
                                wakeTurn.awaitGreeting(now);
                                awaitingGreet = true;
                                sessionInputOpen = false;
                                JSONObject greet = new JSONObject();
                                greet.put("realtimeInput", new JSONObject().put("text", greetText
                                        + "\nChào bằng một câu tự nhiên, rõ dấu tiếng Việt: Dạ, em nghe đây ạ. Đừng đọc ngữ cảnh hoặc chỉ nói một âm đơn lẻ. Sau đó nghe người dùng."));
                                if (!out.send(greet.toString())) {
                                    main.post(() -> failAndMaybeReconnect(gen, out, true));
                                    return;
                                }
                            } else if (!sendContextSilent(out, greetText
                                    + "\n(Người dùng chủ động mở hội thoại. Nghe ngay, không tự phát lời chào trước câu hỏi.)")) {
                                main.post(() -> failAndMaybeReconnect(gen, out, true));
                                return;
                            }
                        }
                        firstAddressedTurn = false;
                    }
                    ws = out;
                    setupComplete = true;
                    state = State.SESSION;
                }
                final boolean waitingGreetFinal = awaitingGreet;
                Log.i(TAG, "live_setup_ms=" + (SystemClock.elapsedRealtime() - connectStartedAt));
                main.post(() -> watchConversationResponse(gen));
                final int recoverTicket = storyRecoveryTicket;
                storyRecoveryTicket = 0;
                main.post(() -> {
                    if (gen == sessionGen && state == State.SESSION) {
                        if (recoverTicket != 0 && story.pending(recoverTicket, SystemClock.elapsedRealtime())) {
                            setStatus("Đã nối lại — tiếp tục câu chuyện");
                            scheduleStoryContinuation(gen, recoverTicket);
                            return;
                        }
                        if (sessionInputOpen) setStatus("Đã kết nối — em nghe đây");
                        else if (waitingGreetFinal) setStatus("Đã kết nối — đang chào…");
                        else setStatus("Đã kết nối · gọi “Ly Ly” để nói tiếp");
                    }
                });
                return;
            }
            if (msg.has("goAway")) {
                main.post(() -> {
                    if (gen != sessionGen) return;
                    // Same bounded reconnect path as transport failures; retain pending story.
                    if (!sessionEndRequested) failAndMaybeReconnect(gen, ws, false);
                });
                return;
            }
            if (msg.has("toolCall")) {
                responseWatchdog.progress(SystemClock.elapsedRealtime());
                isThinking = true;
                handleToolCall(msg.getJSONObject("toolCall"), gen);
                return;
            }
            JSONObject sc = msg.optJSONObject("serverContent");
            if (sc == null) return;
            boolean wasInterrupted = sc.optBoolean("interrupted", false);
            if (wasInterrupted) {
                responseWatchdog.clear();
                firstSpeechAt = 0;
                // Server-confirmed interruption invalidates pending narration and old transcript.
                interruptStory();
                // Vọng loa trong cửa sổ chào không được xóa tiếng đang phát.
                // Ngoài cửa sổ đó: xóa hàng đợi ngay, xóa bản ghi dở dang và mở lại âm thanh cho lượt mới.
                if (AudioGate.flushOnInterrupt(suppressModelAudio,
                        System.currentTimeMillis(), bargeCooldownUntil)) {
                    triggerBargeIn();
                }
                // Gemini Live có thể không gửi turnComplete sau interrupted: phải nhả suppressModelAudio
                // ngay sau khi server xác nhận hủy lượt cũ, tránh câm hoàn toàn câu trả lời kế tiếp.
                suppressModelAudio = false;
                userTurnText.setLength(0);
                modelTurnText.setLength(0);
                storyInputTicket = -1;
                userActivityConfirmed = false;
            }
            JSONObject inT = sc.optJSONObject("inputTranscription");
            if (inT != null && inT.has("text")) {
                if (userTurnText.length() == 0) storyInputTicket = story.callerTicket();
                appendTranscript(userTurnText, inT.getString("text"));
                if (!userTurnText.toString().trim().isEmpty()) responseWatchdog.expect(SystemClock.elapsedRealtime());
                publishTranscript("Người dùng: ", userTurnText);
            }
            JSONObject modelTurn = sc.optJSONObject("modelTurn");
            // A completed input/response boundary is safer than substring matching on a partial.
            // Inspect it before enqueuing response audio, so a quiet command gets no spoken reply.
            if ((inT != null && inT.optBoolean("finished", false))
                    || sc.optBoolean("generationComplete", false)
                    || sc.optBoolean("turnComplete", false)
                    || (modelTurn != null && !wasInterrupted)) {
                String heard = userTurnText.toString();
                if (StoryInterrupt.quietPhrase(heard)) {
                    quietEnding = true;
                    sessionInputOpen = false;
                    suppressModelAudio = true;
                    main.postAtFrontOfQueue(() -> {
                        if (gen == sessionGen && !shuttingDown) {
                            endSession(wakeStatus());
                        }
                    });
                    return;
                }
                if (!userActivityConfirmed) {
                    synchronized (wakeTurn) {
                        userActivityConfirmed = wakeTurn.confirmUserSpeech(
                                SystemClock.elapsedRealtime(), heard);
                    }
                }
            }
            if (modelTurn != null && !wasInterrupted) {
                JSONArray parts = modelTurn.optJSONArray("parts");
                if (parts != null) {
                    boolean queuedAnyAudio = false;
                    for (int i = 0; i < parts.length(); i++) {
                        JSONObject inline = parts.getJSONObject(i).optJSONObject("inlineData");
                        if (inline != null && inline.has("data")) {
                            if (suppressModelAudio) continue;
                            byte[] pcm = Base64.decode(inline.getString("data"), Base64.DEFAULT);
                            if (!enqueuePlayback(pcm, gen)) return;
                            long speechAt = firstSpeechAt;
                            if (speechAt > 0) {
                                firstSpeechAt = 0;
                                Log.i(TAG, "speech_to_first_audio_ms=" + (SystemClock.elapsedRealtime() - speechAt));
                            }
                            story.progress(SystemClock.elapsedRealtime());
                            responseWatchdog.progress(SystemClock.elapsedRealtime());
                            isThinking = false;
                            queuedAnyAudio = true;
                        }
                    }
                    // Gemini đã nhận đủ câu hỏi và bắt đầu trả lời trong khi người dùng đã ngừng nói:
                    // đóng lượt mic hiện tại ngay để chuyển sang chế độ nghe ngắt lời.
                    if (queuedAnyAudio && speechHangoverFrames == 0) {
                        boolean closeNow = false;
                        synchronized (wakeTurn) {
                            if (wakeTurn.isOpen() && wakeTurn.hasSentAudio() && !wakeTurn.isAwaitingGreeting()) {
                                wakeTurn.closeTurn();
                                sessionInputOpen = false;
                                closeNow = true;
                            }
                        }
                        if (closeNow) {
                            resetRecognizers = true;
                            main.post(() -> {
                                if (gen == sessionGen && state == State.SESSION && !sessionInputOpen) {
                                    setStatus("Ly Ly đang trả lời…");
                                }
                            });
                        }
                    }
                }
            }
            JSONObject outT = sc.optJSONObject("outputTranscription");
            if (outT != null && outT.has("text")) {
                appendTranscript(modelTurnText, outT.getString("text"));
                story.progress(SystemClock.elapsedRealtime());
                responseWatchdog.progress(SystemClock.elapsedRealtime());
                publishTranscript("Ly Ly: ", modelTurnText);
            }
            if (sc.optBoolean("turnComplete", false)) {
                responseWatchdog.clear();
                firstSpeechAt = 0;
                final boolean greeting;
                synchronized (wakeTurn) {
                    greeting = wakeTurn.isAwaitingGreeting();
                    if (gen == sessionGen) wakeTurn.finishGreeting();
                }
                if (!greeting) {
                    // Hội thoại liên tục: trả lời xong tự mở mic nghe câu tiếp,
                    // Không bắt gọi tên lại; việc tự mở lượt không gia hạn phiên.
                    synchronized (wakeTurn) {
                        sessionInputOpen = wakeTurn.openTurn(SystemClock.elapsedRealtime());
                    }
                    main.post(() -> {
                        if (!shuttingDown && gen == sessionGen && state == State.SESSION
                                && sessionInputOpen) {
                            setStatus("Em nghe đây");
                        }
                    });
                }
                suppressModelAudio = false;
                String userSaid = userTurnText.toString().trim();
                String modelSaid = modelTurnText.toString().trim();
                // Only complete, natural caller utterances may start/resume a story.
                final long now = SystemClock.elapsedRealtime();
                // A delayed turnComplete after barge-in can't resurrect the pre-interruption request.
                final boolean freshStoryInput = !wasInterrupted
                        && story.acceptsCallerTicket(storyInputTicket) && !userSaid.isEmpty();
                if (freshStoryInput && StoryInterrupt.resumePhrase(userSaid)) {
                    story.resume(userSaid, now);
                    synchronized (wakeTurn) { wakeTurn.protectStory(story.protectionUntil(now)); }
                } else if (freshStoryInput && StoryInterrupt.startPhrase(userSaid)) {
                    story.start(userSaid, now);
                    synchronized (wakeTurn) { wakeTurn.protectStory(story.protectionUntil(now)); }
                } else if (freshStoryInput && StoryInterrupt.haltPhrase(userSaid)) {
                    stopStoryByCommand();
                } else if (freshStoryInput) {
                    // A new question is not a request to keep narrating the previous story.
                    pauseStory();
                }
                endAfterTurn = StoryInterrupt.endPhrase(userSaid);
                if (endAfterTurn) pauseStory();
                userTurnText.setLength(0);
                modelTurnText.setLength(0);
                storyInputTicket = -1;
                userActivityConfirmed = false;
                // History storage is auxiliary: a locked/corrupt database must not
                // prevent the audio/story state machine from completing this turn.
                try {
                    if (!userSaid.isEmpty()) Db.get(this).addChat(SpeakerHint.chatRole(speakerAddress), userSaid);
                    if (!modelSaid.isEmpty()) Db.get(this).addChat("Ly Ly", modelSaid);
                } catch (RuntimeException e) {
                    Log.w(TAG, "Không lưu được nhật ký lượt nói", e);
                }
                if (endAfterTurn) {
                    scheduleEndAfterPlayback(gen, SystemClock.elapsedRealtime() + 12_000L);
                } else if (story.active(now)) {
                    int ticket = story.complete(modelSaid, now);
                    if (ticket != 0) {
                        synchronized (wakeTurn) { wakeTurn.protectStory(story.protectionUntil(now)); }
                        // Wait until almost all queued audio plays, then continue the same story.
                        scheduleStoryContinuation(gen, ticket);
                    } else {
                        synchronized (wakeTurn) { wakeTurn.finishStory(now); }
                    }
                } else {
                    synchronized (wakeTurn) { wakeTurn.finishStory(now); }
                }
                main.post(this::scheduleSessionSleep);
            }
        } catch (Exception e) {
            Log.w(TAG, "Đọc tin máy chủ lỗi", e);
        }
    }

    private void scheduleEndAfterPlayback(int gen, long deadlineMs) {
        main.postDelayed(() -> {
            if (gen != sessionGen || state != State.SESSION || !endAfterTurn) return;
            if (playbackPending() && SystemClock.elapsedRealtime() < deadlineMs) {
                scheduleEndAfterPlayback(gen, deadlineMs);
                return;
            }
            endSession("Đang nghe — gọi “Ly Ly” hoặc “Ly Ly ơi” nhé");
        }, 350L);
    }

    private void scheduleStoryContinuation(int gen, int ticket) {
        main.postDelayed(() -> {
            final long now = SystemClock.elapsedRealtime();
            if (gen != sessionGen || state != State.SESSION || quietEnding
                    || ws == null || !story.pending(ticket, now)) return;
            synchronized (wakeTurn) {
                if (wakeTurn.remaining(now) == 0) return;
                if (wakeTurn.hasSentAudio()) {
                    // A real utterance started during the gap; let it take precedence.
                    pauseStory();
                    return;
                }
            }
            int buffered;
            synchronized (playbackQueueLock) { buffered = queuedPlaybackBytes; }
            if (buffered > STORY_CONTINUE_LOW_WATER_BYTES) {
                scheduleStoryContinuation(gen, ticket);
                return;
            }
            try {
                boolean sendFailed;
                synchronized (story) {
                    // Keep claim and non-blocking WebSocket send ordered against pause.
                    if (gen != sessionGen) return;
                    if (suppressModelAudio) {
                        // The caller interrupted, so cancel this ticket instead of leaving it pending.
                        story.pause();
                        return;
                    }
                    String instruction = story.claim(ticket, SystemClock.elapsedRealtime());
                    if (instruction == null) return;
                    JSONObject cont = new JSONObject();
                    cont.put("realtimeInput", new JSONObject().put("text", instruction));
                    WebSocket socket = ws;
                    sendFailed = socket == null || !socket.send(cont.toString());
                }
                if (sendFailed) failAndMaybeReconnect(gen, ws, true);
                else watchStoryResponse(gen, ticket);
            } catch (Exception ignored) { failAndMaybeReconnect(gen, ws, true); }
        }, 400L);
    }

    private void watchConversationResponse(int gen) {
        if (shuttingDown || gen != sessionGen || state != State.SESSION) return;
        if (!playbackPending() && responseWatchdog.stalled(SystemClock.elapsedRealtime())) {
            setStatus("Phiên chậm phản hồi, em đang kết nối lại…");
            responseWatchdog.clear();
            failAndMaybeReconnect(gen, ws, true);
            return;
        }
        main.postDelayed(() -> watchConversationResponse(gen), 5_000L);
    }

    private void watchStoryResponse(int gen, int ticket) {
        main.postDelayed(() -> {
            long now = SystemClock.elapsedRealtime();
            if (shuttingDown || gen != sessionGen || state != State.SESSION
                    || !story.awaiting(ticket, now)) return;
            if (!playbackPending() && story.stalled(ticket, now)) {
                setStatus("Đoạn kể bị gián đoạn, em đang nối lại…");
                failAndMaybeReconnect(gen, ws, true);
                return;
            }
            watchStoryResponse(gen, ticket);
        }, 5_000L);
    }

    private void pauseStory() {
        storyRecoveryTicket = 0;
        story.pause();
        finishStoryGrace();
    }

    private void interruptStory() {
        storyRecoveryTicket = 0;
        story.interrupt();
        finishStoryGrace();
    }

    private void finishStoryGrace() {
        boolean shortened;
        synchronized (wakeTurn) { shortened = wakeTurn.finishStory(SystemClock.elapsedRealtime()); }
        if (shortened) main.post(this::scheduleSessionSleep);
    }

    private boolean sendContextSilent(WebSocket socket, String text) throws Exception {
        JSONArray parts = new JSONArray().put(new JSONObject().put("text", text));
        JSONObject turn = new JSONObject().put("role", "user").put("parts", parts);
        JSONObject cc = new JSONObject()
                .put("turns", new JSONArray().put(turn))
                .put("turnComplete", false);
        return socket.send(new JSONObject().put("clientContent", cc).toString());
    }

    private static void appendTranscript(StringBuilder text, String part) {
        int count = Math.min(4096 - text.length(), part.length());
        if (count > 0) text.append(part, 0, count);
    }

    private boolean transcriptPosted;
    private void publishTranscript(String who, StringBuilder text) {
        if (shuttingDown) return;
        lastTranscript = who + text;
        synchronized (transcriptLock) {
            if (transcriptPosted) return;
            transcriptPosted = true;
        }
        main.postDelayed(() -> {
            synchronized (transcriptLock) { transcriptPosted = false; }
            if (!shuttingDown && state == State.SESSION) {
                sendBroadcast(new Intent(ACTION_STATUS).setPackage(getPackageName()));
            }
        }, 150L);
    }

    private final Object transcriptLock = new Object();
    private volatile long lastPlaybackAt = 0;
    private volatile long playbackFramesWritten;
    private volatile boolean playbackWriting;
    private final Object playbackQueueLock = new Object();
    private final ConnectAudioBuffer liveOnset = new ConnectAudioBuffer(
            SAMPLE_RATE * 2 * 320 / 1000, SAMPLE_RATE * 2 * 150 / 1000,
            SAMPLE_RATE * 2 * 80 / 1000);

    private boolean playbackPending() {
        AudioTrack output = track;
        synchronized (playbackQueueLock) {
            if (playbackWriting || !playQueue.isEmpty()) return true;
        }
        long drainWindowMs = bluetoothSpeakerMode ? 550L : 400L;
        if (output == null || System.currentTimeMillis() - lastPlaybackAt > drainWindowMs) return false;
        try {
            // Chừa dung sai 10ms (240 frame ở 24kHz) phòng HAL Samsung dừng hụt vài frame cuối.
            return Integer.toUnsignedLong(output.getPlaybackHeadPosition()) + 240L < playbackFramesWritten;
        } catch (IllegalStateException ex) {
            return false;
        }
    }
    private double noiseFloor = 120.0;
    // Ngắt lời: mức vọng loa đo thích ứng + đếm khung tiếng người chen vào.
    private double echoBaseline = 800.0;
    private int echoSamples;
    private int audioSessionGen = -1;
    private final ArrayDeque<byte[]> bargeOnset = new ArrayDeque<>();
    private static final int BARGE_CONFIRM_BYTES = SAMPLE_RATE * 2 * 120 / 1000;
    private int bargeOnsetBytes;
    private volatile boolean suppressModelAudio = false;
    private volatile long bargeCooldownUntil = 0;

    /** Dừng phát tiếng Ly Ly ngay lập tức và chuyển sang nghe người đối thoại. */
    private void triggerBargeIn() {
        suppressModelAudio = true;
        bargeCooldownUntil = System.currentTimeMillis() + 1500;
        interruptStory();
        synchronized (playbackQueueLock) {
            playQueue.clear();
            queuedPlaybackBytes = 0;
            flushPlaybackRequested = true;
            playbackQueueLock.notifyAll();
        }
        mouthLevel = 0f;
        Log.i(TAG, "Ngắt lời: dừng phát, chuyển sang nghe");
        main.post(() -> setStatus("Em dừng rồi, đang nghe đây"));
    }

    private void stopStoryByCommand() {
        if (!story.active(SystemClock.elapsedRealtime())) return;
        triggerBargeIn();
        // This is called after turnComplete; the next response must not be muted.
        suppressModelAudio = false;
    }

    private void clearBargeOnset() {
        bargeOnset.clear();
        bargeOnsetBytes = 0;
    }

    private boolean sendPcm(WebSocket socket, byte[] chunk) throws Exception {
        JSONObject audio = new JSONObject();
        audio.put("data", Base64.encodeToString(chunk, Base64.NO_WRAP));
        audio.put("mimeType", "audio/pcm;rate=16000");
        JSONObject msg = new JSONObject();
        msg.put("realtimeInput", new JSONObject().put("audio", audio));
        return socket.send(msg.toString());
    }

    private boolean hasBuiltInAecRoute() {
        if (!captureAecVerified || bluetoothSpeakerMode) return false;
        AudioTrack output = track;
        AudioRecord input = recorder;
        if (output == null || input == null) return false;
        android.media.AudioDeviceInfo speaker = output.getRoutedDevice();
        android.media.AudioDeviceInfo mic = input.getRoutedDevice();
        return speaker != null && speaker.getType() == android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
                && mic != null && mic.getType() == android.media.AudioDeviceInfo.TYPE_BUILTIN_MIC;
    }

    /** Hội thoại hai chiều như cuộc gọi: trong phiên mic mở liên tục,
        cổng nhiễu/vọng loa trong sendAudioChunk lo phần lọc. */
    private void processLiveMic(byte[] buf, int n) {
        if (quietEnding) return;
        synchronized (wakeTurn) {
            if (wakeTurn.remaining(SystemClock.elapsedRealtime()) == 0) return;
        }
        if (state == State.SESSION && setupComplete && !ttsSpeaking) {
            boolean readyToStream = true;
            synchronized (wakeTurn) {
                long now = SystemClock.elapsedRealtime();
                if (wakeTurn.isAwaitingGreeting()) {
                    if (wakeTurn.openAfterGreeting(now, playbackPending())) {
                        liveOnset.clear();
                        pcmBatch.reset();
                        speechHangoverFrames = 0;
                        if (!bluetoothSpeakerMode) lastPlaybackAt = 0;
                        main.post(() -> {
                            if (state == State.SESSION) setStatus("Em nghe đây");
                        });
                    } else {
                        readyToStream = false;
                    }
                } else if (!wakeTurn.isOpen()) {
                    readyToStream = wakeTurn.openTurn(now);
                }
                sessionInputOpen = readyToStream && wakeTurn.isOpen();
            }
            if (readyToStream) sendAudioChunk(buf, n);
            else micLevel = 0f;
            return;
        }
        boolean turnOpen;
        boolean shouldClose;
        synchronized (wakeTurn) {
            long now = SystemClock.elapsedRealtime();
            shouldClose = wakeTurn.shouldCloseTurn(now);
            if (!shouldClose && wakeTurn.isAwaitingGreeting()) {
                if (wakeTurn.openAfterGreeting(now, playbackPending())) {
                    sessionInputOpen = true;
                    liveOnset.clear();
                    pcmBatch.reset();
                    speechHangoverFrames = 0;
                    // Loa trong có AEC thì mở nghe ngay; loa Bluetooth A2DP giữ chặn vọng ngắn.
                    if (!bluetoothSpeakerMode) lastPlaybackAt = 0;
                    main.post(() -> {
                        if (state == State.SESSION) setStatus("Em nghe đây");
                    });
                } else {
                    return;
                }
            }
            turnOpen = !shouldClose && wakeTurn.isOpen();
        }
        if (shouldClose) {
            closeLiveMic();
            liveOnset.clear();
            resetRecognizers = true;
            return;
        }
        if (turnOpen) {
            sendAudioChunk(buf, n);
            return;
        }
        if (ttsSpeaking) return;
        double r = rms(buf, n);
        long nowWall = System.currentTimeMillis();
        boolean playingAnswer = nowWall - lastPlaybackAt < 350 || !playQueue.isEmpty();
        if (playingAnswer && !suppressModelAudio) {
            // Vẫn hiệu chuẩn vọng loa và cho phép ngắt lời ngay cả khi lượt mic trước đã đóng.
            double gate = AudioGate.noiseGate(noiseFloor);
            boolean quietRoute = echoSamples >= 10 && cachedBuiltInAecRoute;
            double candidate = AudioGate.bargeCandidateLevel(echoBaseline, gate, quietRoute);
            if (nowWall >= bargeCooldownUntil && r >= candidate) {
                bargeOnset.addLast(java.util.Arrays.copyOf(buf, n));
                bargeOnsetBytes += n;
                if (bargeOnsetBytes >= BARGE_CONFIRM_BYTES) {
                    WebSocket socket = ws;
                    int gen = sessionGen;
                    triggerBargeIn();
                    boolean opened;
                    synchronized (wakeTurn) {
                        long nowMono = SystemClock.elapsedRealtime();
                        opened = wakeTurn.openTurn(nowMono);
                        sessionInputOpen = opened;
                        liveOnset.clear();
                    }
                    pcmBatch.reset();
                    speechHangoverFrames = SPEECH_HANGOVER_FRAMES;
                    main.removeCallbacks(sleepWhenIdle);
                    main.postDelayed(sleepWhenIdle, WakeTurnGate.SESSION_IDLE_MS);
                    if (opened && socket != null) {
                        boolean sent = flushBargeOnset(socket, gen);
                        if (sent) {
                            synchronized (wakeTurn) {
                                wakeTurn.recorded(SystemClock.elapsedRealtime(), true);
                            }
                        }
                    } else {
                        clearBargeOnset();
                    }
                    return;
                }
            } else {
                clearBargeOnset();
                if (r < AudioGate.bargeLevel(echoBaseline)) {
                    echoBaseline = echoSamples == 0 ? Math.max(600.0, r)
                            : echoBaseline * 0.90 + r * 0.10;
                    if (echoSamples < 100) echoSamples++;
                }
            }
        } else {
            clearBargeOnset();
            if (!playingAnswer) {
                echoSamples = 0;
                echoBaseline = Math.max(600.0, echoBaseline * 0.995);
                noiseFloor = AudioGate.adaptAmbientNoiseFloor(noiseFloor, r);
            }
        }
        // Khi loa phát, Vosk chỉ nhận tín hiệu mic đủ lớn hơn vọng; vẫn xử lý trên máy.
        if (!playingAnswer) feedVosk(buf, n, true);
        else if (r >= AudioGate.echoCut(AudioGate.noiseGate(noiseFloor), echoBaseline)) {
            feedVosk(buf, n, true);
        } else {
            java.util.Arrays.fill(buf, 0, n, (byte) 0);
            feedVosk(buf, n, true);
        }
    }

    private boolean flushBargeOnset(WebSocket socket, int gen) {
        try {
            ByteArrayOutputStream merged = new ByteArrayOutputStream(bargeOnsetBytes);
            while (!bargeOnset.isEmpty()) {
                byte[] f = bargeOnset.removeFirst();
                merged.write(f, 0, f.length);
            }
            clearBargeOnset();
            byte[] data = merged.toByteArray();
            if (data.length == 0) return true;
            boolean ok = sendPcm(socket, data);
            if (!ok) main.post(() -> failAndMaybeReconnect(gen, socket, true));
            return ok;
        } catch (Exception e) {
            clearBargeOnset();
            Log.w(TAG, "Gửi onset ngắt lời lỗi", e);
            return false;
        }
    }

    private void closeLiveMic() {
        WebSocket socket = ws;
        int gen = sessionGen;
        byte[] tail = pcmBatch.size() > 0 ? pcmBatch.toByteArray() : null;
        pcmBatch.reset();
        speechHangoverFrames = 0;
        boolean sent;
        synchronized (wakeTurn) {
            sent = wakeTurn.closeTurn();
            sessionInputOpen = false;
        }
        if (tail != null && socket != null && sent) {
            try { sendPcm(socket, tail); } catch (Exception ignored) { }
        }
        // Người dùng đã nói xong lượt mới: đảm bảo câu trả lời kế tiếp không bị câm.
        if (sent) suppressModelAudio = false;
        main.post(() -> {
            if (gen == sessionGen && state == State.SESSION && !sessionInputOpen) {
                setStatus(sent ? "Đã nghe xong · gọi “Ly Ly” để nói tiếp"
                        : "Phiên vẫn mở · gọi “Ly Ly” để nói tiếp");
            }
        });
        if (!sent || socket == null) return;
        try {
            JSONObject input = new JSONObject().put("audioStreamEnd", true);
            socket.send(new JSONObject().put("realtimeInput", input).toString());
        } catch (Exception e) {
            Log.w(TAG, "Không kết thúc được lượt mic", e);
        }
    }

    private byte[] normalizeLiveGain(byte[] buf, int n, double r, double floor) {
        double want = AudioGate.liveGain(r, floor);
        smoothLiveGain += (want - smoothLiveGain) * 0.22;
        if (Math.abs(smoothLiveGain - 1.0) < 0.05) {
            return java.util.Arrays.copyOf(buf, n);
        }
        byte[] out = new byte[n];
        for (int i = 0; i + 1 < n; i += 2) {
            int v = (buf[i] & 0xff) | (buf[i + 1] << 8);
            int g = (int) Math.round(v * smoothLiveGain);
            g = Math.max(-32000, Math.min(32000, g));
            out[i] = (byte) (g & 0xff);
            out[i + 1] = (byte) ((g >> 8) & 0xff);
        }
        return out;
    }

    private void sendAudioChunk(byte[] buf, int n) {
        WebSocket socket = ws;
        int gen = sessionGen;
        if (socket == null || quietEnding) return;
        if (audioSessionGen != gen) {
            audioSessionGen = gen;
            clearBargeOnset();
            echoSamples = 0;
            echoBaseline = 800.0;
            smoothLiveGain = 1.0;
            speechHangoverFrames = 0;
            pcmBatch.reset();
            liveOnset.clear();
        }
        try {
            double r = rms(buf, n);
            long now = System.currentTimeMillis();
            boolean modelSpeaking = now - lastPlaybackAt < 350 || !playQueue.isEmpty();
            if (r < noiseFloor * 1.4) noiseFloor = Math.max(30.0, noiseFloor * 0.97 + r * 0.03);
            double gate = AudioGate.liveSpeechGate(noiseFloor);
            boolean overPlayback = modelSpeaking && !suppressModelAudio;
            if (overPlayback) {
                boolean quietRoute = echoSamples >= 10 && cachedBuiltInAecRoute;
                double candidate = AudioGate.bargeCandidateLevel(echoBaseline, gate, quietRoute);
                if (now >= bargeCooldownUntil && r >= candidate) {
                    bargeOnset.addLast(java.util.Arrays.copyOf(buf, n));
                    bargeOnsetBytes += n;
                    if (bargeOnsetBytes >= BARGE_CONFIRM_BYTES) {
                        triggerBargeIn();
                        pcmBatch.reset();
                        speechHangoverFrames = SPEECH_HANGOVER_FRAMES;
                        if (flushBargeOnset(socket, gen)) {
                            synchronized (wakeTurn) {
                                wakeTurn.recorded(SystemClock.elapsedRealtime(), true);
                            }
                        }
                        return;
                    }
                } else {
                    clearBargeOnset();
                    if (r < AudioGate.bargeLevel(echoBaseline)) {
                        echoBaseline = echoSamples == 0 ? Math.max(600.0, r)
                                : echoBaseline * 0.90 + r * 0.10;
                        if (echoSamples < 100) echoSamples++;
                    }
                }
            } else {
                clearBargeOnset();
                if (!modelSpeaking) {
                    echoSamples = 0;
                    echoBaseline = Math.max(600.0, echoBaseline * 0.995);
                }
            }
            boolean alreadySent;
            synchronized (wakeTurn) {
                alreadySent = wakeTurn.hasSentAudio();
            }
            // Chặn rung trầm trước khi mở luồng; không cắt nguyên âm giọng trầm giữa câu.
            boolean silence = bargeOnsetBytes > 0 || AudioGate.replaceWithSilence(
                    modelSpeaking, suppressModelAudio, 0, r, echoBaseline, gate)
                    || (!alreadySent && !modelSpeaking && !AudioGate.hasSpeechBandEnergy(buf, n));
            micLevel = (!silence && !overPlayback)
                    ? (float) Math.min(1.0, Math.max(0.08, r / 3500.0))
                    : micLevel * 0.72f;
            if (micLevel < 0.02f) micLevel = 0f;
            if (!alreadySent) {
                if (overPlayback) {
                    liveOnset.clear();
                    return;
                }
                byte[] boosted = silence ? buf : normalizeLiveGain(buf, n, r, noiseFloor);
                if (liveOnset.addAndReady(boosted, n, !silence)) {
                    ArrayDeque<byte[]> onset = liveOnset.takeSpeechChunked(CONNECT_CHUNK_BYTES);
                    while (!onset.isEmpty()) {
                        if (!sendPcm(socket, onset.removeFirst())) {
                            main.post(() -> failAndMaybeReconnect(gen, socket, true));
                            return;
                        }
                    }
                    speechHangoverFrames = SPEECH_HANGOVER_FRAMES;
                    long sentAt = SystemClock.elapsedRealtime();
                    firstSpeechAt = sentAt;
                    responseWatchdog.expect(sentAt);
                    synchronized (wakeTurn) {
                        wakeTurn.recorded(sentAt, true);
                    }
                }
                return;
            }
            byte[] frameToQueue;
            if (!silence) {
                speechHangoverFrames = SPEECH_HANGOVER_FRAMES;
                responseWatchdog.progress(SystemClock.elapsedRealtime());
                frameToQueue = normalizeLiveGain(buf, n, r, noiseFloor);
            } else if (!overPlayback && speechHangoverFrames > 0) {
                // Giữ nguyên 240ms đuôi phụ âm cuối câu rồi mới gửi im lặng sạch cho VAD Gemini.
                speechHangoverFrames--;
                frameToQueue = java.util.Arrays.copyOf(buf, n);
            } else {
                frameToQueue = new byte[n];
            }
            pcmBatch.write(frameToQueue, 0, frameToQueue.length);
            if (pcmBatch.size() >= PCM_BATCH_BYTES) {
                byte[] batch = pcmBatch.toByteArray();
                pcmBatch.reset();
                if (sendPcm(socket, batch)) {
                    synchronized (wakeTurn) {
                        wakeTurn.recorded(SystemClock.elapsedRealtime(), !silence);
                    }
                } else {
                    main.post(() -> failAndMaybeReconnect(gen, socket, true));
                }
            } else {
                synchronized (wakeTurn) {
                    wakeTurn.recorded(SystemClock.elapsedRealtime(), !silence);
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "Gửi audio lỗi", e);
        }
    }

    private void scheduleSessionSleep() {
        main.removeCallbacks(sleepWhenIdle);
        long remaining;
        synchronized (wakeTurn) {
            remaining = wakeTurn.remaining(SystemClock.elapsedRealtime());
        }
        main.postDelayed(sleepWhenIdle, remaining);
    }

    private void checkSessionIdle() {
        if (state != State.SESSION && state != State.CONNECTING) return;
        long remaining;
        synchronized (wakeTurn) {
            remaining = wakeTurn.remaining(SystemClock.elapsedRealtime());
        }
        if (remaining > 0) {
            main.removeCallbacks(sleepWhenIdle);
            main.postDelayed(sleepWhenIdle, remaining);
        } else if (state == State.SESSION && playbackPending()) {
            // Không cắt ngang câu Ly Ly đang đọc ở phút thứ 3; chờ nói hết câu rồi đóng.
            main.removeCallbacks(sleepWhenIdle);
            main.postDelayed(sleepWhenIdle, 1000L);
        } else {
            endSession("Đã đóng phiên sau 3 phút. Gọi “Ly Ly” để mở lại.");
        }
    }

    private void endSession(String status) {
        endSession(status, false);
    }

    private void endSession(String status, boolean retainAddressDeadline) {
        main.removeCallbacks(sleepWhenIdle);
        synchronized (wakeTurn) {
            if (retainAddressDeadline) wakeTurn.closeTurn();
            else wakeTurn.reset();
        }
        sessionEndRequested = true;
        resumeHandle = null;
        storyRecoveryTicket = 0;
        story.reset();
        clearRecentPcm();
        reconnectAttempts = 0;
        sessionGen++;
        cleanupSession();
        restoreAudioRoute();
        abandonAudioFocus();
        dismissFaceNotification();
        if (!shuttingDown && state != State.REMINDING && state != State.STOPPED) {
            state = State.WAKE;
            setStatus(status);
        }
        resetRecognizers = true;
        if (state == State.WAKE) drainQueuedReminder();
    }

    private void cleanupSession() {
        synchronized (connectAudioLock) {
            if (!wakePending) connectAudio.clear();
        }
        setupComplete = false;
        sessionInputOpen = false;
        micLevel = 0f;
        isThinking = false;
        synchronized (wakeTurn) {
            wakeTurn.closeTurn();
            liveOnset.clear();
            firstAddressedTurn = false;
        }
        WebSocket old = ws;
        ws = null;
        if (old != null) {
            try { old.close(1000, "done"); } catch (Exception ignored) { }
        }
        stopPlayback();
        releaseWakeLock();
    }

    private boolean enqueuePlayback(byte[] pcm, int gen) {
        synchronized (playbackQueueLock) {
            if (shuttingDown || gen != sessionGen || track == null) return false;
            if (pcm.length > MAX_PLAYBACK_BYTES - queuedPlaybackBytes) {
                // Fail the current response visibly instead of keeping unbounded stale audio.
                if (!suppressModelAudio) {
                    suppressModelAudio = true;
                    main.post(() -> {
                        if (gen == sessionGen) endSession("Loa phát không kịp. Em đã dừng câu trả lời; anh gọi lại nhé.");
                    });
                }
                return false;
            }
            playQueue.offer(pcm);
            queuedPlaybackBytes += pcm.length;
            playbackQueueLock.notifyAll();
            return true;
        }
    }

    private boolean startPlayback(int gen) {
        synchronized (playbackQueueLock) {
            if (shuttingDown || gen != sessionGen) return false;
            stopPlayback();
        }
        AudioTrack output = null;
        try {
            int bufSize = AudioTrack.getMinBufferSize(24000,
                    AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
            output = new AudioTrack.Builder()
                    .setAudioAttributes(new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build())
                    .setAudioFormat(new AudioFormat.Builder()
                            .setSampleRate(24000)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .build())
                    .setBufferSizeInBytes(Math.max(bufSize, 24000))
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build();
            preferBuiltInSpeaker(output);
            output.play();
            final AudioTrack player = output;
            synchronized (playbackQueueLock) {
                if (shuttingDown || gen != sessionGen) return false;
                suppressModelAudio = false;
                flushPlaybackRequested = false;
                lastPlaybackAt = 0;
                playbackFramesWritten = 0;
                playbackWriting = false;
                bargeCooldownUntil = System.currentTimeMillis() + BARGE_GUARD_MS;
                int generation = ++playGen;
                track = player;
                playThread = new Thread(() -> playbackLoop(player, generation, gen), "lyly-play");
                playThread.start();
            }
            output = null; // reader thread now owns the AudioTrack
            return true;
        } catch (RuntimeException e) {
            Log.w(TAG, "Không khởi động được loa", e);
            return false;
        } finally {
            if (output != null) releasePlayer(output);
        }
    }

    private void playbackLoop(AudioTrack player, int generation, int session) {
        try {
            while (playGen == generation && !shuttingDown && !Thread.currentThread().isInterrupted()) {
                byte[] pcm;
                boolean flush;
                synchronized (playbackQueueLock) {
                    if (playGen != generation || shuttingDown) break;
                    if (!flushPlaybackRequested && playQueue.isEmpty()) playbackQueueLock.wait(100);
                    if (playGen != generation || shuttingDown) break;
                    flush = flushPlaybackRequested;
                    flushPlaybackRequested = false;
                    pcm = playQueue.poll();
                    if (pcm != null) queuedPlaybackBytes -= pcm.length;
                    playbackWriting = pcm != null;
                }
                if (flush) {
                    player.pause();
                    player.flush();
                    player.play();
                    if (playGen == generation) playbackFramesWritten = 0;
                }
                if (pcm != null && !suppressModelAudio) {
                    mouthLevel = (float) Math.min(1.0, rms(pcm, pcm.length) / 9000.0);
                    int offset = 0;
                    int consecutiveStalls = 0;
                    while (offset < pcm.length && playGen == generation
                            && !shuttingDown && !suppressModelAudio && !flushPlaybackRequested) {
                        int written = player.write(pcm, offset, Math.min(1920, pcm.length - offset),
                                AudioTrack.WRITE_NON_BLOCKING);
                        if (written < 0 || consecutiveStalls >= 400) {
                            throw new IllegalStateException("Loa không ghi được: " + written);
                        }
                        if (written == 0) {
                            consecutiveStalls++;
                            Thread.sleep(10);
                            continue;
                        }
                        consecutiveStalls = 0;
                        offset += written;
                        if (playGen == generation) {
                            playbackFramesWritten += written / 2;
                            lastPlaybackAt = System.currentTimeMillis();
                        }
                    }
                }
                if (playGen == generation) {
                    playbackWriting = false;
                    mouthLevel = 0f;
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException e) {
            Log.w(TAG, "Loa dừng ngoài dự kiến", e);
            main.post(() -> {
                if (!shuttingDown && session == sessionGen && playGen == generation) {
                    endSession("Loa không phát được. Em vẫn chờ gọi tên.");
                }
            });
        } finally {
            releasePlayer(player);
        }
    }

    private static void releasePlayer(AudioTrack player) {
        try { player.pause(); } catch (RuntimeException ignored) { }
        try { player.flush(); } catch (RuntimeException ignored) { }
        try { player.release(); } catch (RuntimeException ignored) { }
    }

    private void stopPlayback() {
        synchronized (playbackQueueLock) {
            playGen++;
            playQueue.clear();
            queuedPlaybackBytes = 0;
            flushPlaybackRequested = false;
            playbackWriting = false;
            track = null;
            mouthLevel = 0f;
            Thread worker = playThread;
            playThread = null;
            if (worker != null) worker.interrupt();
        }
    }

    // ---------- Công cụ lịch nhắc cho Gemini gọi ----------

    private JSONObject postToVercel(String path, JSONObject body, int timeoutMs) throws Exception {
        String base = ServerAddress.resolve(prefs.getString("vercel_url", ""));
        String secret = prefs.getString("device_secret", "").trim();
        okhttp3.Request req = new okhttp3.Request.Builder().url(base + path)
                .header("x-device-secret", secret)
                .post(okhttp3.RequestBody.create(body.toString(),
                        okhttp3.MediaType.parse("application/json")))
                .build();
        okhttp3.OkHttpClient client = http.newBuilder()
                .readTimeout(timeoutMs, TimeUnit.MILLISECONDS).build();
        try (okhttp3.Response resp = client.newCall(req).execute()) {
            String text = resp.body() != null ? resp.body().string() : "{}";
            if (!resp.isSuccessful()) throw new Exception("Vercel " + path + " lỗi " + resp.code());
            return new JSONObject(text);
        }
    }

    private String fetchEmbedding(String text) {
        try {
            JSONObject resp = postToVercel("/api/embed",
                    new JSONObject().put("text", text), 10000);
            JSONArray values = resp.optJSONArray("values");
            return values != null && values.length() > 0 ? values.toString() : null;
        } catch (Exception e) {
            Log.w(TAG, "Embedding lỗi, dùng tra từ khóa", e);
            return null;
        }
    }

    private double[] parseVector(String json) {
        if (json == null || json.isEmpty()) return null;
        try {
            JSONArray a = new JSONArray(json);
            int n = a.length();
            if (n == 0) return null;
            double[] out = new double[n];
            for (int i = 0; i < n; i++) out[i] = a.getDouble(i);
            return out;
        } catch (Exception e) {
            return null;
        }
    }

    private double cosine(double[] qVec, double qNorm, String bJson) {
        if (qVec == null || qNorm == 0 || bJson == null) return 0;
        try {
            JSONArray b = new JSONArray(bJson);
            int n = Math.min(qVec.length, b.length());
            double dot = 0, nb = 0;
            for (int i = 0; i < n; i++) {
                double y = b.getDouble(i);
                dot += qVec[i] * y;
                nb += y * y;
            }
            return nb == 0 ? 0 : dot / (qNorm * Math.sqrt(nb));
        } catch (Exception e) {
            return 0;
        }
    }

    private void handleToolCall(JSONObject toolCall, int gen) {
        new Thread(() -> {
            try {
                JSONArray calls = toolCall.getJSONArray("functionCalls");
                JSONArray responses = new JSONArray();
                for (int i = 0; i < calls.length(); i++) {
                    if (shuttingDown || gen != sessionGen) return;
                    JSONObject fc = calls.getJSONObject(i);
                    String name = fc.getString("name");
                    JSONObject args = fc.optJSONObject("args");
                    if (args == null) args = new JSONObject();
                    JSONObject result;
                    try {
                        result = executeTool(name, args);
                        if ("create_reminder".equals(name) || "delete_reminder".equals(name)) {
                            main.post(this::notifyRemindersChanged);
                        }
                    } catch (Exception e) {
                        result = new JSONObject().put("error", String.valueOf(e.getMessage()));
                    }
                    result.put("device_now", deviceNowIso());
                    JSONObject fr = new JSONObject();
                    fr.put("name", name);
                    if (fc.has("id")) fr.put("id", fc.getString("id"));
                    fr.put("response", new JSONObject().put("result", result));
                    responses.put(fr);
                }
                if (gen != sessionGen || ws == null) return;
                JSONObject msg = new JSONObject();
                msg.put("toolResponse", new JSONObject().put("functionResponses", responses));
                ws.send(msg.toString());
            } catch (Exception e) {
                Log.w(TAG, "Xử lý toolCall lỗi", e);
            } finally {
                if (gen == sessionGen) isThinking = false;
            }
        }, "beibei-tool").start();
    }

    private JSONObject executeTool(String name, JSONObject args) throws Exception {
        Db db = Db.get(this);
        switch (name) {
            case "current_time":
                return new JSONObject()
                        .put("datetime_iso", deviceNowIso())
                        .put("timezone", "Asia/Ho_Chi_Minh");
            case "create_reminder": {
                String title = args.getString("title").trim();
                String iso = args.getString("datetime_iso").trim();
                // Thiếu múi giờ thì hiểu là GMT+7, không theo giờ máy.
                if (!iso.matches(".*([+-]\\d{2}:?\\d{2}|Z)$")) iso = iso + "+07:00";
                long parsed = OffsetDateTime.parse(iso).toInstant().toEpochMilli();
                boolean daily = args.optBoolean("repeat_daily", false);
                long now = System.currentTimeMillis();
                boolean rolled = false;
                long at;
                if (daily) {
                    at = ScheduleMath.nextDaily(parsed, now);
                    if (parsed > now + 366L * ScheduleMath.DAY_MS) {
                        return new JSONObject().put("error",
                                "Thời điểm quá xa (hơn một năm), hãy hỏi lại anh");
                    }
                    if (at < 0) {
                        return new JSONObject().put("error",
                                "Thời điểm không hợp lệ, hãy hỏi lại anh");
                    }
                } else {
                    if (parsed > now + 366L * ScheduleMath.DAY_MS) {
                        return new JSONObject().put("error",
                                "Thời điểm quá xa (hơn một năm), hãy hỏi lại anh");
                    }
                    at = ScheduleMath.normalizeOneShot(parsed, now);
                    if (at < 0) {
                        return new JSONObject().put("error",
                                "Thời điểm đã qua, hãy hỏi anh chọn giờ khác");
                    }
                    rolled = at != parsed;
                }
                // Chống đặt trùng cùng nội dung cùng giờ gây nhắc chồng vòng lặp.
                for (Db.Reminder r : db.listReminders(true)) {
                    if (r.title.equalsIgnoreCase(title) && Math.abs(r.triggerAt - at) < 60000) {
                        return new JSONObject().put("ok", true).put("id", r.id)
                                .put("title", title).put("time", Db.fmtTime(r.triggerAt))
                                .put("note", "Lịch này đã có rồi, không đặt trùng");
                    }
                }
                long id = db.addReminder(title, at, daily);
                Alarms.scheduleAt(this, id, at, false);
                JSONObject created = new JSONObject().put("ok", true).put("id", id)
                        .put("title", title).put("time", Db.fmtTime(at))
                        .put("repeat_daily", daily);
                if (rolled) {
                    created.put("note", "Giờ đã qua trong hôm nay nên em đặt sang ngày hôm sau");
                }
                return created;
            }
            case "list_reminders":
                return new JSONObject().put("reminders", db.remindersJson());
            case "delete_reminder": {
                long id = args.getLong("id");
                Alarms.cancel(this, id);
                return new JSONObject().put("ok", db.deleteReminder(id));
            }
            case "change_voice": {
                String v = args.getString("voice_name").trim();
                java.util.List<String> allowed = java.util.Arrays.asList(
                        "Leda","Aoede","Kore","Autonoe","Laomedeia",
                        "Callirrhoe","Erinome","Achernar","Sulafat","Vindemiatrix");
                String match = null;
                for (String a : allowed) if (a.equalsIgnoreCase(v)) match = a;
                if (match == null) return new JSONObject().put("error", "Giọng không có trong danh sách 10 giọng nữ");
                prefs.edit().putString("voice_name", match).apply();
                final String chosen = match;
                // Chờ Ly Ly nói xong câu xác nhận mới nối lại với giọng mới và giữ nguyên mạch hội thoại.
                final int voiceSessionGen = sessionGen;
                main.postDelayed(() -> scheduleVoiceReconnect(
                        voiceSessionGen, chosen, SystemClock.elapsedRealtime() + 10_000L), 2500L);
                return new JSONObject().put("ok", true).put("voice", chosen)
                        .put("note", "Giọng mới sẽ áp dụng khi phiên nối lại sau vài giây");
            }
            case "think_deep": {
                JSONObject body = new JSONObject()
                        .put("question", args.getString("question"))
                        .put("hard", args.optBoolean("hard", false))
                        .put("search", args.optBoolean("search", false));
                JSONObject resp = postToVercel("/api/think", body, 35000);
                boolean ok = !resp.has("ok") || resp.optBoolean("ok");
                String text = resp.optString("text", "").trim();
                if (!ok || text.isEmpty()) {
                    return new JSONObject()
                            .put("error", resp.optString("error", "empty_answer"))
                            .put("note", "Không nghĩ ra câu trả lời. Nói với anh là em chưa nghĩ ra và mời anh hỏi lại.");
                }
                return new JSONObject().put("answer", text)
                        .put("model", resp.optString("model", ""));
            }
            case "remember": {
                String person = args.optString("person", "gia_dinh");
                String type = args.optString("type", "hieu_biet");
                String content = args.getString("content").trim();
                String emb = fetchEmbedding(content);
                long mid = db.addMemory(person, type, content, emb, "voice", null);
                return new JSONObject().put("ok", mid > 0).put("id", mid);
            }
            case "recall_memory": {
                String query = args.getString("query");
                String person = args.optString("person", "");
                java.util.List<Db.Memory> all = db.listMemories(
                        person.isEmpty() ? null : person);
                double[] qVec = parseVector(fetchEmbedding(query));
                double qNorm = 0;
                if (qVec != null) {
                    for (double v : qVec) qNorm += v * v;
                    qNorm = Math.sqrt(qNorm);
                }
                String queryLow = query.toLowerCase(new Locale("vi", "VN"));
                java.util.List<Object[]> scored = new java.util.ArrayList<>();
                for (Db.Memory m : all) {
                    double score;
                    if (qVec != null && qNorm > 0 && m.embedding != null) {
                        score = cosine(qVec, qNorm, m.embedding);
                    } else {
                        score = m.content.toLowerCase(new Locale("vi", "VN"))
                                .contains(queryLow) ? 1.0 : 0.0;
                    }
                    if (score > 0.35) scored.add(new Object[]{score, m});
                }
                scored.sort((a, b) -> Double.compare((Double) b[0], (Double) a[0]));
                JSONArray found = new JSONArray();
                for (int i = 0; i < Math.min(5, scored.size()); i++) {
                    Db.Memory m = (Db.Memory) scored.get(i)[1];
                    found.put(new JSONObject().put("person", m.person)
                            .put("type", m.type).put("content", m.content));
                }
                return new JSONObject().put("memories", found);
            }
            case "forget_memory": {
                int n = db.forgetMemories(args.getString("keyword"));
                return new JSONObject().put("ok", true).put("deleted", n);
            }
            case "get_reminder_log":
                return new JSONObject().put("log", db.logJson(args.optInt("limit", 10)));
            default:
                return new JSONObject().put("error", "Không có công cụ " + name);
        }
    }

    private void scheduleVoiceReconnect(int voiceSessionGen, String chosen, long deadlineMs) {
        main.postDelayed(() -> {
            if (state != State.SESSION || voiceSessionGen != sessionGen) return;
            if (playbackPending() && SystemClock.elapsedRealtime() < deadlineMs) {
                scheduleVoiceReconnect(voiceSessionGen, chosen, deadlineMs);
                return;
            }
            String savedHandle = resumeHandle;
            endSession("Đang đổi giọng " + chosen + "…", true);
            resumeHandle = savedHandle;
            main.postDelayed(() -> startSession(false), 500L);
        }, 400L);
    }

    // ---------- Nhắc lịch + xác nhận hai chiều ----------

    private void beginReminder(long reminderId) {
        if (shuttingDown || reminderId < 0) return;
        if (state == State.REMINDING) {
            if (currentReminder != null && currentReminder.id == reminderId) return;
            if (!reminderQueue.contains(reminderId)) reminderQueue.add(reminderId);
            return;
        }
        Db.Reminder r = Db.get(this).getReminder(reminderId);
        if (r == null || !r.enabled) {
            Alarms.cancel(this, reminderId);
            if (r == null) Alarms.rescheduleAll(this);
            return;
        }
        if (state == State.SESSION || state == State.CONNECTING) {
            resumeLiveAfterReminder = true;
            sessionEndRequested = true;
            sessionGen++;
            cleanupSession();
        }
        state = State.REMINDING;
        clearRecentPcm();
        showFace();
        prefs.edit()
                .remove("snooze_until_" + r.id)
                .putLong("fired_at_" + r.id, System.currentTimeMillis())
                .apply();
        currentReminder = r;
        reminderResolved = false;
        remindRepeat = 0;
        remindGen++;
        acquireWakeLock(5 * 60 * 1000L);
        requestReminderFocus();
        currentLogId = Db.get(this).addLog(r.id, r.title, r.triggerAt,
                System.currentTimeMillis());
        setStatus("Đến giờ nhắc: " + r.title);
        final int gen = remindGen;
        main.postDelayed(() -> {
            if (gen == remindGen && state == State.REMINDING) {
                Log.w(TAG, "Watchdog: lượt nhắc quá 3 phút, tự thoát về nghe gọi tên");
                Db.get(this).updateLog(currentLogId, "lỗi lượt nhắc, tự thoát", remindRepeat);
                advanceSchedule();
                finishReminder();
            }
        }, 3 * 60 * 1000L);
        speakReminder();
    }

    private void speakReminder() {
        if (currentReminder == null) return;
        setConfirmListening(false);
        String text = "Anh ơi, đến giờ " + currentReminder.title
                + ". Anh nói “biết rồi”, hoặc “hoãn năm phút” nhé.";
        setStatus("Đang đọc lời nhắc…");
        speak(text, "remind");
    }

    private void setConfirmListening(boolean ready) {
        confirmListening = ready;
        reminderActionsReady = ready;
    }

    private void openConfirmWindow() {
        if (shuttingDown || state != State.REMINDING || confirmListening || reminderResolved) return;
        AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
        if (am != null && !bluetoothSpeakerMode) {
            try {
                rememberAudioRoute();
                am.setMode(AudioManager.MODE_IN_COMMUNICATION);
                am.setSpeakerphoneOn(true);
            } catch (Exception ignored) { }
        }
        setConfirmListening(true);
        resetRecognizers = true;
        setStatus("Đang chờ anh xác nhận: “biết rồi” hoặc “hoãn năm phút”");
        final int gen = remindGen;
        final int repeatAtOpen = remindRepeat;
        main.postDelayed(() -> {
            if (gen != remindGen || state != State.REMINDING || !confirmListening) return;
            if (repeatAtOpen != remindRepeat) return;
            setConfirmListening(false);
            remindRepeat++;
            if (remindRepeat < MAX_REMIND_REPEATS) {
                Db.get(this).updateLog(currentLogId, "chưa phản hồi", remindRepeat);
                speakReminder();
            } else {
                Db.get(this).updateLog(currentLogId, "không phản hồi", remindRepeat);
                advanceSchedule();
                finishReminder();
            }
        }, CONFIRM_WINDOW_MS);
    }

    private boolean checkConfirm(String text, boolean isFinal) {
        String t = text.trim();
        boolean snooze = t.contains("hoãn") || t.contains("năm phút") || t.contains("5 phút")
                || t.contains("nhắc lại") || t.contains("để sau") || t.contains("chút nữa");
        boolean ack = t.contains("biết rồi") || t.contains("được rồi") || t.contains("ô kê")
                || t.contains("ok") || t.contains("cảm ơn")
                || (isFinal && (t.equals("ừ") || t.equals("rồi") || t.equals("biết")));
        if (snooze) {
            main.post(() -> onConfirmResponse(false));
            return true;
        }
        if (ack) {
            main.post(() -> onConfirmResponse(true));
            return true;
        }
        return false;
    }

    private void onConfirmResponse(boolean ack) {
        if (shuttingDown || state != State.REMINDING || currentReminder == null || !confirmListening) return;
        reminderResolved = true;
        setConfirmListening(false);
        setStatus(ack ? "Đã nhận xác nhận lịch nhắc" : "Đang hoãn lịch nhắc…");
        remindGen++; // hủy các hẹn giờ chờ của lượt nhắc này
        Db db = Db.get(this);
        if (ack) {
            db.updateLog(currentLogId, "biết rồi", remindRepeat);
            prefs.edit().remove("snooze_count_" + currentReminder.id).apply();
            speak("Dạ, em ghi nhận rồi ạ.", "done");
        } else {
            int snoozes = prefs.getInt("snooze_count_" + currentReminder.id, 0) + 1;
            if (snoozes >= ScheduleMath.MAX_SNOOZES) {
                prefs.edit().remove("snooze_count_" + currentReminder.id).apply();
                db.updateLog(currentLogId, "hoãn quá nhiều lần, kết thúc", remindRepeat);
                speak("Dạ, em hoãn nhiều lần rồi, em kết thúc lượt nhắc này nhé.", "done");
                advanceSchedule();
                final int gen2 = remindGen;
                main.postDelayed(() -> { if (gen2 == remindGen) finishReminder(); }, 4000);
                return;
            }
            db.updateLog(currentLogId, "hoãn 5 phút", remindRepeat);
            long at = System.currentTimeMillis() + 5 * 60 * 1000L;
            prefs.edit()
                    .putInt("snooze_count_" + currentReminder.id, snoozes)
                    .putLong("snooze_until_" + currentReminder.id, at)
                    .apply();
            Alarms.scheduleAt(this, currentReminder.id, at, true);
            speak("Dạ, năm phút nữa em nhắc lại nhé.", "done");
        }
        // Lên lịch lần kế tiếp cho lịch hằng ngày / tắt lịch một lần đã xong.
        // (Hoãn: giữ nguyên lịch gốc, báo thức hoãn ở trên sẽ gọi lại.)
        if (ack) advanceSchedule();
        final int gen = remindGen;
        main.postDelayed(() -> {
            if (gen == remindGen) finishReminder();
        }, 4000);
    }

    private void finishReminder() {
        finishReminder(true);
    }

    /** @param drainQueue false khi anh vừa gọi tên để nói chuyện: nhắc xếp hàng chờ hết phiên. */
    private void finishReminder(boolean drainQueue) {
        restoreAudioRoute();
        abandonAudioFocus();
        dismissFaceNotification();
        setConfirmListening(false);
        resetRecognizers = true;
        currentReminder = null;
        currentLogId = -1;
        if (drainQueue && !reminderQueue.isEmpty() && state != State.STOPPED) {
            long next = reminderQueue.poll();
            state = State.WAKE;
            beginReminder(next);
            return;
        }
        if (state == State.REMINDING) {
            if (!VoiceControls.shouldKeepListening(prefs.getBoolean("listening_enabled", false), false)) {
                shutdown();
                stopSelf();
                return;
            }
            state = audioReady ? State.WAKE : State.LOADING;
            if (audioReady) setStatus(wakeStatus());
            else ensureListening();
        }
        notifyRemindersChanged();
        releaseWakeLock();
        if (resumeLiveAfterReminder && state == State.WAKE) {
            resumeLiveAfterReminder = false;
            sessionEndRequested = false;
            startSession();
        }
    }

    private void drainQueuedReminder() {
        if (state != State.WAKE || reminderQueue.isEmpty()) return;
        long next = reminderQueue.poll();
        beginReminder(next);
    }

    /** Sau khi lượt nhắc kết thúc (xác nhận hoặc không phản hồi): hằng ngày thì dời sang mai, một lần thì tắt. */
    private void advanceSchedule() {
        if (currentReminder == null) return;
        long id = currentReminder.id;
        prefs.edit().remove("snooze_until_" + id).remove("snooze_count_" + id).apply();
        Db db = Db.get(this);
        if (currentReminder.repeatDaily) {
            long now = System.currentTimeMillis();
            long next = ScheduleMath.nextDaily(currentReminder.triggerAt, now);
            if (next < 0) {
                db.updateTrigger(id, currentReminder.triggerAt, false);
                Alarms.cancel(this, id);
            } else {
                db.updateTrigger(id, next, true);
                Alarms.scheduleAt(this, id, next, false);
            }
        } else {
            db.updateTrigger(id, currentReminder.triggerAt, false);
            Alarms.cancel(this, id);
        }
    }

    // ---------- Giọng máy (TTS) ----------

    private void initTts() {
        tts = new TextToSpeech(this, status -> main.post(() -> {
            if (shuttingDown || tts == null) return;
            if (status == TextToSpeech.SUCCESS) {
                int r = tts.setLanguage(new Locale("vi", "VN"));
                if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) {
                    r = tts.setLanguage(new Locale("vi"));
                }
                vietnameseTts = r != TextToSpeech.LANG_MISSING_DATA
                        && r != TextToSpeech.LANG_NOT_SUPPORTED;
                ttsReady = true;
                if (!vietnameseTts) {
                    Log.w(TAG, "Máy chưa có giọng tiếng Việt cho TTS");
                    main.post(() -> setStatus(lastStatus
                            + " (lưu ý: máy chưa có giọng đọc tiếng Việt)"));
                }
                tts.setSpeechRate(0.98f);
                tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                    @Override public void onStart(String id) {
                        main.post(() -> {
                            if (shuttingDown || !activeUtterance.equals(id)) return;
                            ttsSpeaking = true;
                            ttsSpeakingPublic = true;
                        });
                    }
                    @Override public void onDone(String id) { main.post(() -> completeUtterance(id)); }
                    @Override public void onError(String id) { main.post(() -> completeUtterance(id)); }
                });
            }
        }));
    }

    private void completeUtterance(String id) {
        if (shuttingDown || !activeUtterance.equals(id)) return;
        ttsSpeaking = false;
        ttsSpeakingPublic = false;
        if (id.startsWith("remind:")) openConfirmWindow();
    }

    private void speak(String text, String utteranceId) {
        speakRetry(text, utteranceId, 0);
    }

    private void speakRetry(String text, String utteranceId, int attempt) {
        if (shuttingDown || ("remind".equals(utteranceId) && (state != State.REMINDING || confirmListening || reminderResolved))) return;
        if (tts != null && ttsReady) {
            boolean alarm = "remind".equals(utteranceId) || "done".equals(utteranceId);
            AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
            if (alarm) {
                requestReminderFocus();
                if (am != null) {
                    try {
                        // Đang ở chế độ đàm thoại thì tiếng đọc trên loa máy bị đẩy vào
                        // loa trong rất nhỏ. Lúc nhắc chuyển về chế độ thường.
                        rememberAudioRoute();
                        am.setMode(AudioManager.MODE_NORMAL);
                        am.setSpeakerphoneOn(false);
                    } catch (Exception ignored) { }
                }
            }
            try {
                tts.setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(alarm ? AudioAttributes.USAGE_ALARM : AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build());
            } catch (Exception ignored) { }
            android.os.Bundle params = new android.os.Bundle();
            params.putInt(TextToSpeech.Engine.KEY_PARAM_STREAM,
                    alarm ? AudioManager.STREAM_ALARM : AudioManager.STREAM_MUSIC);
            params.putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1.0f);
            armTtsWatchdog(text);
            int r;
            activeUtterance = utteranceId + ":" + (++utteranceSequence);
            try { r = tts.speak(text, TextToSpeech.QUEUE_FLUSH, params, activeUtterance); }
            catch (RuntimeException e) { r = TextToSpeech.ERROR; }
            if (r == TextToSpeech.ERROR) {
                ttsSpeaking = false;
                ttsSpeakingPublic = false;
                if (attempt < 3) {
                    main.postDelayed(() -> speakRetry(text, utteranceId, attempt + 1), 1500);
                } else if ("remind".equals(utteranceId)) {
                    main.post(this::openConfirmWindow);
                }
            } else if ("remind".equals(utteranceId)) {
                // Chỉ tính đồng hồ dự phòng sau khi TTS thực sự bắt đầu đọc, theo độ dài câu nhắc.
                final int gen = remindGen;
                long remindBudget = Math.min(30_000L, Math.max(12_000L, 4_000L + (long) text.length() * 130L));
                main.postDelayed(() -> {
                    if (gen == remindGen && state == State.REMINDING && !confirmListening) {
                        ttsSpeaking = false;
                        ttsSpeakingPublic = false;
                        if (tts != null) try { tts.stop(); } catch (Exception ignored) { }
                        openConfirmWindow();
                    }
                }, remindBudget);
            }
        } else if (attempt < 15) {
            // TTS chưa khởi tạo xong (máy vừa thức dậy vì báo thức): chờ rồi đọc,
            // tuyệt đối không bỏ qua tiếng nhắc như trước.
            main.postDelayed(() -> speakRetry(text, utteranceId, attempt + 1), 1000);
        } else {
            Log.w(TAG, "TTS không sẵn sàng sau 15 giây, mở cửa sổ xác nhận");
            if ("remind".equals(utteranceId)) main.post(this::openConfirmWindow);
        }
    }

    // ---------- Khóa đánh thức / dọn dẹp ----------

    private void acquireWakeLock(long ms) {
        try {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            if (pm == null) return;
            if (wakeLock == null) {
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "beibei:voice");
                wakeLock.setReferenceCounted(false);
            }
            wakeLock.acquire(ms);
        } catch (Exception ignored) { }
    }

    private PowerManager.WakeLock listenWakeLock;
    private android.net.wifi.WifiManager.WifiLock wifiLock;

    /** Tắt màn hình Samsung cho CPU ngủ, luồng micro bị treo từng đợt.
        Giữ khóa CPU + Wi-Fi suốt lúc bật nghe để gọi tên ổn định. */
    private void holdListenLocks() {
        try {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            if (pm != null) {
                if (listenWakeLock == null) {
                    listenWakeLock = pm.newWakeLock(
                            PowerManager.PARTIAL_WAKE_LOCK, "beibei:listen");
                    listenWakeLock.setReferenceCounted(false);
                }
                listenWakeLock.acquire(20 * 60 * 1000L);
            }
            android.net.wifi.WifiManager wm = (android.net.wifi.WifiManager)
                    getApplicationContext().getSystemService(WIFI_SERVICE);
            if (wm != null) {
                if (wifiLock == null) {
                    wifiLock = wm.createWifiLock(
                            android.net.wifi.WifiManager.WIFI_MODE_FULL_LOW_LATENCY,
                            "beibei:wifi");
                    wifiLock.setReferenceCounted(false);
                }
                if (!wifiLock.isHeld()) wifiLock.acquire();
            }
        } catch (Exception ignored) { }
    }

    private void releaseListenLocks() {
        try {
            if (listenWakeLock != null && listenWakeLock.isHeld()) listenWakeLock.release();
        } catch (Exception ignored) { }
        try {
            if (wifiLock != null && wifiLock.isHeld()) wifiLock.release();
        } catch (Exception ignored) { }
    }

    private void releaseWakeLock() {
        try {
            if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        } catch (Exception ignored) { }
    }

    private void rememberAudioRoute() {
        if (audioRouteOverridden) return;
        AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
        if (am == null) return;
        savedAudioMode = am.getMode();
        savedSpeakerphone = am.isSpeakerphoneOn();
        audioRouteOverridden = true;
    }

    private void restoreAudioRoute() {
        AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
        if (am != null && bluetoothScoActive) {
            try {
                am.setBluetoothScoOn(false);
                am.stopBluetoothSco();
            } catch (Exception ignored) { }
            bluetoothScoActive = false;
        }
        if (!audioRouteOverridden) return;
        if (am != null) {
            try {
                am.setMode(savedAudioMode);
                am.setSpeakerphoneOn(savedSpeakerphone);
            } catch (Exception ignored) { }
        }
        audioRouteOverridden = false;
    }

    private void requestAudioFocus(int gain, int usage) {
        AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
        if (am == null) return;
        abandonAudioFocus();
        AudioAttributes attrs = new AudioAttributes.Builder()
                .setUsage(usage)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build();
        audioFocus = new android.media.AudioFocusRequest.Builder(gain)
                .setAudioAttributes(attrs)
                .setOnAudioFocusChangeListener(focusChange -> { })
                .build();
        try { am.requestAudioFocus(audioFocus); }
        catch (RuntimeException e) { Log.w(TAG, "Không xin được audio focus", e); }
    }

    private void requestReminderFocus() {
        requestAudioFocus(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE,
                AudioAttributes.USAGE_ALARM);
    }

    private void requestConversationFocus() {
        requestAudioFocus(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT,
                bluetoothSpeakerMode ? AudioAttributes.USAGE_MEDIA
                        : AudioAttributes.USAGE_VOICE_COMMUNICATION);
        // Samsung kéo USAGE_VOICE_COMMUNICATION về loa tai sau khi xin audio focus.
        pinLoudspeaker();
    }

    /** Loa ngoài, không phải loa tai. Gọi lại sau audio focus và trước khi phát. */
    private void pinLoudspeaker() {
        if (shuttingDown || bluetoothSpeakerMode || bluetoothScoActive) return;
        AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
        if (am == null) return;
        try {
            rememberAudioRoute();
            am.setMode(AudioManager.MODE_IN_COMMUNICATION);
            am.setSpeakerphoneOn(true);
        } catch (Exception e) {
            Log.w(TAG, "loa ngoài", e);
        }
    }

    private void preferBuiltInSpeaker(AudioTrack audioTrack) {
        if (bluetoothSpeakerMode || audioTrack == null) return;
        AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
        if (am == null) return;
        try {
            for (android.media.AudioDeviceInfo d : am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
                if (d.getType() == android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) {
                    audioTrack.setPreferredDevice(d);
                    break;
                }
            }
        } catch (Exception ignored) { }
    }

    /**
     * TTS Samsung đôi khi không gọi onDone. Cờ ttsSpeaking khi đó chặn Vosk mãi
     * và gọi "Ly Ly" không bao giờ vào phiên.
     */
    private void armTtsWatchdog(String text) {
        ttsSpeaking = true;
        ttsSpeakingPublic = true;
        final int gen = ++ttsGen;
        long budget = Math.min(60_000L, 3000L + (long) text.length() * 120L);
        main.postDelayed(() -> {
            if (gen != ttsGen || !ttsSpeaking) return;
            Log.w(TAG, "TTS không báo kết thúc, mở lại nghe gọi tên");
            ttsSpeaking = false;
            ttsSpeakingPublic = false;
        }, budget);
    }

    private void abandonAudioFocus() {
        AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
        if (am != null && audioFocus != null) {
            try { am.abandonAudioFocusRequest(audioFocus); } catch (Exception ignored) { }
        }
        audioFocus = null;
    }

    private void shutdown() {
        shutdown("Đã dừng nghe");
    }

    private void shutdown(String stoppedStatus) {
        if (shuttingDown) return; // ACTION_STOP and onDestroy can both arrive
        shuttingDown = true;
        releaseListenLocks();
        audioReady = false;
        audioRunning = false;
        sessionGen++;
        remindGen++;
        ttsGen++;
        state = State.STOPPING;
        storyRecoveryTicket = 0;
        story.reset();
        pendingTalk = false;
        wakePending = false;
        setConfirmListening(false);
        sessionEndRequested = true;
        ttsSpeaking = false;
        ttsSpeakingPublic = false;
        lastTranscript = "";
        micInfo = "Micro chưa bật";
        main.removeCallbacksAndMessages(null);
        publishStatus("Đang dừng nghe…");
        main.postDelayed(() -> {
            if (currentInstance == this && state == State.STOPPING) {
                publishStatus("Micro chưa nhả. Nếu vẫn kẹt, vào Cài đặt ứng dụng và buộc dừng.");
            }
        }, 4_000L);
        stopForeground(STOP_FOREGROUND_REMOVE);
        dismissFaceNotification();
        // Detach playback synchronously; audio hardware shutdown is not UI work.
        stopPlayback();
        final TextToSpeech oldTts = tts;
        tts = null;
        ttsReady = false;
        Thread capture = audioThread;
        sessionInputOpen = false;
        new Thread(() -> {
            try {
                synchronized (wakeTurn) { wakeTurn.reset(); }
                WebSocket socket = ws;
                ws = null;
                if (socket != null) socket.cancel();
                if (http != null) http.dispatcher().cancelAll();
                if (oldTts != null) {
                    try { oldTts.stop(); oldTts.shutdown(); } catch (RuntimeException ignored) { }
                }
                synchronized (audioLock) {
                    AudioRecord input = recorder;
                    if (input != null) try { input.stop(); } catch (RuntimeException ignored) { }
                }
                if (capture != null) {
                    capture.interrupt();
                    // Do not report STOPPED or permit restart until the actual
                    // capture owner has released native AudioRecord and recognizers.
                    try {
                        while (capture.isAlive()) {
                            capture.join(1000L);
                            if (capture.isAlive()) capture.interrupt();
                        }
                    } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                } else {
                    closeRecognizers();
                }
            } finally {
                main.post(() -> {
                    releaseWakeLock();
                    try {
                        if (screenLock != null && screenLock.isHeld()) screenLock.release();
                    } catch (RuntimeException ignored) { }
                    if (currentInstance != this) return;
                    abandonAudioFocus();
                    restoreAudioRoute();
                    state = State.STOPPED;
                    publishStatus(stoppedStatus);
                });
            }
        }, "lyly-stop").start();
    }
}
