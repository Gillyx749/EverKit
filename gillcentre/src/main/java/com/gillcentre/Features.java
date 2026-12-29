package com.gillcentre;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.webkit.WebView;
import com.gillcentre.burner.Wiper;
import java.io.File;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/** The one door between EverKit and the screens that came from GillCentre and Burner. */
public final class Features {
    /** Keeps things in the vault. */
    public interface Keeper { void keep(String key, String json); }

    /** What the user made here, which also goes in the vault. The rest is about this phone: when the alarm rings, how far a video got, which model file is chosen. */
    static final List<String> KEPT = Collections.unmodifiableList(Arrays.asList("bots", "chats", "talk", "card"));
    private static volatile Keeper keeper;

    /** Takes in feedback about a page. False means that it could not be kept. */
    public interface Listener { boolean hear(String place, int kind, String text); }
    public static final String FEEDBACK = "app.everkit.FEEDBACK";
    private static volatile Listener listener;
    public static void listen(Listener l) { listener = l; }

    /** Asks for a note about this page and keeps it with the rest of the app feedback. */
    static void feedback(Activity a, String place) {
        Ui.menu(a, "App feedback: " + place, new String[]{"Doesn't work", "Change this", "New idea"}, kind -> write(a, place, kind, ""));
    }

    private static void write(Activity a, String place, int kind, String text) {
        Ui.ask(a, "App feedback: " + place, "What should change?", text, Ui.LONG_TEXT, said -> {
            Listener l = listener;
            boolean kept = l != null && l.hear(place, kind, said);
            android.widget.Toast.makeText(a, kept ? "Saved in App feedback" : "Not saved. Open EverKit's home page once, then try again.", android.widget.Toast.LENGTH_LONG).show();
            if (!kept) write(a, place, kind, said);
        });
    }

    private Features() {}

    /** Call first in every process. True means that this process is only Burner's. */
    public static boolean burnerOnly(Context c) {
        if (!Wiper.inBurner()) return false;
        Wiper.wipeFiles(c); // Every one starts from nothing, even if the last was killed. This must run before any web page exists.
        WebView.setDataDirectorySuffix("burner");
        return true;
    }

    /** Cleans up after a Burner that was swiped away. */
    public static void start(Context c) { new Thread(() -> Wiper.sweep(c), "sweep").start(); }

    public static void open(Context c, String name) {
        Class<? extends Activity> page;
        switch (name) {
            case "sensors": page = SensorsActivity.class; break;
            case "level": page = LevelActivity.class; break;
            case "ruler": page = RulerActivity.class; break;
            case "sleep": page = SleepActivity.class; break;
            case "media": page = MediaActivity.class; break;
            case "remote": page = RemoteActivity.class; break;
            case "burner": page = com.gillcentre.burner.MainActivity.class; break;
            case "ai": page = AiActivity.class; break;
            case "card": page = CardActivity.class; break;
            default: throw new IllegalArgumentException(name);
        }
        c.startActivity(new Intent(c, page).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    static void changed(String key, String json) {
        Keeper k = keeper;
        if (k != null) k.keep(key, json);
    }

    /**
     * A vault was opened. What it holds replaces what the last one held, and changes that never reached it are handed over again.
     * The folder is never shared over Wi-Fi. It is null when it can't be told where the vault is, and held is null when its file is damaged.
     */
    public static void vault(Context c, String id, File folder, Map<String, String> held, Keeper k) {
        keeper = null;
        Server.hide(c, folder);
        if (held == null) return; // the vault's copy can't be read, so nothing here is changed and nothing is written over it
        Map<String, String> waiting = Store.load(c, id, held);
        keeper = k;
        for (Map.Entry<String, String> e : waiting.entrySet()) k.keep(e.getKey(), e.getValue());
    }

    public static void noVault() { keeper = null; }

    public static void reached(Context c, String key, String json) { Store.reached(c, key, json); }
}
