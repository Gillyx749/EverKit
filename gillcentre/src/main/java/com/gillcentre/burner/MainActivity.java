package com.gillcentre.burner;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.net.http.SslError;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.text.InputType;
import android.text.TextUtils;
import android.text.format.Formatter;
import android.util.Base64;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputMethodManager;
import android.webkit.CookieManager;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.ServiceWorkerClient;
import android.webkit.ServiceWorkerController;
import android.webkit.SslErrorHandler;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import com.gillcentre.R;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class MainActivity extends Activity {
    static volatile boolean visible;

    static final int BG = 0xFF17191C, FIELD = 0xFF272A2F, TEXT = 0xFFF1EFEC, MUTED = 0xFFA5A6AA, ACCENT = 0xFFFF7A3D, GOOD = 0xFF7BD88F;
    private static final int PICK_FILE = 1;
    private static final int BLOB_CHUNK = 1024 * 1024; // multiple of 4, so each piece is valid base64

    private static final class Tab {
        WebView web;
        String title = "New tab";
        boolean desktop;
        int progress = 100;
        String heldUrl;   // while paused for the VPN: what to open afterwards
        Bundle heldState; // or the page and history to bring back; kept in memory only
        volatile String site; // host of the page being shown, read from background threads
        final AtomicInteger blocked = new AtomicInteger();
    }

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final List<Tab> tabs = new ArrayList<>();
    private Tab current;

    private FrameLayout root, pages;
    private LinearLayout findBar;
    private View startPage;
    private EditText address, findText;
    private TextView tabCount, adCount, vpnState;
    private View shield, vpnScreen;
    private SearchForm form;
    private ConnectivityManager network;
    private ImageButton back, forward, downloads;
    private ProgressBar progress;
    private View fullscreen;
    private WebChromeClient.CustomViewCallback fullscreenDone;
    private ValueCallback<Uri[]> filePicker;
    private String mobileAgent, desktopAgent;

    // ---- Lifecycle ----

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(null); // never restore anything from an earlier session
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE);
        Matcher m = Pattern.compile("Chrome/(\\d+)").matcher(WebSettings.getDefaultUserAgent(this));
        String chrome = " AppleWebKit/537.36 (KHTML, like Gecko) Chrome/" + (m.find() ? m.group(1) : "120") + ".0.0.0 ";
        // Generic strings, so sites are not told the phone model.
        mobileAgent = "Mozilla/5.0 (Linux; Android 10; K)" + chrome + "Mobile Safari/537.36";
        desktopAgent = "Mozilla/5.0 (X11; Linux x86_64)" + chrome + "Safari/537.36";
        buildUi();
        watchVpn();
        blockAdsInServiceWorkers();
        // After Android closes Burner to free memory, it starts it again with the old link. Don't go back there.
        boolean again = saved != null || (getIntent().getFlags() & Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0;
        newTab(again ? null : webAddress(getIntent()));
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        String url = webAddress(intent);
        if (url != null) newTab(url);
    }

    private static String webAddress(Intent i) {
        if (i == null || !Intent.ACTION_VIEW.equals(i.getAction()) || i.getData() == null) return null;
        return isWeb(i.getData()) ? i.getData().toString() : null;
    }

    @Override protected void onStart() {
        super.onStart();
        visible = true;
        Wiper.cancelBackgroundWipe(this);
        if (current != null) current.web.onResume();
        ui.post(ticker);
    }

    @Override protected void onStop() {
        visible = false;
        ui.removeCallbacks(ticker);
        if (current != null) current.web.onPause();
        if (!isFinishing()) Wiper.scheduleBackgroundWipe(this);
        super.onStop();
    }

    @Override protected void onSaveInstanceState(Bundle out) { /* save nothing */ }

    @Override protected void onDestroy() {
        ui.removeCallbacksAndMessages(null);
        network.unregisterNetworkCallback(vpnWatcher);
        super.onDestroy();
        if (isFinishing()) Wiper.burn(getApplicationContext());
    }

    private void burn(boolean alwaysAsk) {
        int files = Downloads.unsaved();
        if (files == 0 && !alwaysAsk) {
            finishAndRemoveTask();
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("Erase everything and close?")
                .setMessage(files == 0 ? "Tabs, history, logins and site data will be gone."
                        : files + (files == 1 ? " download has" : " downloads have") + " not been kept and will be erased too.")
                .setPositiveButton("Erase and close", (d, w) -> finishAndRemoveTask())
                .setNegativeButton("Cancel", null)
                .show();
    }

    @Override public void onBackPressed() {
        if (fullscreen != null) leaveFullscreen();
        else if (form != null) closeForm();
        else if (findBar.getVisibility() == View.VISIBLE) closeFind();
        else if (current.web.canGoBack()) current.web.goBack();
        else if (tabs.size() > 1) closeTab(current);
        else burn(true);
    }

    // ---- Layout ----

    int dp(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    ImageButton button(int icon, String label, Runnable action) {
        ImageButton b = new ImageButton(this);
        b.setImageResource(icon);
        b.setImageTintList(ColorStateList.valueOf(TEXT));
        android.util.TypedValue v = new android.util.TypedValue();
        getTheme().resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, v, true);
        b.setBackgroundResource(v.resourceId);
        b.setContentDescription(label);
        b.setTooltipText(label);
        b.setOnClickListener(x -> action.run());
        return b;
    }

    GradientDrawable box(int color, int radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radius));
        return g;
    }

    EditText field(String hint) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setSingleLine();
        e.setTextSize(16);
        e.setTextColor(TEXT);
        e.setHintTextColor(MUTED);
        e.setBackground(box(FIELD, 22));
        e.setPadding(dp(16), 0, dp(16), 0);
        e.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        return e;
    }

    private void buildUi() {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackgroundColor(BG);
        page.setFocusableInTouchMode(true); // takes the cursor when a page closes, so the address bar does not

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(dp(8), dp(6), dp(4), dp(6));
        address = field("Search or type a website");
        address.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        address.setImeOptions(EditorInfo.IME_ACTION_GO | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        address.setSelectAllOnFocus(true);
        address.setOnFocusChangeListener((v, focused) -> {
            if (focused) { // show the full address for editing
                String url = current == null ? null : current.web.getUrl();
                address.setText(url == null || url.equals("about:blank") ? "" : url);
                address.selectAll();
            } else refresh();
        });
        address.setOnEditorActionListener((v, id, e) -> {
            if (e != null && e.getAction() != android.view.KeyEvent.ACTION_DOWN) return true;
            go(address.getText().toString());
            return true;
        });
        top.addView(address, new LinearLayout.LayoutParams(0, dp(44), 1));
        top.addView(buildShield(), new LinearLayout.LayoutParams(-2, dp(48)));
        ImageButton burn = button(R.drawable.gc_burn, "Erase everything and close", () -> burn(false));
        burn.setImageTintList(ColorStateList.valueOf(ACCENT));
        top.addView(burn, new LinearLayout.LayoutParams(dp(48), dp(48)));
        page.addView(top);

        findBar = new LinearLayout(this);
        findBar.setGravity(Gravity.CENTER_VERTICAL);
        findBar.setPadding(dp(8), 0, dp(4), dp(6));
        findText = field("Find in page");
        findText.setImeOptions(EditorInfo.IME_ACTION_SEARCH | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        findText.setOnEditorActionListener((v, id, e) -> {
            current.web.findAllAsync(findText.getText().toString());
            hideKeyboard();
            return true;
        });
        findBar.addView(findText, new LinearLayout.LayoutParams(0, dp(44), 1));
        findBar.addView(button(R.drawable.gc_up, "Previous match", () -> current.web.findNext(false)), new LinearLayout.LayoutParams(dp(48), dp(48)));
        findBar.addView(button(R.drawable.gc_down, "Next match", () -> current.web.findNext(true)), new LinearLayout.LayoutParams(dp(48), dp(48)));
        findBar.addView(button(R.drawable.gc_close, "Close find", this::closeFind), new LinearLayout.LayoutParams(dp(48), dp(48)));
        findBar.setVisibility(View.GONE);
        page.addView(findBar);

        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setProgressTintList(ColorStateList.valueOf(ACCENT));
        page.addView(progress, new LinearLayout.LayoutParams(-1, dp(3)));

        pages = new FrameLayout(this);
        startPage = buildStartPage();
        pages.addView(startPage);
        vpnScreen = buildVpnScreen();
        pages.addView(vpnScreen);
        page.addView(pages, new LinearLayout.LayoutParams(-1, 0, 1));

        LinearLayout bottom = new LinearLayout(this);
        bottom.setGravity(Gravity.CENTER_VERTICAL);
        back = button(R.drawable.gc_back, "Back", () -> current.web.goBack());
        forward = button(R.drawable.gc_ahead, "Forward", () -> current.web.goForward());
        downloads = button(R.drawable.gc_download, "Downloads", this::showDownloads);
        tabCount = new TextView(this);
        tabCount.setTextColor(TEXT);
        tabCount.setTextSize(13);
        tabCount.setGravity(Gravity.CENTER);
        GradientDrawable outline = box(Color.TRANSPARENT, 6);
        outline.setStroke(dp(2), TEXT);
        tabCount.setBackground(outline);
        FrameLayout tabButton = new FrameLayout(this);
        tabButton.addView(tabCount, new FrameLayout.LayoutParams(dp(26), dp(24), Gravity.CENTER));
        tabButton.setOnClickListener(v -> showTabs());
        ImageButton[] menu = new ImageButton[1];
        menu[0] = button(R.drawable.gc_menu, "Menu", () -> showMenu(menu[0]));
        for (View v : new View[]{back, forward, button(R.drawable.gc_add, "New tab", () -> newTab(null)), tabButton, downloads, menu[0]})
            bottom.addView(v, new LinearLayout.LayoutParams(0, dp(52), 1));
        page.addView(bottom);

        root = new FrameLayout(this);
        root.addView(page);
        setContentView(root);
    }

    private View buildStartPage() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setPadding(dp(32), dp(16), dp(32), dp(16));
        box.setBackgroundColor(BG);
        ImageView flame = new ImageView(this);
        flame.setImageResource(R.drawable.gc_burn);
        flame.setImageTintList(ColorStateList.valueOf(ACCENT));
        box.addView(flame, new LinearLayout.LayoutParams(dp(64), dp(64)));
        TextView t = label("Nothing here is remembered", 20, TEXT);
        t.setPadding(0, dp(16), 0, dp(8));
        t.setGravity(Gravity.CENTER);
        box.addView(t);
        TextView s = label("History, logins, site data and downloads are erased when you close the private browser. Tap Keep on a download to save it to your phone.\n\nKnown ads and trackers are blocked. Without a VPN, websites and your internet provider can still see your connection.", 14, MUTED);
        s.setGravity(Gravity.CENTER);
        s.setMaxWidth(dp(420));
        box.addView(s);
        TextView detailed = label("Detailed search", 16, TEXT);
        detailed.setGravity(Gravity.CENTER);
        detailed.setPadding(dp(24), 0, dp(24), 0);
        detailed.setBackground(box(FIELD, 24));
        detailed.setOnClickListener(v -> openForm());
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, dp(48));
        p.topMargin = dp(24);
        box.addView(detailed, p);
        return box;
    }

    TextView label(String text, int size, int color) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(size);
        t.setTextColor(color);
        return t;
    }

    void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }

    private void hideKeyboard() {
        ((InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(root.getWindowToken(), 0);
    }

    /** Redraws the bars from the state of the current tab. */
    private void refresh() {
        if (current == null) return;
        String url = current.web.getUrl();
        boolean blank = url == null || url.equals("about:blank");
        boolean loading = current.progress < 100;
        startPage.setVisibility(blank && !loading && !Guard.offline() ? View.VISIBLE : View.GONE);
        if (!startPageHidden()) startPage.bringToFront();
        vpnScreen.setVisibility(Guard.offline() ? View.VISIBLE : View.GONE);
        if (Guard.offline()) vpnScreen.bringToFront();
        refreshShield();
        if (address.hasFocus()) {
            // leave what the user is typing alone
        } else if (blank) {
            address.setText("");
        } else {
            Uri u = Uri.parse(url);
            String host = u.getHost() == null ? url : u.getHost();
            address.setText("http".equals(u.getScheme()) ? "Not secure: " + host : host);
        }
        progress.setProgress(current.progress);
        progress.setVisibility(loading ? View.VISIBLE : View.INVISIBLE);
        enable(back, current.web.canGoBack());
        enable(forward, current.web.canGoForward());
        tabCount.setText(String.valueOf(tabs.size()));
        ((View) tabCount.getParent()).setContentDescription(tabs.size() + " tabs open");
    }

    private boolean startPageHidden() { return startPage.getVisibility() != View.VISIBLE; }

    private void enable(View v, boolean on) {
        v.setEnabled(on);
        v.setAlpha(on ? 1f : 0.35f);
    }

    /** Colours the download button and keeps the screen on while a file is arriving. */
    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            boolean busy = Downloads.busy();
            refreshShield();
            downloads.setImageTintList(ColorStateList.valueOf(busy || Downloads.unsaved() > 0 ? ACCENT : TEXT));
            if (busy) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            ui.postDelayed(this, 1000);
        }
    };

    // ---- Ad blocking and VPN ----

    private View buildShield() {
        LinearLayout chip = new LinearLayout(this);
        chip.setGravity(Gravity.CENTER_VERTICAL);
        chip.setPadding(dp(10), 0, dp(4), 0);
        ImageView icon = new ImageView(this);
        icon.setImageResource(R.drawable.gc_shield);
        icon.setImageTintList(ColorStateList.valueOf(TEXT));
        chip.addView(icon, new LinearLayout.LayoutParams(dp(20), dp(20)));
        LinearLayout words = new LinearLayout(this);
        words.setOrientation(LinearLayout.VERTICAL);
        words.setPadding(dp(6), 0, 0, 0);
        adCount = label("0", 13, TEXT);
        vpnState = label("No VPN", 11, MUTED);
        words.addView(adCount);
        words.addView(vpnState);
        chip.addView(words);
        chip.setOnClickListener(v -> showShield());
        shield = chip;
        return chip;
    }

    private String shownShield;

    private void refreshShield() {
        if (current == null) return;
        int n = current.blocked.get();
        boolean off = Guard.adsAllowed(current.site);
        String now = n + "," + off + "," + Guard.vpnOn;
        if (now.equals(shownShield)) return; // stay quiet for screen readers unless something changed
        shownShield = now;
        adCount.setText(off ? "Off" : n > 999 ? "999+" : String.valueOf(n));
        vpnState.setText(Guard.vpnOn ? "VPN on" : "No VPN");
        vpnState.setTextColor(Guard.vpnOn ? GOOD : MUTED);
        shield.setContentDescription("Protection: " + n + " ads and trackers blocked, " + (Guard.vpnOn ? "VPN on" : "no VPN"));
    }

    private void showShield() {
        String site = current.site;
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(24), dp(12), dp(24), 0);
        box.addView(label(current.blocked.get() + " ads and trackers blocked on this page", 16, TEXT));
        if (site != null) {
            Switch ads = toggle("Block ads on " + site, !Guard.adsAllowed(site));
            ads.setOnCheckedChangeListener((b, on) -> {
                Guard.setAdsAllowed(site, !on);
                current.web.reload();
            });
            box.addView(ads);
        }
        TextView vpn = label(Guard.vpnOn ? "A VPN is connected" : "No VPN is connected", 16, Guard.vpnOn ? GOOD : TEXT);
        vpn.setPadding(0, dp(16), 0, 0);
        box.addView(vpn);
        Switch only = toggle("Only browse with VPN", Guard.vpnOnly);
        only.setOnCheckedChangeListener((b, on) -> { Guard.vpnOnly = on; applyVpn(); });
        box.addView(only);
        box.addView(label("These switches reset when you close the private browser.", 13, MUTED));
        ScrollView scroll = new ScrollView(this);
        scroll.addView(box);
        new AlertDialog.Builder(this).setTitle("Protection").setView(scroll).setPositiveButton("Done", null).show();
    }

    private Switch toggle(String text, boolean on) {
        Switch s = new Switch(this);
        s.setText(text);
        s.setTextSize(15);
        s.setTextColor(TEXT);
        s.setMinHeight(dp(48));
        s.setChecked(on);
        return s;
    }

    private View buildVpnScreen() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setPadding(dp(32), dp(16), dp(32), dp(16));
        box.setBackgroundColor(BG);
        box.setClickable(true); // keep taps from reaching the page underneath
        TextView t = label("Paused: no VPN", 20, TEXT);
        t.setGravity(Gravity.CENTER);
        box.addView(t);
        TextView s = label("Turn on your VPN app and pages will load again.", 14, MUTED);
        s.setGravity(Gravity.CENTER);
        s.setPadding(0, dp(8), 0, dp(8));
        box.addView(s);
        TextView off = label("Browse without VPN", 15, ACCENT);
        off.setGravity(Gravity.CENTER);
        off.setMinHeight(dp(48));
        off.setOnClickListener(v -> { Guard.vpnOnly = false; applyVpn(); });
        box.addView(off);
        box.setVisibility(View.GONE);
        return box;
    }

    private Network defaultNetwork;
    private boolean wasOffline;

    private final ConnectivityManager.NetworkCallback vpnWatcher = new ConnectivityManager.NetworkCallback() {
        @Override public void onCapabilitiesChanged(Network n, NetworkCapabilities c) {
            defaultNetwork = n;
            setVpn(c.hasTransport(NetworkCapabilities.TRANSPORT_VPN));
        }
        @Override public void onLost(Network n) { setVpn(false); }
        private void setVpn(boolean on) {
            if (Guard.vpnOn == on) return;
            Guard.vpnOn = on;
            applyVpn();
        }
    };

    private void watchVpn() {
        network = getSystemService(ConnectivityManager.class);
        NetworkCapabilities now = network.getNetworkCapabilities(network.getActiveNetwork());
        Guard.vpnOn = now != null && now.hasTransport(NetworkCapabilities.TRANSPORT_VPN);
        defaultNetwork = network.getActiveNetwork();
        wasOffline = Guard.offline();
        network.registerDefaultNetworkCallback(vpnWatcher, ui);
    }

    private void applyVpn() {
        boolean offline = Guard.offline();
        if (!Guard.vpnOnly) network.bindProcessToNetwork(null);
        // Tie connections to the VPN itself, so they fail rather than fall back if it drops.
        else if (Guard.vpnOn) network.bindProcessToNetwork(defaultNetwork);
        ServiceWorkerController.getInstance().getServiceWorkerWebSettings().setBlockNetworkLoads(offline);
        if (offline != wasOffline) for (Tab t : tabs) {
            if (offline) shutDown(t); else wakeUp(t);
        }
        wasOffline = offline;
        refresh();
    }

    /** Blocking loads is not enough: an open page can still make live connections. So end the page itself. */
    private void shutDown(Tab t) {
        if (t == current) leaveFullscreen();
        t.heldState = new Bundle();
        if (t.web.saveState(t.heldState) == null) t.heldState = null;
        pages.removeView(t.web);
        t.web.destroy();
        t.web = createWebView(t);
        t.web.setVisibility(t == current ? View.VISIBLE : View.GONE);
        t.progress = 100;
        pages.addView(t.web, new FrameLayout.LayoutParams(-1, -1));
    }

    private void wakeUp(Tab t) {
        t.web.getSettings().setBlockNetworkLoads(false);
        if (t.heldState != null) t.web.restoreState(t.heldState);
        if (t.heldUrl != null) load(t, t.heldUrl);
        t.heldState = null;
        t.heldUrl = null;
    }

    private void load(Tab t, String url) {
        if (Guard.offline()) {
            t.heldUrl = url;
            return;
        }
        t.progress = 5;
        t.web.loadUrl(url);
    }

    /** Background scripts load things outside any tab, so they need the same check. */
    private void blockAdsInServiceWorkers() {
        ServiceWorkerController c = ServiceWorkerController.getInstance();
        c.getServiceWorkerWebSettings().setBlockNetworkLoads(Guard.offline());
        c.setServiceWorkerClient(new ServiceWorkerClient() {
            @Override public WebResourceResponse shouldInterceptRequest(WebResourceRequest r) {
                String from = r.getRequestHeaders().get("Referer");
                return Guard.isAd(getApplicationContext(), from == null ? null : Uri.parse(from).getHost(), r) ? Guard.refusal() : null;
            }
        });
    }

    // ---- Navigation ----

    private static boolean isWeb(Uri u) {
        return u != null && ("http".equalsIgnoreCase(u.getScheme()) || "https".equalsIgnoreCase(u.getScheme()));
    }

    static String toUrl(String typed) {
        String s = typed.trim();
        if (s.matches("(?i)https?://\\S+")) return s;
        if (s.matches("(?i)(localhost|10(\\.\\d{1,3}){3}|192\\.168(\\.\\d{1,3}){2}|172\\.(1[6-9]|2\\d|3[01])(\\.\\d{1,3}){2})(:\\d+)?(/\\S*)?")) return "http://" + s;
        if (s.matches("(([\\p{L}\\p{N}_-]+\\.)+\\p{L}[\\p{L}\\p{N}-]+|\\d{1,3}(\\.\\d{1,3}){3})(:\\d+)?([/?#]\\S*)?")) return "https://" + s;
        return "https://duckduckgo.com/?q=" + Uri.encode(s);
    }

    private void go(String typed) {
        if (typed.trim().isEmpty()) return;
        hideKeyboard();
        current.web.requestFocus();
        address.clearFocus();
        load(current, toUrl(typed));
        refresh();
    }

    private void openForm() {
        if (form != null) return;
        String typed = address.hasFocus() ? address.getText().toString().trim() : "";
        address.clearFocus();
        form = new SearchForm(this, this::closeForm, url -> {
            closeForm();
            if (current.web.getUrl() == null || current.web.getUrl().equals("about:blank")) load(current, url); else newTab(url);
            refresh();
        });
        root.addView(form, new FrameLayout.LayoutParams(-1, -1));
        form.begin(typed.matches("(?i)https?://.*") ? "" : typed);
    }

    private void closeForm() {
        hideKeyboard();
        root.removeView(form);
        form = null;
    }

    /** Links that belong to other apps: only simple ones, and only after asking. */
    private void openOutside(Uri u) {
        String scheme = String.valueOf(u.getScheme()).toLowerCase();
        if (scheme.equals("intent")) {
            Matcher m = Pattern.compile("S\\.browser_fallback_url=([^;]+)").matcher(u.toString());
            Uri fallback = m.find() ? Uri.parse(Uri.decode(m.group(1))) : null;
            if (isWeb(fallback)) current.web.loadUrl(fallback.toString());
            else toast("Blocked a link that opens another app");
            return;
        }
        if (!scheme.matches("mailto|tel|sms|geo|market")) {
            toast("Blocked a link that opens another app");
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("Leave the private browser?")
                .setMessage("This link opens another app, which may remember it.\n\n" + u)
                .setPositiveButton("Open", (d, w) -> {
                    try { startActivity(new Intent(Intent.ACTION_VIEW, u)); }
                    catch (ActivityNotFoundException e) { toast("No app can open this"); }
                })
                .setNegativeButton("Cancel", null).show();
    }

    // ---- Tabs ----

    private Tab newTab(String url) {
        Tab t = new Tab();
        t.web = createWebView(t);
        tabs.add(t);
        pages.addView(t.web, new FrameLayout.LayoutParams(-1, -1));
        if (url != null) load(t, url);
        select(t);
        return t;
    }

    private void select(Tab t) {
        closeFind();
        address.clearFocus();
        if (current != null && current != t) current.web.onPause();
        current = t;
        for (Tab x : tabs) x.web.setVisibility(x == t ? View.VISIBLE : View.GONE);
        t.web.onResume();
        refresh();
    }

    private void closeTab(Tab t) {
        int i = tabs.indexOf(t);
        if (i < 0) return;
        tabs.remove(t);
        pages.removeView(t.web);
        if (t == current) {
            current = null;
            if (tabs.isEmpty()) newTab(null);
            else select(tabs.get(Math.max(0, i - 1)));
        }
        t.web.destroy();
        refresh();
    }

    private void showTabs() {
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(8), dp(8), dp(8), 0);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(list);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Tabs").setView(scroll)
                .setPositiveButton("New tab", (d, w) -> newTab(null)).setNegativeButton("Done", null).create();
        for (Tab t : new ArrayList<>(tabs)) {
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            TextView name = label(TextUtils.isEmpty(t.title) ? "New tab" : t.title, 16, t == current ? ACCENT : TEXT);
            name.setSingleLine();
            name.setEllipsize(TextUtils.TruncateAt.END);
            name.setGravity(Gravity.CENTER_VERTICAL);
            name.setPadding(dp(16), 0, dp(8), 0);
            name.setOnClickListener(v -> { select(t); dialog.dismiss(); });
            row.addView(name, new LinearLayout.LayoutParams(0, dp(52), 1));
            row.addView(button(R.drawable.gc_close, "Close tab", () -> {
                list.removeView(row);
                closeTab(t);
                if (list.getChildCount() == 0) dialog.dismiss();
            }), new LinearLayout.LayoutParams(dp(48), dp(48)));
            list.addView(row);
        }
        dialog.show();
    }

    private void showMenu(View anchor) {
        PopupMenu p = new PopupMenu(this, anchor);
        p.getMenu().add(0, 1, 0, current.progress < 100 ? "Stop" : "Reload");
        p.getMenu().add(0, 6, 1, "Detailed search");
        p.getMenu().add(0, 2, 1, "Find in page");
        p.getMenu().add(0, 3, 2, "Desktop site").setCheckable(true).setChecked(current.desktop);
        p.getMenu().add(0, 4, 3, "Copy address");
        p.getMenu().add(0, 5, 4, "Erase everything and close");
        p.getMenu().add(0, 7, 3, "App feedback");
        p.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == 7) { startActivity(new Intent(com.gillcentre.Features.FEEDBACK).setClassName(getPackageName(), "app.everkit.MainActivity").putExtra("place", "Private browser").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return true; }
            switch (item.getItemId()) {
                case 1:
                    if (current.progress < 100) current.web.stopLoading(); else current.web.reload();
                    break;
                case 2:
                    findBar.setVisibility(View.VISIBLE);
                    findText.requestFocus();
                    ((InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE)).showSoftInput(findText, 0);
                    break;
                case 3:
                    current.desktop = !current.desktop;
                    current.web.getSettings().setUserAgentString(current.desktop ? desktopAgent : mobileAgent);
                    current.web.reload();
                    break;
                case 4:
                    if (current.web.getUrl() != null) copy(current.web.getUrl());
                    break;
                case 5:
                    burn(false);
                    break;
                case 6:
                    openForm();
                    break;
            }
            return true;
        });
        p.show();
    }

    private void closeFind() {
        if (findBar.getVisibility() != View.VISIBLE) return;
        findBar.setVisibility(View.GONE);
        findText.setText("");
        if (current != null) current.web.clearMatches();
        hideKeyboard();
    }

    private void copy(String text) {
        ((ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("link", text));
        toast("Copied. Your clipboard is not erased by the private browser.");
    }

    // ---- Web engine ----

    private WebView createWebView(Tab t) {
        WebView w = new WebView(this) {
            @Override public InputConnection onCreateInputConnection(EditorInfo info) {
                InputConnection c = super.onCreateInputConnection(info);
                info.imeOptions |= EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING;
                return c;
            }
        };
        w.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        WebSettings s = w.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setUserAgentString(mobileAgent);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        s.setSupportMultipleWindows(true);
        s.setBlockNetworkLoads(Guard.offline());
        s.setJavaScriptCanOpenWindowsAutomatically(false);
        s.setGeolocationEnabled(false);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        CookieManager.getInstance().setAcceptThirdPartyCookies(w, false);
        w.setWebViewClient(new Pages(t));
        w.setWebChromeClient(new Chrome(t));
        w.setDownloadListener((url, agent, disposition, mime, length) -> askDownload(t, url, disposition, mime, length));
        w.setOnLongClickListener(v -> longPress(t));
        return w;
    }

    private boolean longPress(Tab t) {
        int type = t.web.getHitTestResult().getType();
        if (type != WebView.HitTestResult.SRC_ANCHOR_TYPE && type != WebView.HitTestResult.IMAGE_TYPE
                && type != WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE) return false;
        Message reply = new Handler(Looper.getMainLooper(), msg -> {
            String link = msg.getData().getString("url"), image = msg.getData().getString("src");
            List<String> names = new ArrayList<>();
            List<Runnable> actions = new ArrayList<>();
            if (link != null && isWeb(Uri.parse(link))) {
                names.add("Open in new tab");
                actions.add(() -> newTab(link));
                names.add("Copy link");
                actions.add(() -> copy(link));
                names.add("Download link");
                actions.add(() -> askDownload(t, link, null, null, -1));
            }
            if (image != null && !image.isEmpty()) {
                names.add("Download image");
                actions.add(() -> askDownload(t, image, null, image.startsWith("data:") ? dataMime(image) : null, -1));
            }
            if (!names.isEmpty() && !isFinishing())
                new AlertDialog.Builder(this).setItems(names.toArray(new String[0]), (d, i) -> actions.get(i).run()).show();
            return true;
        }).obtainMessage();
        t.web.requestFocusNodeHref(reply);
        return true;
    }

    private final class Pages extends WebViewClient {
        private final Tab tab;
        Pages(Tab t) { tab = t; }

        @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
            if (isWeb(r.getUrl()) || "about".equals(r.getUrl().getScheme()) || "blob".equals(r.getUrl().getScheme())) return false;
            if (r.isForMainFrame() && r.hasGesture() && tab == current) openOutside(r.getUrl());
            return true;
        }

        @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
            if (r.isForMainFrame()) {
                tab.site = r.getUrl().getHost();
                tab.blocked.set(0);
            }
            if (!Guard.isAd(getApplicationContext(), tab.site, r)) return null;
            tab.blocked.incrementAndGet();
            return Guard.refusal();
        }

        @Override public void onPageStarted(WebView v, String url, Bitmap icon) {
            tab.site = Uri.parse(url).getHost(); // the final address, after any redirects
            update();
        }
        @Override public void onPageFinished(WebView v, String url) { tab.progress = 100; update(); }
        @Override public void doUpdateVisitedHistory(WebView v, String url, boolean reload) { update(); }

        @Override public void onReceivedSslError(WebView v, SslErrorHandler h, SslError e) {
            h.cancel();
            toast("Blocked: " + Uri.parse(e.getUrl()).getHost() + " has an invalid security certificate");
        }

        @Override public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail d) {
            closeTab(tab);
            toast("A tab ran out of memory and was closed");
            return true;
        }

        private void update() { if (tab == current) refresh(); }
    }

    private final class Chrome extends WebChromeClient {
        private final Tab tab;
        Chrome(Tab t) { tab = t; }

        @Override public void onProgressChanged(WebView v, int p) {
            tab.progress = p;
            if (tab == current) refresh();
        }

        @Override public void onReceivedTitle(WebView v, String title) { tab.title = title; }

        @Override public boolean onCreateWindow(WebView v, boolean dialog, boolean gesture, Message result) {
            if (!gesture) return false; // pop-up blocker
            Tab t = newTab(null);
            ((WebView.WebViewTransport) result.obj).setWebView(t.web);
            result.sendToTarget();
            return true;
        }

        @Override public void onCloseWindow(WebView v) { closeTab(tab); }

        @Override public Bitmap getDefaultVideoPoster() { return Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888); }

        @Override public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams params) {
            if (filePicker != null) filePicker.onReceiveValue(null);
            filePicker = cb;
            try {
                Intent i = params.createIntent();
                i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, params.getMode() == FileChooserParams.MODE_OPEN_MULTIPLE);
                startActivityForResult(i, PICK_FILE);
            } catch (ActivityNotFoundException e) {
                filePicker = null;
                return false;
            }
            return true;
        }

        @Override public void onShowCustomView(View view, CustomViewCallback cb) {
            if (fullscreen != null) { cb.onCustomViewHidden(); return; }
            fullscreen = view;
            fullscreenDone = cb;
            view.setBackgroundColor(Color.BLACK);
            root.addView(view, new FrameLayout.LayoutParams(-1, -1));
            root.setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        }

        @Override public void onHideCustomView() { leaveFullscreen(); }
    }

    private void leaveFullscreen() {
        if (fullscreen == null) return;
        root.removeView(fullscreen);
        root.setSystemUiVisibility(0);
        fullscreen = null;
        WebChromeClient.CustomViewCallback cb = fullscreenDone;
        fullscreenDone = null;
        cb.onCustomViewHidden();
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        if (request != PICK_FILE || filePicker == null) return;
        Uri[] picked = WebChromeClient.FileChooserParams.parseResult(result, data);
        if (result == RESULT_OK && data != null && data.getClipData() != null) {
            ClipData clip = data.getClipData();
            picked = new Uri[clip.getItemCount()];
            for (int i = 0; i < picked.length; i++) picked[i] = clip.getItemAt(i).getUri();
        }
        filePicker.onReceiveValue(picked);
        filePicker = null;
    }

    // ---- Downloads ----

    private static String dataMime(String url) {
        String m = url.substring(5).split("[;,]", 2)[0];
        return m.isEmpty() ? "text/plain" : m;
    }

    private void askDownload(Tab t, String url, String disposition, String mime, long length) {
        if (isFinishing()) return;
        String name = Downloads.fileName(url, disposition, mime);
        String size = length > 0 ? " (" + Formatter.formatFileSize(this, length) + ")" : "";
        String page = t.web.getUrl();
        String agent = t.web.getSettings().getUserAgentString();
        new AlertDialog.Builder(this)
                .setTitle("Download this file?")
                .setMessage(name + size + "\n\nIt is erased when you close the private browser, unless you tap Keep.")
                .setPositiveButton("Download", (d, w) -> {
                    boolean blob = url.startsWith("blob:"), data = url.startsWith("data:");
                    if (!blob && !data && !isWeb(Uri.parse(url))) { toast("This kind of link can't be downloaded"); return; }
                    Downloads.Item item = Downloads.add(this, name, mime);
                    if (blob) saveBlob(t, item, url);
                    else if (data) Downloads.saveDataUrl(item, url);
                    else Downloads.fetch(item, url, agent, referer(page, url));
                    showDownloads();
                })
                .setNegativeButton("Cancel", null).show();
    }

    /** Only the site's origin, and never from a secure page to an insecure one. */
    private static String referer(String page, String target) {
        if (page == null) return null;
        Uri p = Uri.parse(page);
        if (!isWeb(p) || ("https".equals(p.getScheme()) && !target.startsWith("https:"))) return null;
        return p.getScheme() + "://" + p.getEncodedAuthority() + "/";
    }

    /** Files a page builds in memory can only be read by the page, so collect them from it in pieces. */
    private void saveBlob(Tab t, Downloads.Item d, String url) {
        String key = "__burner" + d.id;
        t.web.evaluateJavascript("(function(){window." + key + "='';fetch(" + org.json.JSONObject.quote(url)
                + ").then(r=>r.blob()).then(b=>{const f=new FileReader();f.onload=()=>{window." + key
                + "=f.result.slice(f.result.indexOf(',')+1)||'!'};f.onerror=()=>{window." + key + "='!'};f.readAsDataURL(b)})"
                + ".catch(()=>{window." + key + "='!'})})()", null);
        pollBlob(t, d, key, 0);
    }

    private void pollBlob(Tab t, Downloads.Item d, String key, int tries) {
        if (d.cancelled) return;
        if (!tabs.contains(t) || tries > 240) { d.fail("The page went away"); return; }
        t.web.evaluateJavascript("window." + key + "==='!'?-1:(window." + key + "||'').length", v -> {
            long length;
            try { length = Long.parseLong(v); } catch (NumberFormatException e) { d.fail("The page went away"); return; }
            if (length < 0) d.fail("The page blocked this download");
            else if (length == 0) ui.postDelayed(() -> pollBlob(t, d, key, tries + 1), 500);
            else {
                d.total = length / 4 * 3;
                readBlob(t, d, key, 0, length);
            }
        });
    }

    private void readBlob(Tab t, Downloads.Item d, String key, long from, long length) {
        if (d.cancelled) return;
        if (!tabs.contains(t)) { d.fail("The page went away"); return; }
        if (from >= length) {
            t.web.evaluateJavascript("delete window." + key, null);
            d.total = d.done;
            d.state = Downloads.State.DONE;
            return;
        }
        t.web.evaluateJavascript("window." + key + ".slice(" + from + "," + (from + BLOB_CHUNK) + ")", v -> {
            try (OutputStream out = new FileOutputStream(d.file, true)) {
                byte[] bytes = Base64.decode((String) new org.json.JSONTokener(v).nextValue(), Base64.DEFAULT);
                out.write(bytes);
                d.done += bytes.length;
            } catch (Exception e) {
                d.fail("Could not read this file");
                return;
            }
            readBlob(t, d, key, from + BLOB_CHUNK, length);
        });
    }

    private void showDownloads() {
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(24), dp(12), dp(16), 0);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(list);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Downloads").setView(scroll).setPositiveButton("Done", null).create();
        String[] drawn = {null};
        Runnable update = new Runnable() {
            @Override public void run() {
                StringBuilder now = new StringBuilder();
                for (Downloads.Item d : Downloads.items) now.append(d.id).append(d.state).append(d.done).append(d.error).append('|');
                if (!now.toString().equals(drawn[0])) { // redraw only on change, so taps are not lost
                    drawn[0] = now.toString();
                    list.removeAllViews();
                    if (Downloads.items.isEmpty()) list.addView(label("No downloads in this session.", 15, MUTED));
                    for (Downloads.Item d : Downloads.items) list.addView(downloadRow(d));
                }
                ui.postDelayed(this, 700);
            }
        };
        dialog.setOnDismissListener(x -> ui.removeCallbacks(update));
        update.run();
        dialog.show();
    }

    private View downloadRow(Downloads.Item d) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(0, 0, 0, dp(12));
        TextView name = label(d.name, 16, TEXT);
        name.setMaxLines(2);
        name.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        row.addView(name);
        String size = Formatter.formatFileSize(this, d.done), status;
        switch (d.state) {
            case RUNNING: status = size + (d.total > 0 ? " of " + Formatter.formatFileSize(this, d.total) : ""); break;
            case KEEPING: status = "Saving to your phone"; break;
            case KEPT: status = size + ", saved in your phone's Downloads folder"; break;
            case FAILED: status = d.error; break;
            default: status = d.error.isEmpty() ? size + ", will be erased on close" : d.error;
        }
        row.addView(label(status, 13, MUTED));
        LinearLayout actions = new LinearLayout(this);
        if (d.state == Downloads.State.DONE) actions.addView(action("Keep", () -> Downloads.keep(this, d)));
        if (d.finished()) actions.addView(action("Open", () -> open(d)));
        if (d.state != Downloads.State.KEEPING)
            actions.addView(action(d.state == Downloads.State.RUNNING ? "Cancel" : "Remove", () -> Downloads.remove(d)));
        row.addView(actions);
        return row;
    }

    private View action(String text, Runnable run) {
        TextView b = label(text, 15, ACCENT);
        b.setGravity(Gravity.CENTER_VERTICAL);
        b.setPadding(0, 0, dp(28), 0);
        b.setMinHeight(dp(48));
        b.setOnClickListener(v -> run.run());
        return b;
    }

    private void open(Downloads.Item d) {
        Intent i = new Intent(Intent.ACTION_VIEW)
                .setDataAndType(TempFileProvider.uriFor(d), d.mime)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try { startActivity(i); }
        catch (ActivityNotFoundException | SecurityException e) { toast("No app can open this. Tap Keep, then open it from your Files app."); }
    }
}
