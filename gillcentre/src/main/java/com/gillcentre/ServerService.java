package com.gillcentre;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.RouteInfo;
import android.net.wifi.WifiManager;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;
import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.security.SecureRandom;
import java.util.Locale;

/**
 * Lets other devices on this Wi-Fi open the phone's media, with the screen off if need be.
 * It's only open on the Wi-Fi it was turned on with. A short dropout is fine, but on any other Wi-Fi it stays shut until it's turned on again there.
 */
public class ServerService extends Service {
    static final int PORT = 8090;
    private static final int ID = 107;
    private static final long DROPOUT = 10 * 60000;
    static volatile boolean started;
    static volatile String address; // where it's open, or null
    static volatile String problem = "";

    private HandlerThread thread;
    private Handler worker; // everything below is only touched on this thread
    private Network network;
    private LinkProperties link;
    private String allowed; // what the chosen Wi-Fi looks like
    private long lostAt, allowUntil;
    private Server server;
    private PowerManager.WakeLock wake;
    private WifiManager.WifiLock wifi;
    private final ConnectivityManager.NetworkCallback watcher = new ConnectivityManager.NetworkCallback() {
        @Override public void onLinkPropertiesChanged(Network n, LinkProperties p) {
            network = n;
            link = p;
            check();
        }
        @Override public void onLost(Network n) {
            if (!n.equals(network)) return;
            network = null;
            link = null;
            lostAt = SystemClock.elapsedRealtime();
            shut("The Wi-Fi dropped out");
        }
    };

    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences("server", MODE_PRIVATE); }

    static synchronized String pin(Context c) {
        String pin = prefs(c).getString("pin", null);
        return pin == null ? newPin(c) : pin;
    }

    /** Also signs out every device that used the old one. */
    static synchronized String newPin(Context c) {
        String pin = String.format(Locale.US, "%06d", new SecureRandom().nextInt(1000000));
        prefs(c).edit().putString("pin", pin).remove("token").commit();
        return pin;
    }

    static void start(Context c) { c.startForegroundService(new Intent(c, ServerService.class)); }
    static void stop(Context c) { c.stopService(new Intent(c, ServerService.class)); }

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public void onCreate() {
        super.onCreate();
        started = true;
        problem = "";
        Alarms.channels(this);
        wake = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "everkit:server");
        wifi = getApplicationContext().getSystemService(WifiManager.class).createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "everkit:server");
        thread = new HandlerThread("server watch");
        thread.start();
        worker = new Handler(thread.getLooper());
        getSystemService(ConnectivityManager.class).registerNetworkCallback(new NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(), watcher, worker);
    }

    @Override public int onStartCommand(Intent i, int flags, int id) {
        startForeground(ID, notification());
        if (i == null || "stop".equals(i.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }
        worker.post(() -> {
            allowUntil = SystemClock.elapsedRealtime() + 5000; // Android may take a moment to report the Wi-Fi
            check();
            if (server == null) worker.postDelayed(() -> { if (server == null && problem.isEmpty()) problem = "This phone isn't on Wi-Fi"; }, 1500);
        });
        return START_NOT_STICKY;
    }

    private Notification notification() {
        PendingIntent stop = PendingIntent.getService(this, 0, new Intent(this, ServerService.class).setAction("stop"), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, Alarms.QUIET).setSmallIcon(R.drawable.gc_video)
                .setContentTitle(address != null ? "Media sharing is on" : "Media sharing is waiting for your Wi-Fi")
                .setContentText(address != null ? "Open " + address + " on another device" : "Nothing is shared right now")
                .setContentIntent(Alarms.open(this, MediaActivity.class, 2)).addAction(new Notification.Action.Builder(null, "Turn off", stop).build()).build();
    }

    private static InetAddress own(LinkProperties p) {
        for (LinkAddress a : p.getLinkAddresses()) if (a.getAddress() instanceof Inet4Address) return a.getAddress();
        return null;
    }

    private static String look(LinkProperties p) {
        StringBuilder s = new StringBuilder(String.valueOf(own(p)));
        for (RouteInfo r : p.getRoutes()) if (r.isDefaultRoute() && r.getGateway() instanceof Inet4Address) s.append(' ').append(r.getGateway());
        for (InetAddress d : p.getDnsServers()) if (d instanceof Inet4Address) s.append(' ').append(d);
        return s.append(' ').append(p.getDomains()).toString();
    }

    private void check() {
        if (link == null || own(link) == null) return;
        String look = look(link);
        long now = SystemClock.elapsedRealtime();
        if (now < allowUntil) {
            allowUntil = 0;
            allowed = look;
            lostAt = 0;
        }
        boolean same = look.equals(allowed) && (lostAt == 0 || now - lostAt < DROPOUT);
        if (!same) {
            shut("The Wi-Fi changed. Turn sharing off and on to use this one.");
            return;
        }
        lostAt = 0;
        if (server != null) return;
        InetAddress me = own(link);
        try {
            server = new Server(this, me, PORT, pin(this));
        } catch (IOException e) {
            Log.e("EverKit", "Couldn't start sharing", e);
            problem = "Something else on this phone is using that address";
            return;
        }
        problem = "";
        address = "http://" + me.getHostAddress() + ":" + PORT;
        wake.acquire();
        wifi.acquire();
        getSystemService(NotificationManager.class).notify(ID, notification());
    }

    private void shut(String why) {
        problem = why;
        if (server == null) return;
        server.close();
        server = null;
        address = null;
        wake.release();
        wifi.release();
        if (started) getSystemService(NotificationManager.class).notify(ID, notification());
    }

    @Override public void onDestroy() {
        started = false;
        getSystemService(ConnectivityManager.class).unregisterNetworkCallback(watcher);
        worker.removeCallbacksAndMessages(null);
        worker.post(() -> {
            shut("");
            thread.quit();
        });
        super.onDestroy();
    }
}
