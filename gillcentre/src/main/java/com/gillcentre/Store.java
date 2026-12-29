package com.gillcentre;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.HashMap;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Everything the app remembers, as small JSON lists and settings. */
final class Store {
    private Store() {}

    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences("gillcentre", Context.MODE_PRIVATE); }

    static synchronized JSONArray list(Context c, String key) {
        try { return new JSONArray(prefs(c).getString(key, "[]")); }
        catch (JSONException e) { return new JSONArray(); }
    }

    static synchronized JSONObject get(Context c, String key) {
        try { return new JSONObject(prefs(c).getString(key, "{}")); }
        catch (JSONException e) { return new JSONObject(); }
    }

    static synchronized void save(Context c, String key, Object json) {
        SharedPreferences.Editor e = prefs(c).edit().putString(key, json.toString());
        if (Features.KEPT.contains(key)) e.putBoolean(UNSAVED + key, true);
        e.commit(); // commit: an alarm may read it straight away
        if (Features.KEPT.contains(key)) Features.changed(key, json.toString());
    }

    // ---- What is also kept in the vault

    /** Marks something that the vault does not have yet. */
    private static final String UNSAVED = "unsaved:";

    /** Takes over what the vault holds, except for a change that never reached this same vault. Returns those changes. */
    static synchronized Map<String, String> load(Context c, String vault, Map<String, String> held) {
        SharedPreferences p = prefs(c);
        boolean same = vault.equals(p.getString("vault", null));
        SharedPreferences.Editor e = p.edit().putString("vault", vault);
        Map<String, String> waiting = new HashMap<>();
        for (String key : Features.KEPT) {
            if (same && p.getBoolean(UNSAVED + key, false)) { waiting.put(key, p.getString(key, "")); continue; }
            e.remove(UNSAVED + key);
            if (held.containsKey(key)) e.putString(key, held.get(key));
            else e.remove(key);
        }
        // The first bots are made once for each vault.
        if (!held.containsKey("bots") && !waiting.containsKey("bots")) e.putString("ai", put(get(c, "ai"), "seeded", false).toString());
        e.commit();
        return waiting;
    }

    /** The vault now has this. A newer change stays marked. */
    static synchronized void reached(Context c, String key, String value) {
        if (value.equals(prefs(c).getString(key, null))) prefs(c).edit().remove(UNSAVED + key).commit();
    }

    static JSONObject put(JSONObject o, String key, Object value) {
        try { return o.put(key, value); }
        catch (JSONException e) { throw new IllegalArgumentException(e); }
    }

    static JSONObject find(JSONArray a, long id) {
        for (int i = 0; i < a.length(); i++) if (a.optJSONObject(i).optLong("id") == id) return a.optJSONObject(i);
        return null;
    }

    static void remove(JSONArray a, long id) {
        for (int i = a.length() - 1; i >= 0; i--) if (a.optJSONObject(i).optLong("id") == id) a.remove(i);
    }

    static JSONObject add(JSONArray a) {
        long id = System.currentTimeMillis();
        while (find(a, id) != null) id++;
        JSONObject o = put(new JSONObject(), "id", id);
        a.put(o);
        return o;
    }

    static JSONArray array(JSONObject o, String key) {
        JSONArray a = o.optJSONArray(key);
        if (a == null) put(o, key, a = new JSONArray());
        return a;
    }
}
