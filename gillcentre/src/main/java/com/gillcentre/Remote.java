package com.gillcentre;

import android.app.Activity;
import android.Manifest;
import android.annotation.SuppressLint;
import android.bluetooth.*;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONObject;

/**
 * The Bluetooth link shared by the remote screens. The other device sees a keyboard, mouse and gamepad and needs nothing installed.
 * Android only allows this while the app is on screen, so it's let go when the last remote screen closes and picked up again on return.
 */
@SuppressLint("MissingPermission") // every way in checks allowed() first
final class Remote {
    private static Remote it;
    private final Context app;
    private final BluetoothAdapter bluetooth;
    private final Handler main = new Handler(Looper.getMainLooper()), sender;
    private volatile BluetoothHidDevice hid;
    private volatile BluetoothDevice host;
    private boolean registered, asked;
    private int screens;
    String status = "Not connected";

    static Remote get(Context c) { return it == null ? it = new Remote(c.getApplicationContext()) : it; }

    private Remote(Context c) {
        app = c;
        BluetoothManager m = c.getSystemService(BluetoothManager.class);
        bluetooth = m == null ? null : m.getAdapter();
        HandlerThread t = new HandlerThread("remote");
        t.start();
        sender = new Handler(t.getLooper());
    }

    boolean connected() { return host != null; }

    boolean allowed() {
        return Build.VERSION.SDK_INT < 31 || app.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
                && app.checkSelfPermission(Manifest.permission.BLUETOOTH_ADVERTISE) == PackageManager.PERMISSION_GRANTED;
    }

    // ---- Screens coming and going

    void opened() {
        screens++;
        main.removeCallbacks(letGo);
        begin();
    }

    void closed() {
        if (--screens <= 0) main.postDelayed(letGo, 1500); // long enough to move between remote screens
    }

    private final Runnable letGo = this::letGo;
    private void letGo() {
        BluetoothHidDevice h = hid;
        BluetoothDevice d = host;
        host = null;
        hid = null;
        registered = asked = false;
        status = "Not connected";
        if (h == null) return;
        try {
            if (d != null) h.disconnect(d);
            h.unregisterApp();
        } catch (SecurityException e) { /* the permission was taken away while it was open */ }
        bluetooth.closeProfileProxy(BluetoothProfile.HID_DEVICE, h);
    }

    // ---- Connecting

    void begin() {
        if (bluetooth == null) { status = "This phone has no Bluetooth"; return; }
        if (!allowed()) { status = "Tap Connect to allow Bluetooth"; return; }
        if (!bluetooth.isEnabled()) { status = "Bluetooth is off. Tap Connect to turn it on."; return; }
        if (hid != null) { if (!registered) register(); return; }
        if (asked) return;
        status = "Starting…";
        asked = bluetooth.getProfileProxy(app, new BluetoothProfile.ServiceListener() {
            @Override public void onServiceConnected(int profile, BluetoothProfile proxy) {
                if (screens <= 0) { bluetooth.closeProfileProxy(profile, proxy); return; }
                hid = (BluetoothHidDevice) proxy;
                register();
            }
            @Override public void onServiceDisconnected(int profile) {
                hid = null;
                host = null;
                registered = asked = false;
                status = "Bluetooth stopped. Tap Connect.";
            }
        }, BluetoothProfile.HID_DEVICE);
        if (!asked) status = "This phone can't act as a remote";
    }

    private void register() {
        boolean ok = hid.registerApp(new BluetoothHidDeviceAppSdpSettings("EverKit", "Phone remote", "EverKit", (byte) 0xC0, Reports.DESCRIPTOR), null, null, app.getMainExecutor(), new Events());
        if (!ok) status = "Another app is using the phone as a remote. Close it, then tap Connect.";
    }

    private final class Events extends BluetoothHidDevice.Callback {
        @Override public void onAppStatusChanged(BluetoothDevice device, boolean on) {
            registered = on;
            if (!on) { host = null; return; }
            status = "Ready. Tap Connect to choose a device.";
            String last = Store.get(app, "remote").optString("last");
            for (BluetoothDevice d : bluetooth.getBondedDevices()) if (d.getAddress().equals(last)) connect(d);
        }

        @Override public void onConnectionStateChanged(BluetoothDevice device, int state) {
            if (state == BluetoothProfile.STATE_CONNECTED) {
                host = device;
                JSONObject o = Store.get(app, "remote");
                Store.save(app, "remote", Store.put(o, "last", device.getAddress()));
                status = "Connected to " + name(device);
            } else if (state == BluetoothProfile.STATE_DISCONNECTED && (host == null || device.equals(host))) {
                host = null;
                status = "Not connected. Tap Connect.";
            }
        }

        @Override public void onGetReport(BluetoothDevice device, byte type, byte id, int size) {
            if (hid == null) return;
            if (id < 1 || id > 4) hid.reportError(device, BluetoothHidDevice.ERROR_RSP_INVALID_RPT_ID);
            else hid.replyReport(device, type, id, id == Reports.PAD ? Reports.pad(0, 8, 0, 0, 0, 0) : new byte[Reports.size(id)]);
        }
    }

    private static String name(BluetoothDevice d) { return d.getName() == null ? "a device" : d.getName(); }

    private void connect(BluetoothDevice d) {
        if (hid == null) return;
        if (host != null && !host.equals(d)) hid.disconnect(host);
        status = "Connecting to " + name(d) + "…";
        hid.connect(d);
        main.postDelayed(() -> { if (host == null && status.startsWith("Connecting")) status = "Couldn't reach " + name(d) + ". Is it on? If so, remove this phone from its Bluetooth list and pair again."; }, 15000);
    }

    /** Headphones and speakers can't be controlled, so they're left out of the list. */
    private static boolean useful(BluetoothDevice d) {
        BluetoothClass k = d.getBluetoothClass();
        if (k == null) return true;
        switch (k.getDeviceClass()) {
            case BluetoothClass.Device.AUDIO_VIDEO_HANDSFREE: case BluetoothClass.Device.AUDIO_VIDEO_HEADPHONES: case BluetoothClass.Device.AUDIO_VIDEO_WEARABLE_HEADSET:
            case BluetoothClass.Device.AUDIO_VIDEO_LOUDSPEAKER: case BluetoothClass.Device.AUDIO_VIDEO_PORTABLE_AUDIO: case BluetoothClass.Device.AUDIO_VIDEO_CAR_AUDIO:
            case BluetoothClass.Device.AUDIO_VIDEO_HIFI_AUDIO: case BluetoothClass.Device.AUDIO_VIDEO_MICROPHONE: return false;
        }
        return k.getMajorDeviceClass() != BluetoothClass.Device.Major.WEARABLE && k.getMajorDeviceClass() != BluetoothClass.Device.Major.PERIPHERAL;
    }

    /** Asks which device to control, first sorting out whatever stands in the way. */
    void choose(Activity a) {
        if (bluetooth == null) return;
        if (!allowed()) {
            a.requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_ADVERTISE}, 1);
            return;
        }
        if (!bluetooth.isEnabled()) { a.startActivityForResult(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE), 1); return; }
        if (hid == null || !registered) { begin(); return; }
        List<BluetoothDevice> all = new ArrayList<>();
        for (BluetoothDevice d : bluetooth.getBondedDevices()) if (useful(d)) all.add(d);
        List<String> names = new ArrayList<>();
        for (BluetoothDevice d : all) names.add(name(d));
        names.add("Pair a new device");
        if (host != null) names.add("Disconnect");
        Ui.menu(a, "Control which device?", names.toArray(new String[0]), i -> {
            if (i < all.size()) connect(all.get(i));
            else if (i > all.size()) { if (host != null) hid.disconnect(host); }
            else {
                a.startActivity(new Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE).putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 120));
                status = "On the other device, add a Bluetooth device and pick \"" + bluetooth.getName() + "\".";
            }
        });
    }

    // ---- Sending

    private void send(int id, byte[] report) {
        BluetoothHidDevice h = hid;
        BluetoothDevice d = host;
        if (h != null && d != null) h.sendReport(d, id, report);
    }

    private void queue(int id, int... values) { sender.post(() -> send(id, Reports.bytes(values))); }
    private void pause() { sender.post(() -> SystemClock.sleep(8)); } // some computers drop keys that arrive together

    /** Holds a key down until let go, so the other device repeats it. */
    void hold(int modifiers, int code) { queue(Reports.KEYBOARD, modifiers, 0, code, 0, 0, 0, 0, 0); pause(); }
    void release() { queue(Reports.KEYBOARD, 0, 0, 0, 0, 0, 0, 0, 0); pause(); }
    void key(int modifiers, int code) { hold(modifiers, code); release(); }

    void holdMedia(int code) { queue(Reports.MEDIA, code & 255, code >> 8); pause(); }
    void releaseMedia() { queue(Reports.MEDIA, 0, 0); pause(); }

    void type(int modifiers, char c) {
        int k = Reports.key(c);
        if (k != 0) key(modifiers | (k >= 256 ? Reports.SHIFT : 0), k & 255);
    }

    private int buttons; // of the mouse
    void mouse(int dx, int dy, int wheel) { queue(Reports.MOUSE, buttons, dx, dy, wheel); }
    void press(int button, boolean down) {
        buttons = down ? buttons | button : buttons & ~button;
        mouse(0, 0, 0);
        pause();
    }

    private volatile byte[] pad = Reports.pad(0, 8, 0, 0, 0, 0);
    private boolean waiting;
    private long changed; // when a button last changed; only used by the sender

    /** Games look at the controller about 60 times a second, so each button change is left in place long enough to be seen. */
    private void settle() {
        long left = changed + 25 - SystemClock.elapsedRealtime();
        if (left > 0) SystemClock.sleep(left);
    }

    /** Button changes are always sent. Stick movements in between are skipped if the link can't keep up. */
    synchronized void pad(byte[] report, boolean button) {
        pad = report;
        if (button) sender.post(() -> {
            settle();
            send(Reports.PAD, report);
            changed = SystemClock.elapsedRealtime();
        });
        else if (!waiting) {
            waiting = true;
            sender.post(() -> {
                settle();
                synchronized (this) { waiting = false; }
                send(Reports.PAD, pad);
                SystemClock.sleep(6);
            });
        }
    }
}
