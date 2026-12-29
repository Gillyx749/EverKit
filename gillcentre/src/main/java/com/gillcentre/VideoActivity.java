package com.gillcentre;

import android.app.Activity;
import android.app.PictureInPictureParams;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
import android.graphics.Color;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Rational;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.SurfaceHolder;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.VideoView;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONObject;

/** The video player. Remembers where you got up to. */
public class VideoActivity extends Activity {
    private static final float[] SPEEDS = {0.5f, 0.75f, 1, 1.25f, 1.5f, 2};
    private final Handler handler = new Handler(Looper.getMainLooper());
    private VideoView video;
    private MediaPlayer player; // only while it's ready
    private LinearLayout top, bottom, middle;
    private TextView words, time, length;
    private SeekBar bar;
    private ImageButton play;
    private Uri uri;
    private String path = "", title = "";
    private Srt srt;
    private int position;
    private float speed = 1;
    private boolean playing = true, dragging, failed;
    private final Runnable hide = () -> controls(false);

    static void open(Activity a, Media.Item i) {
        a.startActivity(new Intent(a, VideoActivity.class).setData(i.uri).putExtra("title", i.title).putExtra("path", i.path));
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().getAttributes().layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        uri = getIntent().getData();
        title = String.valueOf(getIntent().getStringExtra("title"));
        if (getIntent().hasExtra("path")) path = getIntent().getStringExtra("path");
        if (uri == null) { finish(); return; }
        position = state != null ? state.getInt("position") : Store.get(this, "videos").optInt(uri.toString());
        if (state != null) playing = state.getBoolean("playing", true);

        FrameLayout page = new FrameLayout(this);
        page.setBackgroundColor(Color.BLACK);
        video = new VideoView(this);
        page.addView(video, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        words = Ui.bold(this, "", 20, Color.WHITE);
        words.setGravity(Gravity.CENTER);
        words.setShadowLayer(6, 0, 2, Color.BLACK);
        FrameLayout.LayoutParams w = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        w.setMargins(Ui.dp(this, 24), 0, Ui.dp(this, 24), Ui.dp(this, 36));
        page.addView(words, w);

        GestureDetector taps = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(MotionEvent e) { return true; }
            @Override public boolean onSingleTapConfirmed(MotionEvent e) { controls(top.getVisibility() != View.VISIBLE); return true; }
            @Override public boolean onDoubleTap(MotionEvent e) { jump(e.getX() < page.getWidth() / 2f ? -10000 : 10000); return true; }
        });
        View cover = new View(this);
        cover.setOnTouchListener((v, e) -> taps.onTouchEvent(e));
        cover.setContentDescription("Show or hide the controls");
        page.addView(cover, new FrameLayout.LayoutParams(-1, -1));

        TextView name = Ui.bold(this, title, 16, Color.WHITE);
        name.setMaxLines(2);
        top = Ui.row(this, Ui.icon(this, R.drawable.gc_back, "Back", Color.WHITE, this::finish));
        top.addView(name, Ui.fill());
        top.addView(Ui.icon(this, R.drawable.gc_subs, "Subtitles", Color.WHITE, this::subtitles));
        top.addView(Ui.icon(this, R.drawable.gc_turn, "Turn the screen", Color.WHITE, this::turn));
        top.addView(Ui.icon(this, R.drawable.gc_more, "More", Color.WHITE, this::more));
        page.addView(top, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));

        middle = Ui.row(this, big(R.drawable.gc_rewind, "Back 10 seconds", () -> jump(-10000)), play = big(R.drawable.gc_pause, "Pause", this::toggle),
                big(R.drawable.gc_forward, "Forward 10 seconds", () -> jump(10000)));
        page.addView(middle, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));

        time = Ui.digits(this, 14, Color.WHITE);
        length = Ui.digits(this, 14, Color.WHITE);
        bar = new SeekBar(this);
        bar.setContentDescription("Position");
        bar.setPadding(Ui.dp(this, 14), Ui.dp(this, 14), Ui.dp(this, 14), Ui.dp(this, 14));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar b, int v, boolean user) { if (user) time.setText(Ui.clock(v)); }
            @Override public void onStartTrackingTouch(SeekBar b) { dragging = true; handler.removeCallbacks(hide); }
            @Override public void onStopTrackingTouch(SeekBar b) { dragging = false; seek(b.getProgress()); controls(true); }
        });
        bottom = Ui.row(this, time);
        bottom.addView(bar, Ui.fill());
        bottom.addView(length);
        int p = Ui.dp(this, 16);
        bottom.setPadding(p, 0, p, p);
        page.addView(bottom, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        for (View v : new View[]{top, bottom}) v.setBackgroundColor(0x99000000);
        page.setOnApplyWindowInsetsListener((v, in) -> {
            top.setPadding(in.getSystemWindowInsetLeft(), in.getSystemWindowInsetTop(), in.getSystemWindowInsetRight(), 0);
            bottom.setPadding(p + in.getSystemWindowInsetLeft(), 0, p + in.getSystemWindowInsetRight(), p + in.getSystemWindowInsetBottom());
            return in;
        });
        setContentView(page);

        video.setOnPreparedListener(m -> {
            player = m;
            m.setOnVideoSizeChangedListener((x, a, b) -> video.requestLayout());
            if (position > 3000 && position < m.getDuration() - 5000) video.seekTo(position);
            bar.setMax(m.getDuration());
            length.setText(Ui.clock(m.getDuration()));
            if (playing) go();
        });
        video.setOnCompletionListener(m -> {
            position = 0;
            playing = false;
            face();
            controls(true);
        });
        video.setOnErrorListener((m, a, b) -> {
            player = null;
            failed = true;
            new android.app.AlertDialog.Builder(this).setMessage("This phone's built-in player can't play this kind of file.")
                    .setPositiveButton("Try another app", (d, x) -> { elsewhere(); finish(); }).setNegativeButton("Close", (d, x) -> finish()).show();
            return true;
        });
        video.getHolder().addCallback(new SurfaceHolder.Callback() {
            @Override public void surfaceCreated(SurfaceHolder h) {}
            @Override public void surfaceChanged(SurfaceHolder h, int f, int a, int b) {}
            @Override public void surfaceDestroyed(SurfaceHolder h) { player = null; } // it's prepared again when the screen returns
        });
        video.setVideoURI(uri);
        List<File> found = path.isEmpty() ? new ArrayList<>() : Subs.find(new File(path));
        if (!found.isEmpty()) load(Uri.fromFile(found.get(0)), false);
        controls(true);
        MusicService m = MusicService.now;
        if (m != null) m.pause();
    }

    private ImageButton big(int icon, String name, Runnable action) {
        ImageButton b = Ui.icon(this, icon, name, Color.WHITE, () -> { action.run(); controls(true); });
        b.setBackground(Ui.ripple(this, 0x99000000, 40));
        b.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        int p = Ui.dp(this, 16);
        b.setPadding(p, p, p, p);
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(Ui.dp(this, 68), Ui.dp(this, 68));
        l.setMargins(p, 0, p, 0);
        b.setLayoutParams(l);
        return b;
    }

    private void controls(boolean show) {
        if (isInPictureInPictureMode()) show = false;
        int v = show ? View.VISIBLE : View.GONE;
        top.setVisibility(v);
        bottom.setVisibility(v);
        middle.setVisibility(v);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                | (show ? 0 : View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY));
        handler.removeCallbacks(hide);
        if (show && playing) handler.postDelayed(hide, 3500);
    }

    private void face() {
        play.setImageResource(playing ? R.drawable.gc_pause : R.drawable.gc_play);
        play.setContentDescription(playing ? "Pause" : "Play");
    }

    private void go() {
        playing = true;
        video.start();
        if (player != null && speed != 1) try { player.setPlaybackParams(player.getPlaybackParams().setSpeed(speed)); } catch (RuntimeException ignored) {}
        face();
    }

    private void toggle() {
        if (playing) {
            playing = false;
            video.pause();
            face();
        } else go();
    }

    private void seek(int ms) {
        if (player == null) return;
        player.seekTo(ms, MediaPlayer.SEEK_CLOSEST);
        position = ms;
        words.setText("");
    }

    private void jump(int by) {
        if (player == null) return;
        int to = Math.max(0, Math.min(video.getDuration(), video.getCurrentPosition() + by));
        seek(to);
        bar.setProgress(to);
        time.setText(Ui.clock(to));
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (player != null) {
                int at = video.getCurrentPosition();
                if (video.isPlaying()) position = at;
                if (!dragging) {
                    bar.setProgress(at);
                    Ui.set(time, Ui.clock(at));
                }
                Ui.set(words, srt == null ? "" : srt.at(at));
            }
            handler.postDelayed(this, 200);
        }
    };

    private void turn() {
        boolean wide = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        setRequestedOrientation(wide ? ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT : ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
        controls(true);
    }

    private void subtitles() {
        List<File> found = path.isEmpty() ? new ArrayList<>() : Subs.find(new File(path));
        List<String> names = new ArrayList<>();
        names.add("Off");
        for (File f : found) names.add(f.getName());
        names.add("Choose a file");
        Ui.menu(this, "Subtitles", names.toArray(new String[0]), i -> {
            if (i == 0) srt = null;
            else if (i <= found.size()) load(Uri.fromFile(found.get(i - 1)), true);
            else startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), 1);
        });
    }

    private void load(Uri from, boolean tell) {
        try (InputStream in = "file".equals(from.getScheme()) ? new FileInputStream(from.getPath()) : getContentResolver().openInputStream(from)) {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            byte[] buffer = new byte[16384];
            for (int n; (n = in.read(buffer)) > 0 && b.size() < 5000000; ) b.write(buffer, 0, n);
            Srt s = new Srt(Srt.decode(b.toByteArray()));
            if (s.size() == 0) throw new java.io.IOException();
            srt = s;
        } catch (Exception e) {
            if (tell) Toast.makeText(this, "That isn't a subtitle file this can read (.srt)", Toast.LENGTH_LONG).show();
        }
    }

    private void more() {
        List<Integer> tracks = new ArrayList<>();
        if (player != null) {
            MediaPlayer.TrackInfo[] all = player.getTrackInfo();
            for (int i = 0; i < all.length; i++) if (all[i].getTrackType() == MediaPlayer.TrackInfo.MEDIA_TRACK_TYPE_AUDIO) tracks.add(i);
        }
        String[] items = tracks.size() > 1 ? new String[]{"Speed", "Small window", "Open in another app", "Audio track"} : new String[]{"Speed", "Small window", "Open in another app"};
        Ui.menu(this, title, items, i -> {
            if (i == 0) {
                String[] names = new String[SPEEDS.length];
                for (int k = 0; k < names.length; k++) names[k] = SPEEDS[k] == 1 ? "Normal" : SPEEDS[k] + " x";
                Ui.menu(this, "Speed", names, k -> { speed = SPEEDS[k]; if (player != null) { player.setPlaybackParams(player.getPlaybackParams().setSpeed(speed)); playing = true; face(); } });
            } else if (i == 1) {
                int w = video.getWidth(), h = video.getHeight();
                double shape = Math.max(0.42, Math.min(2.38, w / (double) Math.max(1, h)));
                enterPictureInPictureMode(new PictureInPictureParams.Builder().setAspectRatio(new Rational((int) (shape * 1000), 1000)).build());
            } else if (i == 2) elsewhere();
            else {
                String[] names = new String[tracks.size()];
                for (int k = 0; k < names.length; k++) names[k] = "Track " + (k + 1) + ", " + player.getTrackInfo()[tracks.get(k)].getLanguage();
                Ui.menu(this, "Audio track", names, k -> { if (player != null) player.selectTrack(tracks.get(k)); });
            }
        });
    }

    private void elsewhere() {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(uri, "video/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, "No other app here plays videos", Toast.LENGTH_LONG).show();
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        if (request == 1 && result == RESULT_OK && data != null && data.getData() != null) load(data.getData(), true);
    }

    @Override public void onPictureInPictureModeChanged(boolean in, Configuration c) {
        super.onPictureInPictureModeChanged(in, c);
        words.setTextSize(in ? 10 : 20);
        controls(!in);
    }

    @Override public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        video.requestLayout();
    }

    @Override protected void onStart() {
        super.onStart();
        if (video != null) handler.post(tick);
    }

    @Override protected void onPause() {
        super.onPause();
        if (video == null || isInPictureInPictureMode()) return;
        remember();
        video.pause();
    }

    @Override protected void onResume() {
        super.onResume();
        if (video != null && playing && player != null) go();
    }

    @Override protected void onStop() {
        super.onStop();
        if (video == null) return;
        remember();
        video.pause();
        handler.removeCallbacks(tick);
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt("position", position);
        out.putBoolean("playing", playing);
    }

    private void remember() {
        if (failed) return;
        JSONObject all = Store.get(this, "videos");
        all.remove(uri.toString()); // so the newest is last
        if (position > 3000) Store.put(all, uri.toString(), position);
        while (all.length() > 200) all.remove(all.keys().next());
        Store.save(this, "videos", all);
    }

    @Override protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        if (video != null) video.stopPlayback();
        super.onDestroy();
    }
}
