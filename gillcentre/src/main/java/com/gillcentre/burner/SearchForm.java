package com.gillcentre.burner;

import android.app.DatePickerDialog;
import android.graphics.Color;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

/** The detailed search page. Fill in any of it, and the search is written for you. Forgotten on close like everything else. */
final class SearchForm extends LinearLayout {
    private static final String[] TYPES = {"", "pdf", "docx", "xlsx", "pptx", "txt"}, TYPE_NAMES = {"Any", "PDF", "Word", "Excel", "PowerPoint", "Text"},
            TIMES = {"", "d", "w", "m", "y", "range"}, TIME_NAMES = {"Any time", "Past day", "Past week", "Past month", "Past year", "Between dates"},
            PRESETS = {"Product manuals", "Reddit", "Forums", "Australian government", "Recent news", "Clear all"};
    private final MainActivity a;
    private final Consumer<String> open;
    private final LinearLayout l;
    private final EditText words, exact, any, without, site, notSite, title, address, preview;
    private final TextView dates;
    private final List<Runnable> redraw = new ArrayList<>();
    private Search search = new Search();
    private boolean filling;

    SearchForm(MainActivity a, Runnable close, Consumer<String> open) {
        super(a);
        this.a = a;
        this.open = open;
        setOrientation(VERTICAL);
        setBackgroundColor(MainActivity.BG);
        setClickable(true); // keep taps from reaching the page underneath
        LinearLayout top = new LinearLayout(a);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(a.button(com.gillcentre.R.drawable.gc_back, "Back", close), new LayoutParams(a.dp(48), a.dp(48)));
        top.addView(a.label("Detailed search", 20, MainActivity.TEXT));
        addView(top);

        l = new LinearLayout(a);
        l.setOrientation(VERTICAL);
        l.setPadding(a.dp(16), 0, a.dp(16), a.dp(24));
        ScrollView s = new ScrollView(a);
        s.addView(l);
        addView(s, new LayoutParams(-1, 0, 1));

        note("Fill in as much or as little as you like. Start from a ready-made one if it fits:");
        chips(PRESETS, null, this::preset);
        words = entry("All of these words", "dishwasher not draining");
        exact = entry("This exact phrase", "error code E24");
        any = entry("Any of these (put commas between)", "Bosch, Siemens, Neff");
        without = entry("Leave out these words", "for sale, rental");
        site = entry("Only on these websites", "reddit.com, or .edu.au for a whole kind");
        notSite = entry("Not on these websites", "pinterest.com");
        title = entry("Words in the page's title", "service manual");
        address = entry("Words in the web address", "forum");
        heading("Kind of file");
        chips(TYPE_NAMES, () -> index(TYPES, search.type), i -> { search.type = TYPES[i]; changed(); });
        heading("How recent");
        chips(TIME_NAMES, () -> index(TIMES, search.when), i -> {
            search.when = TIMES[i];
            changed();
            if (i == 5) pick();
        });
        dates = a.label("", 14, MainActivity.ACCENT);
        dates.setMinHeight(a.dp(40));
        dates.setGravity(Gravity.CENTER_VERTICAL);
        dates.setOnClickListener(v -> pick());
        l.addView(dates);
        heading("Where");
        chips(new String[]{"Anywhere", "Australia"}, () -> search.australia ? 1 : 0, i -> { search.australia = i == 1; changed(); });
        heading("Search with");
        chips(new String[]{"DuckDuckGo", "Google"}, () -> search.google ? 1 : 0, i -> { search.google = i == 1; changed(); });
        note("Google follows these filters more strictly, but knows more about who's asking.");

        LinearLayout foot = new LinearLayout(a);
        foot.setGravity(Gravity.CENTER_VERTICAL);
        foot.setPadding(a.dp(16), a.dp(8), a.dp(16), a.dp(8));
        foot.setBackgroundColor(MainActivity.FIELD);
        preview = a.field("Your search appears here");
        preview.setTextSize(14);
        preview.setPadding(0, 0, a.dp(8), 0);
        preview.setSingleLine(false);
        preview.setMaxLines(3);
        preview.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        preview.setContentDescription("The finished search. You can change it by hand.");
        foot.addView(preview, new LayoutParams(0, -2, 1));
        TextView go = a.label("Search", 16, 0xFF2B1206);
        go.setGravity(Gravity.CENTER);
        go.setPadding(a.dp(20), 0, a.dp(20), 0);
        go.setBackground(a.box(MainActivity.ACCENT, 22));
        go.setOnClickListener(v -> go());
        foot.addView(go, new LayoutParams(-2, a.dp(44)));
        addView(foot);
        changed();
    }

    private static int index(String[] all, String s) {
        for (int i = 0; i < all.length; i++) if (all[i].equals(s)) return i;
        return 0;
    }

    private void note(String s) {
        TextView t = a.label(s, 13, MainActivity.MUTED);
        t.setPadding(0, a.dp(8), 0, 0);
        l.addView(t);
    }

    private void heading(String s) {
        TextView t = a.label(s, 14, MainActivity.TEXT);
        t.setPadding(a.dp(2), a.dp(14), 0, a.dp(6));
        l.addView(t);
    }

    private EditText entry(String name, String example) {
        heading(name);
        EditText e = a.field(example);
        e.setHintTextColor(0xFF74767C);
        e.setContentDescription(name);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        e.setImeOptions(EditorInfo.IME_ACTION_NEXT | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        e.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int x, int y, int z) {}
            @Override public void onTextChanged(CharSequence s, int x, int y, int z) {}
            @Override public void afterTextChanged(Editable s) { if (!filling) changed(); }
        });
        l.addView(e, new LayoutParams(-1, a.dp(46)));
        return e;
    }

    private void chips(String[] names, java.util.function.IntSupplier chosen, IntConsumer pick) {
        LinearLayout row = new LinearLayout(a);
        TextView[] all = new TextView[names.length];
        for (int i = 0; i < names.length; i++) {
            int n = i;
            TextView t = all[i] = a.label(names[i], 14, MainActivity.TEXT);
            t.setGravity(Gravity.CENTER);
            t.setPadding(a.dp(14), 0, a.dp(14), 0);
            t.setOnClickListener(v -> pick.accept(n));
            t.setBackground(a.box(MainActivity.FIELD, 20));
            LayoutParams p = new LayoutParams(-2, a.dp(42));
            p.rightMargin = a.dp(8);
            row.addView(t, p);
        }
        if (chosen != null) redraw.add(() -> {
            for (int i = 0; i < all.length; i++) {
                boolean on = chosen.getAsInt() == i;
                all[i].setBackground(a.box(on ? MainActivity.ACCENT : MainActivity.FIELD, 20));
                all[i].setTextColor(on ? 0xFF2B1206 : MainActivity.TEXT);
                all[i].setSelected(on);
            }
        });
        HorizontalScrollView h = new HorizontalScrollView(a);
        h.setHorizontalScrollBarEnabled(false);
        h.addView(row);
        LayoutParams p = new LayoutParams(-1, -2);
        p.topMargin = a.dp(4);
        l.addView(h, p);
    }

    private void changed() {
        if (preview == null) return; // still being built
        search.words = words.getText().toString();
        search.exact = exact.getText().toString();
        search.any = any.getText().toString();
        search.without = without.getText().toString();
        search.site = site.getText().toString();
        search.notSite = notSite.getText().toString();
        search.title = title.getText().toString();
        search.address = address.getText().toString();
        preview.setText(search.query());
        dates.setText(!search.when.equals("range") ? "" : search.from.isEmpty() || search.to.isEmpty() ? "Tap to choose the dates" : search.from + " to " + search.to);
        dates.setVisibility(search.when.equals("range") ? View.VISIBLE : View.GONE);
        for (Runnable r : redraw) r.run();
    }

    private void pick() {
        LocalDate now = LocalDate.now(), from = search.from.isEmpty() ? now.minusYears(1) : LocalDate.parse(search.from), to = search.to.isEmpty() ? now : LocalDate.parse(search.to);
        day("From", from, f -> day("To", to, t -> {
            search.from = f.toString();
            search.to = t.toString();
            changed();
        }));
    }

    private void day(String name, LocalDate start, Consumer<LocalDate> done) {
        DatePickerDialog d = new DatePickerDialog(a, (v, y, m, n) -> done.accept(LocalDate.of(y, m + 1, n)), start.getYear(), start.getMonthValue() - 1, start.getDayOfMonth());
        d.setMessage(name);
        d.show();
    }

    private void set(EditText e, String s) { e.setText(s); }

    /** Fills in the parts a ready-made search needs, leaving the words already typed. */
    private void preset(int n) {
        boolean google = search.google;
        String kept = n == 5 ? "" : words.getText().toString();
        filling = true;
        search = new Search();
        search.google = google;
        for (EditText e : new EditText[]{exact, any, without, site, notSite, title, address}) set(e, "");
        set(words, kept);
        switch (n) {
            case 0: search.type = "pdf"; set(any, "manual, user guide, instructions"); break;
            case 1: set(site, "reddit.com"); break;
            case 2: set(any, "forum, thread, discussion"); break;
            case 3: set(site, "gov.au"); search.australia = true; break;
            case 4: set(any, "news"); search.when = "w"; search.australia = true; break;
        }
        filling = false;
        changed();
        words.requestFocus();
        words.setSelection(words.length());
    }

    private void go() {
        String q = preview.getText().toString().trim();
        if (q.isEmpty()) a.toast("Fill in something to search for");
        else open.accept(search.url(q));
    }

    /** Starts from words typed in the address bar. */
    void begin(String typed) {
        if (!typed.isEmpty()) set(words, typed);
        words.requestFocus();
    }
}
