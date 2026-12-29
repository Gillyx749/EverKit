package com.gillcentre;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.Locale;
import java.util.function.Consumer;

/**
 * Turns speech into text, for as long as the person keeps talking. It uses the phone's own speech engine, asked to work offline.
 * If that can't be done, it says so and only uses the online one if told to.
 */
final class Dictate implements RecognitionListener {
    static final int ASK = 77; // the permission request
    private final Activity a;
    private final Consumer<String> done;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final boolean online;
    private final TextView words;
    private final AlertDialog dialog;
    private SpeechRecognizer engine;
    private String text = "", partial = "";
    private int quiet;
    private boolean finished;

    static void start(Activity a, Consumer<String> done) {
        if (a.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) { a.requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, ASK); return; }
        new Dictate(a, done, false);
    }

    private Dictate(Activity a, Consumer<String> done, boolean online) {
        this.a = a;
        this.done = done;
        this.online = online;
        words = Ui.text(a, "Listening…", 18, Ui.DIM);
        words.setPadding(Ui.dp(a, 24), Ui.dp(a, 16), Ui.dp(a, 24), Ui.dp(a, 16));
        words.setMinLines(4);
        ScrollView s = new ScrollView(a);
        s.addView(words);
        dialog = new AlertDialog.Builder(a).setTitle(online ? "Speak now (using Google online)" : "Speak now").setView(s).setPositiveButton("Done", (d, w) -> finish(true)).setNegativeButton("Cancel", null).create();
        dialog.setCanceledOnTouchOutside(false);
        dialog.setOnDismissListener(d -> finish(false));
        dialog.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        dialog.show();
        if (!online && Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(a)) engine = SpeechRecognizer.createOnDeviceSpeechRecognizer(a);
        else if (SpeechRecognizer.isRecognitionAvailable(a)) engine = SpeechRecognizer.createSpeechRecognizer(a);
        if (engine == null) { fail("This phone has no speech engine. Installing \"Speech Services by Google\" from the Play Store adds one.", false); return; }
        engine.setRecognitionListener(this);
        listen();
    }

    private void listen() {
        if (finished) return;
        engine.startListening(new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag()).putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, !online).putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, a.getPackageName()));
    }

    private static String join(String a, String b) { return a.isEmpty() ? b : b.isEmpty() ? a : a + " " + b; }

    private void show() {
        String all = join(text, partial);
        words.setText(all.isEmpty() ? "Listening…" : all);
        words.setTextColor(all.isEmpty() ? Ui.DIM : Ui.TEXT);
        ((ScrollView) words.getParent()).post(() -> ((ScrollView) words.getParent()).fullScroll(ScrollView.FOCUS_DOWN));
    }

    private void take(Bundle b, boolean last) {
        ArrayList<String> r = b == null ? null : b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        String s = r == null || r.isEmpty() ? "" : r.get(0).trim();
        if (last) {
            text = join(text, s.isEmpty() ? partial : s); // some engines send an empty final result
            partial = "";
        } else if (!s.isEmpty()) partial = s;
        show();
    }

    private void finish(boolean keep) {
        if (finished) return;
        finished = true;
        handler.removeCallbacksAndMessages(null);
        if (engine != null) engine.destroy();
        String all = join(text, partial);
        if (keep && !all.isEmpty()) done.accept(Character.toUpperCase(all.charAt(0)) + all.substring(1));
    }

    private void fail(String why, boolean offer) {
        String all = join(text, partial);
        finish(true); // whatever was heard isn't lost
        dialog.dismiss();
        if (a.isFinishing() || a.isDestroyed()) return;
        AlertDialog.Builder b = new AlertDialog.Builder(a).setTitle("Speech").setMessage(why).setNegativeButton("Close", null);
        if (offer && all.isEmpty()) b.setPositiveButton("Use online", (d, w) -> new Dictate(a, done, true));
        b.show();
    }

    @Override public void onResults(Bundle b) { quiet = 0; take(b, true); if (!finished) handler.postDelayed(this::listen, 100); }
    @Override public void onPartialResults(Bundle b) { take(b, false); }
    @Override public void onError(int e) {
        if (finished) return;
        switch (e) {
            case SpeechRecognizer.ERROR_NO_MATCH:
            case SpeechRecognizer.ERROR_SPEECH_TIMEOUT:
                take(null, true);
                if (++quiet >= 4) fail("Stopped, because nothing was being said.", false);
                else handler.postDelayed(this::listen, 200);
                return;
            case SpeechRecognizer.ERROR_RECOGNIZER_BUSY:
            case SpeechRecognizer.ERROR_CLIENT:
                if (++quiet >= 4) fail("The speech engine is busy. Try again in a moment.", false);
                else handler.postDelayed(this::listen, 500);
                return;
            case SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS: fail("Voice typing needs the microphone.", false); return;
            default:
                if (online) fail("Google's speech service couldn't be reached.", false);
                else fail("Offline speech isn't set up for " + Locale.getDefault().getDisplayName() + " (code " + e + ").\n\nTo add it: Settings, search for \"Speech Services by Google\" or \"offline speech recognition\", and download your language.\n\nOr use Google's online service this time. Your voice would be sent to Google.", true);
        }
    }
    @Override public void onReadyForSpeech(Bundle b) {}
    @Override public void onBeginningOfSpeech() { quiet = 0; }
    @Override public void onRmsChanged(float v) {}
    @Override public void onBufferReceived(byte[] b) {}
    @Override public void onEndOfSpeech() {}
    @Override public void onEvent(int t, Bundle b) {}
}
