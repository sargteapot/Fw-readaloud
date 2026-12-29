package nz.co.fordwalls.readaloud;

import android.app.*;
import android.content.*;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.os.*;
import android.text.*;
import android.view.*;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;

public final class MainActivity extends Activity {
    android.content.SharedPreferences prefs;
    private EditText input;
    private TextView status;
    private Button read, pause, stop;
    private ReaderService reader;
    private boolean bound;
    private ReadAloudUpdater updater;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable saveDraft = () -> prefs.edit().putString("draft", input.getText().toString()).apply();
    private final ServiceConnection connection = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName n, IBinder b) { reader = ((ReaderService.LocalBinder)b).get(); reader.listener = () -> render(); render(); }
        @Override public void onServiceDisconnected(ComponentName n) { reader = null; render(); }
    };
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        setVolumeControlStream(AudioManager.STREAM_MUSIC);
        prefs = getSharedPreferences("read-aloud", MODE_PRIVATE);
        updater = new ReadAloudUpdater(this);
        LinearLayout root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL); root.setBackgroundColor(Color.rgb(11,17,32));
        root.setPadding(dp(22), dp(20), dp(22), dp(14));
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            v.setPadding(dp(22)+insets.getSystemWindowInsetLeft(),dp(16)+insets.getSystemWindowInsetTop(),dp(22)+insets.getSystemWindowInsetRight(),dp(12)+insets.getSystemWindowInsetBottom()); return insets;
        });
        TextView brand = label("FORD WALLS", 12, 0xFFE4BC75); brand.setLetterSpacing(0.16f); root.addView(brand);
        TextView title = label("Read Aloud", 32, Color.WHITE); title.setTypeface(Typeface.DEFAULT, Typeface.BOLD); root.addView(title);
        TextView subtitle = label("A place for your words. A voice to read them.", 15, 0xFFADB9CE); subtitle.setPadding(0,dp(5),0,dp(18)); root.addView(subtitle);
        input = new EditText(this); input.setId(R.id.draft); input.setHint("Type or paste your text here…"); input.setTextColor(Color.WHITE); input.setHintTextColor(0xFF91A0B8); input.setTextSize(19);
        input.setGravity(Gravity.TOP | Gravity.START); input.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE | android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        input.setPadding(dp(16), dp(16), dp(16), dp(16)); input.setBackground(box(0xFF141F32, 0xFF2B3D56)); input.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        input.setText(prefs.getString("draft", "")); root.addView(input, new LinearLayout.LayoutParams(-1,0,1));
        input.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s,int st,int count,int after) { }
            public void onTextChanged(CharSequence s,int st,int before,int count) { main.removeCallbacks(saveDraft); main.postDelayed(saveDraft,350); render(); }
            public void afterTextChanged(Editable e) { }
        });
        status = label("Ready when you are", 14, 0xFFADB9CE); status.setPadding(0,dp(13),0,dp(10)); status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE); root.addView(status);
        read = button("Read", true); read.setOnClickListener(v -> startRead()); root.addView(read,new LinearLayout.LayoutParams(-1,dp(56)));
        LinearLayout controls = new LinearLayout(this); controls.setPadding(0,dp(8),0,0);
        pause = button("Pause",false); pause.setOnClickListener(v -> { if (reader != null) command(reader.paused ? ReaderService.RESUME : ReaderService.PAUSE); });
        stop = button("Stop",false); stop.setOnClickListener(v -> command(ReaderService.STOP));
        LinearLayout.LayoutParams half = new LinearLayout.LayoutParams(0,dp(50),1); half.setMarginEnd(dp(6)); controls.addView(pause,half);
        controls.addView(stop,new LinearLayout.LayoutParams(0,dp(50),1)); root.addView(controls);
        Button options = button("Options",false); options.setBackgroundTintList(ColorStateList.valueOf(Color.TRANSPARENT)); options.setOnClickListener(v -> showOptions()); root.addView(options,new LinearLayout.LayoutParams(-1,dp(48)));
        setContentView(root); input.clearFocus(); root.setFocusableInTouchMode(true); root.requestFocus();
        receiveText(getIntent()); render();
        if (!BuildConfig.SIGNER_SHA256.isEmpty() && System.currentTimeMillis()-prefs.getLong("lastUpdateCheck",0)>86400000L) updater.check(true);
    }
    private void receiveText(Intent intent) {
        if (Intent.ACTION_SEND.equals(intent.getAction()) && "text/plain".equals(intent.getType())) {
            CharSequence shared = intent.getCharSequenceExtra(Intent.EXTRA_TEXT);
            if (shared != null) input.setText(shared);
        }
    }
    @Override protected void onNewIntent(Intent i) { super.onNewIntent(i); setIntent(i); receiveText(i); }
    @Override protected void onStart() { super.onStart(); bound = bindService(new Intent(this,ReaderService.class),connection,BIND_AUTO_CREATE); }
    @Override protected void onStop() {
        main.removeCallbacks(saveDraft); saveDraft.run();
        if (reader != null) reader.listener = null;
        if (bound) { unbindService(connection); bound = false; } reader = null;
        super.onStop();
    }
    private void command(String action) { startService(new Intent(this, ReaderService.class).setAction(action)); }
    private void startRead() {
        String text = input.getText().toString(); if (text.trim().isEmpty()) return;
        ((InputMethodManager)getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(input.getWindowToken(),0); input.clearFocus();
        main.removeCallbacks(saveDraft); saveDraft.run();
        // Binder transactions have a size limit; the service reads the draft from private preferences.
        startForegroundService(new Intent(this,ReaderService.class).setAction(ReaderService.READ));
    }
    private void render() {
        if (status == null) return;
        boolean active = reader != null && (reader.playing || reader.paused || reader.status.equals("Preparing voice…"));
        read.setEnabled(!input.getText().toString().trim().isEmpty());
        read.setText(active ? "Read from start" : "Read");
        pause.setEnabled(active); pause.setText(reader != null && reader.paused ? "Resume" : "Pause"); stop.setEnabled(active);
        status.setText(reader == null ? "Ready when you are" : reader.status);
    }
    private void showOptions() {
        new AlertDialog.Builder(this).setTitle("FW Read Aloud").setItems(new String[]{"Clear text", "Voice settings", "Check for updates", "About"}, (d,which) -> {
            if (which == 0 && input.length() > 0) new AlertDialog.Builder(this).setTitle("Clear your text?").setMessage("This removes the saved draft.").setNegativeButton("Cancel",null).setPositiveButton("Clear",(dialog,w) -> { command(ReaderService.STOP); input.setText(""); }).show();
            else if (which == 1) { try { startActivity(new Intent("com.android.settings.TTS_SETTINGS")); } catch (ActivityNotFoundException e) { startActivity(new Intent(android.provider.Settings.ACTION_SETTINGS)); } }
            else if (which == 2) updater.check();
            else if (which == 3) new AlertDialog.Builder(this).setTitle("FW Read Aloud · " + BuildConfig.VERSION_NAME).setMessage("Paste text and press Read. Pause, resume or stop from the app or playback notification.\n\nUses your phone’s text-to-speech engine. Voice quality, languages and offline support depend on the installed engine and voice downloads. Some engines resume at the start of the current short passage.\n\nYour draft is saved on this phone. The app sends no text to an FW server; your chosen voice engine may use its own online service. Updates are checked against the signed FW catalogue.\n\nBy Ford Walls").setPositiveButton("Close",null).show();
        }).setNegativeButton("Close",null).show();
    }
    @Override protected void onActivityResult(int request,int result,Intent data) { super.onActivityResult(request,result,data); if (request == ReadAloudUpdater.PERMISSION) updater.permissionResult(); }
    private TextView label(String text,int size,int color) { TextView v = new TextView(this); v.setText(text); v.setTextSize(size); v.setTextColor(color); return v; }
    private Button button(String text,boolean primary) { Button b = new Button(this); b.setText(text); b.setTextSize(17); b.setAllCaps(false); b.setTextColor(primary ? 0xFF0B1120 : 0xFFEAF1FF); b.setBackgroundTintList(new ColorStateList(new int[][]{new int[]{-android.R.attr.state_enabled},new int[]{}},new int[]{0xFF29364B,primary?0xFF82B8FF:0xFF223149})); return b; }
    private GradientDrawable box(int color,int border) { GradientDrawable d = new GradientDrawable(); d.setColor(color); d.setCornerRadius(dp(16)); d.setStroke(dp(1),border); return d; }
    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
}
