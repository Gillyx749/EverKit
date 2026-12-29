package com.gillcentre;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.SpannableStringBuilder;
import android.text.style.StyleSpan;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONObject;

/** Chat with an AI that runs on this phone, or listen to several characters talk among themselves. */
public class AiActivity extends Page {
    private static final Pattern BOLD = Pattern.compile("\\*\\*(.+?)\\*\\*|(?<![\\w*])\\*([^\\s*][^*\\n]*?)\\*(?![\\w*])");
    private static final String PLAIN = "You are running offline on a phone. You have no internet access and don't know today's news or the date. ",
            HELPER = "You are a helpful assistant. " + PLAIN + "Give clear, practical answers in plain text, with enough detail to act on but no padding. Say so when you aren't sure.";
    private static final int[] COLORS = {0xFF7FD1FF, 0xFFFFB86B, 0xFFC5A3FF, 0xFF8EE08A, 0xFFFF9AB0, 0xFFFFE07A, 0xFF7FE3D4, 0xFFD9B99B};
    private static final String[][] FIRST_BOTS = {
            {"Nova", "An endlessly optimistic inventor. Gets excited by wild ideas, uses vivid comparisons and always sees how something could work."},
            {"Rex", "A dry, sceptical retired mechanic. Short, blunt sentences, dad jokes and stories about how things were done properly."},
            {"Ivy", "A calm philosopher who gardens. Asks gentle questions, notices what others miss and links everything to plants."},
            {"Captain Biscuit", "A pirate who is far too dramatic about snacks. Boastful, loud, easily distracted and secretly kind."}};

    private Ai ai;
    private String status = "";
    private String draft = ""; // what's typed but not sent
    private LinearLayout messages;
    private ScrollView scroller;
    private TextView partial; // the bubble being written
    private View stop;
    private boolean busy, playing, loading;
    private int loads; // goes up when a load should no longer be reported
    private long answering; // the chat being answered, or 0
    private volatile String sofar = "";
    private volatile int turn; // goes up when an answer should no longer be shown

    @Override protected void onCreate(Bundle state) {
        setup("AI", "Chat", "Bots", "Models");
        super.onCreate(state);
        ai = Ai.get(this);
        if (state != null) draft = state.getString("draft", "");
        JSONObject s = Store.get(this, "ai");
        if (!s.optBoolean("seeded")) {
            JSONArray all = new JSONArray();
            for (int i = 0; i < FIRST_BOTS.length; i++) {
                JSONObject b = Store.add(all);
                Store.put(b, "name", FIRST_BOTS[i][0]);
                Store.put(b, "personality", FIRST_BOTS[i][1]);
                Store.put(b, "in", i < 2);
            }
            Store.save(this, "bots", all);
            Store.save(this, "ai", Store.put(s, "seeded", true));
        }
    }

    @Override protected void onSaveInstanceState(Bundle out) { super.onSaveInstanceState(out); out.putString("draft", draft); }

    @Override protected void onStart() {
        super.onStart();
        ai.keepLoaded();
        rest();
    }

    @Override protected void onStop() {
        super.onStop();
        halt();
        ai.unloadLater();
    }

    @Override void open(int tab) {
        halt();
        draft = "";
        super.open(tab);
    }

    /** What to say while nothing is being written. A model takes a lot of memory, so none is loaded until the person asks. */
    private void rest() {
        if (!busy && !loading) status = Models.chosen(this) == null ? "No AI model yet" : ai.loaded() ? "Ready, running on this phone" : "Not loaded. Load it now, or it loads when you send a message.";
    }

    private void unload() {
        halt();
        loading = false;
        loads++;
        status = "Unloaded. Its memory is free again.";
        new Thread(ai::stop).start();
        redraw();
    }

    private TextView loadButton(boolean wide) {
        TextView b = wide ? Ui.main(this, "", null) : Ui.plain(this, "", null);
        Runnable look = () -> { Ui.set(b, loading || ai.loaded() ? "Unload" : "Load"); b.setVisibility(Models.chosen(this) == null ? View.GONE : View.VISIBLE); };
        b.setOnClickListener(v -> { if (loading || ai.loaded()) unload(); else wake(); look.run(); });
        look.run();
        live.add(look);
        return b;
    }

    private void wake() {
        if (Models.chosen(this) == null || busy || loading) return;
        loading = true;
        int mine = ++loads;
        status = "Loading the model…";
        new Thread(() -> {
            String result;
            try {
                ai.ready();
                result = "Ready, running on this phone";
            } catch (Exception e) { result = e.getMessage(); }
            String text = result;
            handler.post(() -> { if (loads != mine) return; loading = false; if (!busy) status = text; });
        }, "ai wake").start();
    }

    /** Stops whatever is being written. */
    private void halt() {
        turn++;
        String kept = sofar.trim();
        if (busy && answering != 0 && !kept.isEmpty()) keep(answering, kept); // what was written so far stays in the chat
        answering = 0;
        sofar = "";
        playing = false;
        setBusy(false);
    }

    private void setBusy(boolean on) {
        busy = on;
        if (on) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    @Override View show(int tab) {
        pace = 500;
        partial = null;
        return tab == 0 ? chat() : tab == 1 ? bots() : models();
    }

    // ---- Shared parts

    private interface Done { void with(String text, String problem); }

    /** Asks the AI, showing the answer as it's written. */
    private void ask(String system, JSONArray chat, int limit, double temperature, boolean tidyEnd, Done done) {
        int mine = ++turn;
        setBusy(true);
        status = ai.loaded() ? "Thinking…" : "Loading the model, then thinking…";
        sofar = "";
        new Thread(() -> {
            StringBuilder text = new StringBuilder();
            long[] shown = {0};
            String problem = null;
            boolean cut = false;
            try {
                cut = ai.ask(system, chat, limit, temperature, piece -> {
                    if (turn != mine) return false;
                    text.append(piece);
                    sofar = text.toString();
                    long now = SystemClock.elapsedRealtime();
                    if (now - shown[0] > 100) {
                        shown[0] = now;
                        CharSequence soFar = tidy(text.toString());
                        handler.post(() -> {
                            if (turn != mine || partial == null) return;
                            boolean bottom = !scroller.canScrollVertically(1);
                            status = "Writing…";
                            partial.setText(soFar);
                            if (bottom) toBottom();
                        });
                    }
                    return true;
                });
            } catch (Exception e) { problem = e.getMessage() == null ? "The AI had a problem" : e.getMessage(); }
            String all = cut && tidyEnd ? Talk.whole(text.toString().trim()) : text.toString().trim(), error = problem;
            handler.post(() -> {
                if (turn != mine) return;
                setBusy(false);
                status = error == null ? "Ready, running on this phone" : error;
                done.with(all, error);
            });
        }, "ai ask").start();
    }

    private void toBottom() {
        ScrollView s = scroller;
        if (s != null) s.post(() -> s.scrollTo(0, s.getChildAt(0).getHeight()));
    }

    private TextView bubble(String name, int color, String text, boolean mine) {
        LinearLayout c = Ui.column(this);
        c.setBackground(Ui.box(this, mine ? 0xFF1F4A45 : Ui.CARD, 18));
        c.setPadding(Ui.dp(this, 14), Ui.dp(this, 10), Ui.dp(this, 14), Ui.dp(this, 10));
        if (name != null) c.addView(Ui.bold(this, name, 13, color));
        TextView t = Ui.text(this, mine ? text : tidy(text), 16, Ui.TEXT);
        t.setTextIsSelectable(true);
        c.addView(t);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, -2);
        p.gravity = mine ? Gravity.END : Gravity.START;
        p.topMargin = Ui.dp(this, 8);
        if (mine) p.leftMargin = Ui.dp(this, 48);
        else p.rightMargin = Ui.dp(this, 24);
        messages.addView(c, p);
        return t;
    }

    /** Shows the little formatting models use: bold, bullets and headings. */
    private static CharSequence tidy(String text) {
        text = text.replaceAll("(?m)^#{1,6} +(.*?)\\**$", "**$1**").replaceAll("(?m)^(\\s*)[*-] +", "$1• ");
        SpannableStringBuilder out = new SpannableStringBuilder();
        Matcher m = BOLD.matcher(text);
        int at = 0;
        while (m.find()) {
            out.append(text, at, m.start());
            int start = out.length();
            boolean bold = m.group(1) != null;
            out.append(bold ? m.group(1).replace("**", "") : m.group(2));
            out.setSpan(new StyleSpan(bold ? Typeface.BOLD : Typeface.ITALIC), start, out.length(), 0);
            at = m.end();
        }
        return out.append(text, at, text.length());
    }

    private View statusLine(View... buttons) {
        LinearLayout r = Ui.row(this);
        r.setPadding(Ui.dp(this, 16), 0, Ui.dp(this, 8), 0);
        TextView t = Ui.text(this, status, 13, Ui.DIM);
        t.setMaxLines(3);
        r.addView(t, Ui.fill());
        r.addView(loadButton(false));
        for (View b : buttons) r.addView(b);
        live.add(() -> Ui.set(t, status));
        return r;
    }

    private void list(LinearLayout page) {
        messages = Ui.column(this);
        messages.setPadding(Ui.dp(this, 16), 0, Ui.dp(this, 16), Ui.dp(this, 12));
        scroller = new ScrollView(this);
        scroller.addView(messages);
        page.addView(scroller, new LinearLayout.LayoutParams(-1, 0, 1));
    }

    private interface Send { boolean now(String text); }

    private void entry(LinearLayout page, String hint, Send send) {
        LinearLayout r = Ui.row(this);
        r.setPadding(Ui.dp(this, 16), Ui.dp(this, 4), Ui.dp(this, 8), Ui.dp(this, 8));
        r.setGravity(Gravity.BOTTOM);
        EditText e = Ui.field(this, hint, draft, Ui.LONG_TEXT | android.text.InputType.TYPE_TEXT_FLAG_AUTO_CORRECT);
        e.setMaxLines(5);
        e.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(android.text.Editable s) { draft = s.toString(); }
        });
        r.addView(e, Ui.fill());
        r.addView(Ui.icon(this, R.drawable.gc_mic, "Speak instead of typing", Ui.DIM, () -> Dictate.start(this, said -> {
            e.setText(draft.trim().isEmpty() ? said : draft.trim() + " " + said);
            e.setSelection(e.length());
        })));
        r.addView(Ui.icon(this, R.drawable.gc_send, "Send", Ui.ACCENT, () -> {
            String text = e.getText().toString().trim();
            if (text.isEmpty() || !send.now(text)) return;
            draft = "";
            e.setText("");
            redraw();
        }));
        page.addView(r);
    }

    @Override public void onRequestPermissionsResult(int code, String[] names, int[] results) {
        if (code == Dictate.ASK) Toast.makeText(this, results.length > 0 && results[0] == 0 ? "Tap the microphone again to speak" : "Voice typing needs the microphone", Toast.LENGTH_LONG).show();
    }

    private void noModel(LinearLayout l) {
        l.addView(Ui.text(this, "The AI needs a model file, which is its brain. It lives on this phone, so nothing you say leaves it.", 16, Ui.TEXT), Ui.below(this, 16));
        l.addView(Ui.main(this, "Set up a model", () -> open(2)), Ui.below(this, 12));
    }

    private void share(String text) { startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null)); }

    // ---- Chat

    private JSONObject current(JSONArray all) {
        JSONObject c = Store.find(all, Store.get(this, "ai").optLong("chat"));
        return c != null ? c : new JSONObject();
    }

    private void fresh(String name, String personality) {
        halt();
        JSONArray all = Store.list(this, "chats");
        for (int i = all.length() - 1; i >= 0; i--) if (Store.array(all.optJSONObject(i), "messages").length() == 0) all.remove(i);
        JSONObject c = Store.add(all);
        Store.put(c, "with", name);
        Store.put(c, "personality", personality);
        Store.save(this, "chats", all);
        Store.save(this, "ai", Store.put(Store.get(this, "ai"), "chat", c.optLong("id")));
        super.open(0);
        wake();
    }

    private View chat() {
        LinearLayout page = Ui.column(this);
        JSONObject c = current(Store.list(this, "chats"));
        String with = c.optString("with");
        page.addView(statusLine(Ui.icon(this, R.drawable.gc_add, "New chat", Ui.TEXT, this::pickPerson), Ui.icon(this, R.drawable.gc_more, "Chat options", Ui.TEXT, this::chatMenu)));
        list(page);
        JSONArray said = Store.array(c, "messages");
        if (Models.chosen(this) == null) noModel(messages);
        else if (said.length() == 0) messages.addView(Ui.text(this, with.isEmpty() ? "Ask anything. It runs on this phone and works without internet. It can be wrong, so check what matters." : "You're talking to " + with + ".", 15, Ui.DIM), Ui.below(this, 24));
        for (int i = 0; i < said.length(); i++) {
            JSONObject m = said.optJSONObject(i);
            boolean mine = m.optString("role").equals("user");
            bubble(mine || with.isEmpty() ? null : with, COLORS[0], m.optString("content"), mine);
        }
        if (busy) {
            partial = bubble(with.isEmpty() ? null : with, COLORS[0], "…", false);
            messages.addView(stop = Ui.plain(this, "Stop", () -> { halt(); status = "Stopped"; redraw(); }), Ui.below(this, 8));
        } else if (said.length() > 0 && said.optJSONObject(said.length() - 1).optString("role").equals("user"))
            messages.addView(Ui.plain(this, "Answer this", this::answer), Ui.below(this, 8));
        entry(page, "Ask anything", text -> {
            if (busy) { Toast.makeText(this, "Let it finish first, or tap Stop", Toast.LENGTH_SHORT).show(); return false; }
            JSONArray all = Store.list(this, "chats");
            JSONObject now = current(all);
            if (now.optLong("id") == 0) {
                now = Store.add(all);
                Store.save(this, "ai", Store.put(Store.get(this, "ai"), "chat", now.optLong("id")));
            }
            JSONArray m = Store.array(now, "messages");
            if (m.length() == 0) Store.put(now, "title", text.length() > 40 ? text.substring(0, 40).trim() + "…" : text);
            m.put(Store.put(Store.put(new JSONObject(), "role", "user"), "content", text));
            Store.save(this, "chats", all);
            if (Models.chosen(this) != null) handler.post(this::answer);
            return true;
        });
        toBottom();
        return page;
    }

    private void keep(long chat, String text) {
        JSONArray all = Store.list(this, "chats");
        JSONObject now = Store.find(all, chat);
        if (now != null) Store.array(now, "messages").put(Store.put(Store.put(new JSONObject(), "role", "assistant"), "content", text));
        Store.save(this, "chats", all);
    }

    private void answer() {
        halt();
        JSONObject c = current(Store.list(this, "chats"));
        long id = c.optLong("id");
        answering = id;
        String with = c.optString("with");
        String system = with.isEmpty() ? HELPER : "You are " + with + ". " + c.optString("personality") + " Stay in character while talking with the person using this phone. Talk naturally in plain text and keep it conversational. " + PLAIN;
        ask(system, Store.array(c, "messages"), 1024, with.isEmpty() ? .7 : .9, false, (text, problem) -> {
            answering = 0;
            if (!text.isEmpty()) keep(id, text);
            if (text.isEmpty() || partial == null) { redraw(); return; }
            partial.setText(tidy(text)); // a full redraw would close the keyboard on someone typing their next message
            messages.removeView(stop);
        });
        redraw();
    }

    private void pickPerson() {
        JSONArray bots = Store.list(this, "bots");
        String[] names = new String[bots.length() + 1];
        names[0] = "The assistant";
        for (int i = 0; i < bots.length(); i++) names[i + 1] = bots.optJSONObject(i).optString("name");
        Ui.menu(this, "New chat with", names, i -> {
            if (i == 0) fresh("", "");
            else fresh(names[i], bots.optJSONObject(i - 1).optString("personality"));
        });
    }

    private void chatMenu() {
        Ui.menu(this, "Chat", new String[]{"Past chats", "Copy last answer", "Share this chat", "Delete this chat"}, i -> {
            JSONArray all = Store.list(this, "chats");
            JSONObject c = current(all);
            JSONArray m = Store.array(c, "messages");
            if (i == 0) past(all);
            else if (i == 3) Ui.confirm(this, "Delete this chat?", "Delete", () -> {
                halt();
                JSONArray now = Store.list(this, "chats");
                Store.remove(now, c.optLong("id"));
                Store.save(this, "chats", now);
                redraw();
            });
            else if (i == 1) {
                for (int k = m.length() - 1; k >= 0; k--) if (m.optJSONObject(k).optString("role").equals("assistant")) {
                    getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("answer", m.optJSONObject(k).optString("content")));
                    Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show();
                    break;
                }
            } else {
                StringBuilder s = new StringBuilder();
                for (int k = 0; k < m.length(); k++) s.append(m.optJSONObject(k).optString("role").equals("user") ? "Me: " : (c.optString("with").isEmpty() ? "AI" : c.optString("with")) + ": ").append(m.optJSONObject(k).optString("content")).append("\n\n");
                if (s.length() > 0) share(s.toString().trim());
            }
        });
    }

    private void past(JSONArray all) {
        List<JSONObject> found = new ArrayList<>();
        List<String> names = new ArrayList<>();
        for (int i = all.length() - 1; i >= 0; i--) if (Store.array(all.optJSONObject(i), "messages").length() > 0) {
            JSONObject c = all.optJSONObject(i);
            found.add(c);
            names.add((c.optString("with").isEmpty() ? "" : c.optString("with") + ": ") + c.optString("title"));
        }
        if (found.isEmpty()) { Toast.makeText(this, "No past chats yet", Toast.LENGTH_SHORT).show(); return; }
        Ui.menu(this, "Past chats", names.toArray(new String[0]), i -> {
            halt();
            Store.save(this, "ai", Store.put(Store.get(this, "ai"), "chat", found.get(i).optLong("id")));
            redraw();
        });
    }

    // ---- Bots

    private List<Talk.Bot> cast() {
        List<Talk.Bot> out = new ArrayList<>();
        JSONArray all = Store.list(this, "bots");
        for (int i = 0; i < all.length(); i++) if (all.optJSONObject(i).optBoolean("in")) out.add(new Talk.Bot(all.optJSONObject(i).optString("name"), all.optJSONObject(i).optString("personality")));
        return out;
    }

    private List<Talk.Line> lines(JSONObject talk) {
        List<Talk.Line> out = new ArrayList<>();
        JSONArray a = Store.array(talk, "lines");
        for (int i = 0; i < a.length(); i++) out.add(new Talk.Line(a.optJSONObject(i).optString("who"), a.optJSONObject(i).optString("text")));
        return out;
    }

    private int color(String name) {
        JSONArray all = Store.list(this, "bots");
        for (int i = 0; i < all.length(); i++) if (all.optJSONObject(i).optString("name").equals(name)) return COLORS[i % COLORS.length];
        return Ui.DIM;
    }

    private View bots() {
        LinearLayout page = Ui.column(this);
        JSONObject talk = Store.get(this, "talk");
        List<Talk.Line> lines = lines(talk);
        boolean started = lines.size() > 0 || playing;
        if (!started) return setupBots(talk);
        page.addView(statusLine(Ui.icon(this, playing ? R.drawable.gc_pause : R.drawable.gc_play, playing ? "Pause the bots" : "Keep going", Ui.ACCENT, () -> {
            if (playing) { halt(); status = "Paused"; redraw(); }
            else play();
        }), Ui.icon(this, R.drawable.gc_more, "Conversation options", Ui.TEXT, () -> Ui.menu(this, "Conversation", new String[]{"Change bots or topic", "Share", "Start again"}, i -> {
            if (i == 1) {
                StringBuilder s = new StringBuilder();
                for (Talk.Line l : lines(Store.get(this, "talk"))) s.append(l.who.isEmpty() ? "Me" : l.who).append(": ").append(l.text).append("\n\n");
                share(s.toString().trim());
                return;
            }
            halt();
            if (i == 2) Ui.confirm(this, "Clear this conversation and start again?", "Clear", () -> {
                Store.save(this, "talk", Store.put(Store.get(this, "talk"), "lines", new JSONArray()));
                redraw();
            });
            else settings();
        }))));
        list(page);
        for (Talk.Line l : lines) bubble(l.who.isEmpty() ? null : l.who, color(l.who), l.text, l.who.isEmpty());
        List<Talk.Bot> cast = cast();
        if (busy && cast.size() > 0) {
            String next = cast.get(Talk.next(cast, lines)).name;
            partial = bubble(next, color(next), "…", false);
        }
        entry(page, "Join in", text -> {
            JSONObject t = Store.get(this, "talk");
            Store.array(t, "lines").put(Store.put(Store.put(new JSONObject(), "who", ""), "text", text));
            Store.save(this, "talk", t);
            handler.post(this::play); // whoever was talking stops, and someone answers
            return true;
        });
        toBottom();
        return page;
    }

    /** Changing bots or topic keeps what's been said. */
    private void settings() {
        android.app.AlertDialog d = new android.app.AlertDialog.Builder(this).setTitle("Bots and topic").setPositiveButton("Done", null).create();
        d.setView(setupBots(Store.get(this, "talk"), true));
        d.setOnDismissListener(x -> { if (!isFinishing()) redraw(); });
        d.show();
        d.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM);
    }

    private View setupBots(JSONObject talk) { return setupBots(talk, false); }

    private View setupBots(JSONObject talk, boolean midway) {
        LinearLayout l = Ui.column(this);
        if (Models.chosen(this) == null) noModel(l);
        if (!midway) l.addView(Ui.text(this, "Pick two or more bots and let them talk to each other. You can join in whenever you like.", 15, Ui.DIM));
        EditText topic = Ui.field(this, "Topic, or leave empty", talk.optString("topic"), Ui.WORDS);
        topic.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(android.text.Editable s) { Store.save(AiActivity.this, "talk", Store.put(Store.get(AiActivity.this, "talk"), "topic", s.toString().trim())); }
        });
        l.addView(topic, Ui.below(this, 8));
        LinearLayout lengths = Ui.column(this);
        l.addView(lengths, Ui.below(this, 8));
        Runnable[] draw = {null};
        draw[0] = () -> {
            lengths.removeAllViews();
            lengths.addView(Ui.choice(this, Talk.LENGTHS, Store.get(this, "talk").optInt("length", 1), i -> { Store.save(this, "talk", Store.put(Store.get(this, "talk"), "length", i)); draw[0].run(); }));
        };
        draw[0].run();
        JSONArray all = Store.list(this, "bots");
        LinearLayout people = Ui.column(this);
        for (int i = 0; i < all.length(); i++) {
            JSONObject b = all.optJSONObject(i);
            long id = b.optLong("id");
            LinearLayout r = Ui.row(this), words = Ui.column(this);
            r.setBackground(Ui.box(this, Ui.CARD, 18));
            r.setPadding(Ui.dp(this, 8), Ui.dp(this, 8), 0, Ui.dp(this, 8));
            android.widget.CheckBox in = new android.widget.CheckBox(this);
            in.setChecked(b.optBoolean("in"));
            in.setContentDescription(b.optString("name") + " takes part");
            in.setOnCheckedChangeListener((v, on) -> {
                JSONArray now = Store.list(this, "bots");
                JSONObject x = Store.find(now, id);
                if (x != null) Store.put(x, "in", on);
                Store.save(this, "bots", now);
            });
            r.addView(in);
            words.setPadding(Ui.dp(this, 8), 0, 0, 0);
            words.addView(Ui.bold(this, b.optString("name"), 16, COLORS[i % COLORS.length]));
            TextView about = Ui.text(this, b.optString("personality"), 13, Ui.DIM);
            about.setMaxLines(midway ? 1 : 3);
            about.setEllipsize(android.text.TextUtils.TruncateAt.END);
            words.addView(about);
            r.addView(words, Ui.fill());
            if (!midway) {
                r.addView(Ui.icon(this, R.drawable.gc_more, "Change " + b.optString("name"), Ui.DIM, () -> Ui.menu(this, b.optString("name"), new String[]{"Edit", "Chat with only this one", "Delete"}, k -> {
                    if (k == 0) edit(b);
                    else if (k == 1) fresh(b.optString("name"), b.optString("personality"));
                    else Ui.confirm(this, "Delete " + b.optString("name") + "?", "Delete", () -> {
                        JSONArray now = Store.list(this, "bots");
                        Store.remove(now, id);
                        Store.save(this, "bots", now);
                        redraw();
                    });
                })));
                r.setOnClickListener(v -> edit(b));
            }
            people.addView(r, Ui.below(this, 8));
        }
        l.addView(people);
        if (midway) {
            l.setPadding(Ui.dp(this, 24), Ui.dp(this, 8), Ui.dp(this, 24), 0);
            ScrollView s = new ScrollView(this);
            s.addView(l);
            return s;
        }
        l.addView(Ui.plain(this, "Make a new bot", () -> edit(null)), Ui.below(this, 8));
        l.addView(Ui.main(this, "Start talking", this::play), Ui.below(this, 16));
        return scroll(l);
    }

    private void edit(JSONObject old) {
        EditText name = Ui.field(this, "Name", old == null ? "" : old.optString("name"), Ui.WORDS), who = Ui.field(this, "Personality: who they are, how they talk, what they care about", old == null ? "" : old.optString("personality"), Ui.LONG_TEXT);
        who.setMinLines(3);
        Ui.form(this, old == null ? "New bot" : "Edit bot", "Save", () -> {
            String n = name.getText().toString().replaceAll("[:\\n]", " ").trim(), p = who.getText().toString().trim();
            JSONArray all = Store.list(this, "bots");
            if (n.isEmpty()) { Toast.makeText(this, "The bot needs a name", Toast.LENGTH_LONG).show(); return; }
            for (int i = 0; i < all.length(); i++) if (all.optJSONObject(i).optString("name").equalsIgnoreCase(n) && (old == null || all.optJSONObject(i).optLong("id") != old.optLong("id"))) {
                Toast.makeText(this, "There's already a bot called " + n, Toast.LENGTH_LONG).show();
                return;
            }
            JSONObject b = old == null ? Store.put(Store.add(all), "in", true) : Store.find(all, old.optLong("id"));
            if (b == null) return;
            Store.put(b, "name", n);
            Store.put(b, "personality", p.isEmpty() ? "Friendly and curious." : p.length() > 600 ? p.substring(0, 600) : p);
            Store.save(this, "bots", all);
            redraw();
        }, name, who);
    }

    private void play() {
        if (Models.chosen(this) == null) { open(2); return; }
        if (cast().size() < 2) { Toast.makeText(this, "Tick at least two bots", Toast.LENGTH_LONG).show(); return; }
        halt();
        playing = true;
        speak(0);
    }

    private void speak(int said) {
        if (!playing) return;
        List<Talk.Bot> cast = cast();
        if (cast.size() < 2) { halt(); redraw(); return; }
        if (said >= 40) { halt(); status = "Taking a break. Tap play for more."; redraw(); return; } // so a forgotten phone doesn't go flat
        JSONObject talk = Store.get(this, "talk");
        List<Talk.Line> lines = lines(talk);
        int length = Math.max(0, Math.min(2, talk.optInt("length", 1)));
        Talk.Bot next = cast.get(Talk.next(cast, lines));
        String scene = Talk.scene(cast, talk.optString("topic"), length);
        JSONArray prompt = new JSONArray().put(Store.put(Store.put(new JSONObject(), "role", "user"), "content", Talk.turn(lines, next.name, Math.max(1500, 9500 - scene.length()))));
        ask(scene, prompt, Talk.TOKENS[length], .95, true, (text, problem) -> {
            String clean = Talk.clean(text, next.name, cast);
            if (problem != null || clean.isEmpty()) {
                playing = false;
                if (problem == null) status = next.name + " had nothing to say. Tap play to try again.";
                redraw();
                return;
            }
            JSONObject now = Store.get(this, "talk");
            Store.array(now, "lines").put(Store.put(Store.put(new JSONObject(), "who", next.name), "text", clean));
            Store.save(this, "talk", now);
            if (partial != null) partial.setText(tidy(clean));
            speak(said + 1);
        });
        if (said == 0 || messages == null || partial == null) { keepPlace(); return; }
        boolean bottom = !scroller.canScrollVertically(1); // added in place, so someone typing isn't interrupted
        partial = bubble(next.name, color(next.name), "…", false);
        if (bottom) toBottom();
    }

    /** Redraws, but doesn't drag the person to the bottom if they've scrolled up to read. */
    private void keepPlace() {
        ScrollView old = scroller;
        boolean reading = old != null && old.isAttachedToWindow() && old.canScrollVertically(1);
        int y = old == null ? 0 : old.getScrollY();
        redraw();
        if (reading) { ScrollView s = scroller; s.post(() -> s.post(() -> s.scrollTo(0, y))); }
    }

    // ---- Models

    private View models() {
        LinearLayout l = Ui.column(this);
        List<File> all = Models.all(this);
        File chosen = Models.chosen(this);
        if (all.isEmpty()) l.addView(Ui.bold(this, "No models found yet", 18, Ui.TEXT));
        else {
            TextView t = Ui.text(this, status, 14, Ui.DIM);
            live.add(() -> Ui.set(t, status));
            l.addView(t);
            l.addView(loadButton(true), Ui.below(this, 8));
            l.addView(Ui.text(this, "A loaded model fills about as much memory as its file. It is unloaded ten minutes after you leave this page, or at once with Unload.", 13, Ui.DIM), Ui.below(this, 8));
        }
        for (File f : all) {
            boolean on = f.equals(chosen);
            LinearLayout r = Ui.row(this), words = Ui.column(this);
            r.setBackground(Ui.ripple(this, on ? 0xFF1F4A45 : Ui.CARD, 18));
            r.setPadding(Ui.dp(this, 16), Ui.dp(this, 10), 0, Ui.dp(this, 10));
            words.addView(Ui.bold(this, f.getName().replaceAll("(?i)\\.gguf$", ""), 16, Ui.TEXT));
            words.addView(Ui.text(this, String.format("%.1f GB", f.length() / 1e9) + (on ? ", in use" : ", tap to use"), 13, on ? Ui.ACCENT : Ui.DIM));
            r.addView(words, Ui.fill());
            r.addView(Ui.icon(this, R.drawable.gc_more, "Model options", Ui.DIM, () -> Ui.menu(this, f.getName(), new String[]{"Rename", "Delete"}, k -> {
                if (k == 0) Ui.ask(this, "Name", "Name", f.getName().replaceAll("(?i)\\.gguf$", ""), Ui.WORDS, v -> {
                    File to = new File(f.getParentFile(), v.replaceAll("[^\\w .()+-]", "_").trim() + ".gguf");
                    ai.stop();
                    if (to.exists() || !f.renameTo(to)) Toast.makeText(this, "Couldn't rename it. Is that name taken?", Toast.LENGTH_LONG).show();
                    else if (on) Models.choose(this, to);
                    redraw();
                });
                else Ui.confirm(this, "Delete " + f.getName() + " from this phone? To use it again you'd have to copy it back.", "Delete", () -> {
                    if (on) ai.stop();
                    f.delete();
                    redraw();
                });
            })));
            r.setOnClickListener(v -> { if (!on && (loading || ai.loaded())) unload(); Models.choose(this, f); rest(); redraw(); });
            l.addView(r, Ui.below(this, 8));
        }
        TextView copying = Ui.text(this, "", 14, Ui.WARM);
        l.addView(copying, Ui.below(this, 8));
        boolean was = Models.copying != null;
        live.add(() -> {
            Ui.set(copying, Models.copying != null ? Models.copying : Models.problem != null ? Models.problem : "");
            if (was != (Models.copying != null)) handler.post(this::redraw);
        });
        if (was) l.addView(Ui.plain(this, "Stop copying", Models::stopCopying));
        else l.addView(Ui.main(this, "Add a model from this phone", () -> {
            Models.problem = null;
            startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), 1);
        }));

        LinearLayout c = Ui.card(this);
        c.addView(Ui.bold(this, "Adding a model from a computer", 16, Ui.TEXT));
        c.addView(Ui.text(this, "1. Download a model file. Its name must end in .gguf. Look for ones marked \"instruct\" or \"it\", with Q4 in the name.\n\n"
                + "2. Pick a size that fits this phone. Up to about 3.5 GB works on 8 GB of memory. Smaller ones (1 to 2 GB) answer faster.\n\n"
                + "3. Connect the phone by USB, choose File transfer, and copy the file into:\n\n" + Models.FOLDER + "\n\nYou can call it anything, as long as it still ends in .gguf.\n\n4. Come back here and tap it.", 14, Ui.DIM), Ui.below(this, 8));
        if (!Models.open()) {
            c.addView(Ui.text(this, "To look in that folder, EverKit needs access to your files.", 14, Ui.WARM), Ui.below(this, 12));
            c.addView(Ui.plain(this, "Allow access to files", () -> startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + getPackageName())))), Ui.below(this, 8));
        } else c.addView(Ui.plain(this, "Check again", this::redraw), Ui.below(this, 12));
        l.addView(c, Ui.below(this, 16));
        l.addView(Ui.text(this, "Models added with the button are kept in the app's own folder, and removed if you uninstall EverKit. Ones in " + Models.FOLDER + " stay.\n\nThe engine is llama.cpp, used under the MIT licence.", 13, Ui.DIM), Ui.below(this, 12));
        return scroll(l);
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        if (request == 1 && result == RESULT_OK && data != null && data.getData() != null) Models.copy(getApplicationContext(), data.getData());
    }
}
