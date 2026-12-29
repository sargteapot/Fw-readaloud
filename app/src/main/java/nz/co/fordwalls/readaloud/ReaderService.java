package nz.co.fordwalls.readaloud;

import android.app.*;
import android.content.*;
import android.media.*;
import android.media.session.*;
import android.os.*;
import android.speech.tts.*;
import java.util.Locale;

public final class ReaderService extends Service {
    static final String READ = "read", PAUSE = "pause", RESUME = "resume", STOP = "stop";
    final Handler main = new Handler(Looper.getMainLooper());
    final class LocalBinder extends Binder { ReaderService get() { return ReaderService.this; } }
    private final LocalBinder binder = new LocalBinder();
    private TextToSpeech tts;
    private AudioManager audio;
    private AudioFocusRequest focus;
    private MediaSession media;
    private boolean ready, foreground, pending, destroyed;
    boolean playing, paused;
    String text = "", status = "Ready when you are";
    private int position, chunkStart, chunkEnd, generation;
    private String utterance = "";
    Runnable listener;
    private final Runnable voiceTimeout = () -> { if (pending && !ready) fail("Voice did not start. Open Voice settings and try again."); };
    private final Runnable pausedTimeout = () -> stopReading("Stopped after being paused for a while");
    private final BroadcastReceiver headphones = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { if (playing || pending) pauseReading(); }
    };
    @Override public void onCreate() {
        super.onCreate();
        audio = (AudioManager)getSystemService(AUDIO_SERVICE);
        AudioAttributes attrs = new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build();
        focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(attrs).setWillPauseWhenDucked(true)
            .setOnAudioFocusChangeListener(change -> { if (change < 0 && (playing || pending)) pauseReading(); }, main).build();
        NotificationChannel channel = new NotificationChannel("reading", "Read aloud playback", NotificationManager.IMPORTANCE_LOW);
        channel.setDescription("Pause or stop text being read aloud");
        ((NotificationManager)getSystemService(NOTIFICATION_SERVICE)).createNotificationChannel(channel);
        media = new MediaSession(this, "FW Read Aloud");
        media.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() { if (paused) resumeReading(); }
            @Override public void onPause() { pauseReading(); }
            @Override public void onStop() { stopReading("Stopped"); }
        }, main);
        media.setPlaybackToLocal(attrs);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(headphones, new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(headphones, new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY));
        tts = new TextToSpeech(getApplicationContext(), result -> main.post(() -> {
            if (destroyed) return;
            if (result != TextToSpeech.SUCCESS) { fail("No speech engine available. Open Voice settings."); return; }
            int language = tts.setLanguage(Locale.getDefault());
            if (language < 0) language = tts.setLanguage(Locale.ENGLISH);
            if (language < 0) { fail("Download a voice in Voice settings, then reopen the app."); return; }
            tts.setAudioAttributes(attrs);
            tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                @Override public void onStart(String id) { }
                @Override public void onDone(String id) { main.post(() -> {
                    if (!playing || !utterance.equals(id)) return;
                    position = chunkEnd;
                    if (position >= text.length()) stopReading("Finished"); else speakNext();
                }); }
                @Override public void onError(String id) { onError(id, TextToSpeech.ERROR); }
                @Override public void onError(String id, int error) { main.post(() -> {
                    if (utterance.equals(id) && playing) fail("Voice could not read this text. Check your voice download or connection.");
                }); }
                @Override public void onRangeStart(String id, int start, int end, int frame) { main.post(() -> {
                    if (playing && utterance.equals(id)) position = Math.min(chunkEnd, chunkStart + start);
                }); }
            });
            ready = true;
            if (pending) begin(); else { status = "Ready when you are"; changed(); }
        }));
    }
    @Override public IBinder onBind(Intent intent) { return binder; }
    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) { stopReading("Stopped"); return START_NOT_STICKY; }
        String action = intent.getAction();
        if (READ.equals(action)) {
            String value = getSharedPreferences("read-aloud", MODE_PRIVATE).getString("draft", "");
            if (value == null || value.trim().isEmpty()) { stopReading("Add some text first"); return START_NOT_STICKY; }
            generation++; utterance = ""; if (tts != null) tts.stop();
            text = value; position = 0; paused = playing = false; pending = true;
            main.removeCallbacks(pausedTimeout);
            status = "Preparing voice…"; ensureForeground(); changed();
            if (ready) begin(); else main.postDelayed(voiceTimeout, 20000);
        } else if (PAUSE.equals(action)) pauseReading();
        else if (RESUME.equals(action)) resumeReading();
        else if (STOP.equals(action)) stopReading("Stopped");
        return START_NOT_STICKY;
    }
    private void begin() {
        main.removeCallbacks(voiceTimeout); pending = false;
        ensureForeground();
        if (audio.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) { fail("Audio is busy. Try Read again when your call or other audio has finished."); return; }
        playing = true; paused = false; status = "Reading aloud";
        media.setActive(true); changed(); speakNext();
    }
    private void speakNext() {
        if (!playing) return;
        chunkStart = position;
        chunkEnd = SpeechChunks.end(text, chunkStart, Math.min(1200, TextToSpeech.getMaxSpeechInputLength()));
        utterance = generation + ":" + chunkStart;
        if (tts.speak(text.substring(chunkStart, chunkEnd), TextToSpeech.QUEUE_FLUSH, null, utterance) == TextToSpeech.ERROR)
            fail("Voice could not start. Open Voice settings and try again.");
    }
    void pauseReading() {
        if (!playing && !pending) return;
        generation++; utterance = ""; pending = playing = false; paused = true;
        main.removeCallbacks(voiceTimeout);
        if (tts != null) tts.stop(); audio.abandonAudioFocusRequest(focus);
        status = "Paused"; changed();
        main.removeCallbacks(pausedTimeout); main.postDelayed(pausedTimeout, 300000);
    }
    private void resumeReading() {
        if (!paused || !ready) return;
        main.removeCallbacks(pausedTimeout); generation++; begin();
    }
    void stopReading(String message) {
        generation++; utterance = ""; pending = playing = paused = false; position = 0;
        main.removeCallbacks(voiceTimeout); main.removeCallbacks(pausedTimeout);
        if (tts != null) tts.stop();
        if (audio != null) audio.abandonAudioFocusRequest(focus);
        status = message;
        if (media != null) { media.setPlaybackState(new PlaybackState.Builder().setState(PlaybackState.STATE_STOPPED, 0, 0).build()); media.setActive(false); }
        if (foreground) { stopForeground(STOP_FOREGROUND_REMOVE); foreground = false; }
        stopSelf(); changed();
    }
    private void fail(String message) { stopReading(message); }
    private PendingIntent command(String action, int code) {
        return PendingIntent.getService(this, code, new Intent(this, ReaderService.class).setAction(action), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }
    private Notification notification() {
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class).setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Builder(this, "reading").setSmallIcon(R.drawable.ic_speech).setContentTitle("FW Read Aloud").setContentText(status)
            .setContentIntent(open).setShowWhen(false).setVisibility(Notification.VISIBILITY_PUBLIC).setOnlyAlertOnce(true).setOngoing(playing || pending)
            .setStyle(new Notification.MediaStyle().setMediaSession(media.getSessionToken()).setShowActionsInCompactView(0, 1))
            .addAction(paused ? android.R.drawable.ic_media_play : android.R.drawable.ic_media_pause, paused ? "Resume" : "Pause", command(paused ? RESUME : PAUSE, 1))
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", command(STOP, 2)).build();
    }
    private void ensureForeground() {
        if (Build.VERSION.SDK_INT >= 29) startForeground(1, notification(), android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        else startForeground(1, notification());
        foreground = true;
    }
    private void changed() {
        if (media != null) media.setPlaybackState(new PlaybackState.Builder().setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_STOP | PlaybackState.ACTION_PLAY_PAUSE)
            .setState(playing ? PlaybackState.STATE_PLAYING : paused ? PlaybackState.STATE_PAUSED : PlaybackState.STATE_STOPPED, PlaybackState.PLAYBACK_POSITION_UNKNOWN, playing ? 1 : 0).build());
        // MediaStyle playback notifications are exempt from POST_NOTIFICATIONS.
        // Updating through the foreground-service API also works if notification permission is denied.
        if (foreground) ensureForeground();
        if (listener != null) listener.run();
    }
    @Override public void onDestroy() {
        destroyed = true; listener = null; main.removeCallbacksAndMessages(null);
        if (tts != null) { tts.stop(); tts.shutdown(); }
        if (audio != null) audio.abandonAudioFocusRequest(focus);
        if (media != null) media.release();
        unregisterReceiver(headphones);
        super.onDestroy();
    }
}
