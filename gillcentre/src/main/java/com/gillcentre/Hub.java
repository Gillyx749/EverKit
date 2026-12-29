package com.gillcentre;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.location.GnssStatus;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.net.wifi.WifiManager;
import android.os.BatteryManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.util.Log;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Collects every reading, shared by all screens and the recorder. It runs only while something is using it,
 * and restarts any source that goes quiet.
 */
final class Hub {
    static final String[] POINTS = {"N", "NE", "E", "SE", "S", "SW", "W", "NW"};
    private static final int HRM_INFRARED = 65571; // Samsung's raw signal from the heart-rate light
    private static final long MS = 1_000_000L;
    private static Hub hub;

    private interface Convert {
        /** Returns the channel's values, or null to skip this event. */
        double[] from(SensorEvent e);
    }

    /** Somewhere readings come from. Started, stopped and checked only on the hub's thread. */
    private abstract static class Source {
        final Channel channel;
        long startedAt;
        boolean running;

        Source(Channel c) {
            channel = c;
        }

        /** Returns false, having set the state, if it can't start. */
        abstract boolean start();

        abstract void stop();

        void poll() {
        }
    }

    final List<Channel> channels = new ArrayList<>();
    private final Map<String, Source> sources = new HashMap<>();
    private final Context context;
    private final SensorManager sensors;
    private final Handler worker;
    private int users; // on the hub's thread
    private final Runnable shutdown = this::stopAll, watch = this::watch;

    static synchronized Hub get(Context c) {
        if (hub == null) hub = new Hub(c.getApplicationContext());
        return hub;
    }

    private Hub(Context c) {
        context = c;
        sensors = c.getSystemService(SensorManager.class);
        HandlerThread thread = new HandlerThread("sensors");
        thread.start();
        worker = new Handler(thread.getLooper());
        build();
    }

    // ---- The dashboard's readings

    private void build() {
        Channel c = xyz("acceleration", "Motion", "Acceleration", "m/s²", 0xFF4ADE80, "Includes gravity, so it reads about 9.8 at rest.");
        c.minimumRange = 2;
        sensor(c, Sensor.TYPE_ACCELEROMETER, Hub::total);
        c = xyz("rotation", "Motion", "Rotation", "°/s", 0xFF34D399, "How fast the phone is turning.");
        c.minimumRange = 20;
        sensor(c, Sensor.TYPE_GYROSCOPE, e -> {
            double[] v = total(e);
            for (int i = 0; i < 4; i++) v[i] = Math.toDegrees(v[i]);
            return v;
        });

        double[] still = {Double.NaN};
        c = new Channel("vibration", "Motion", "Vibration", "m/s²", 0xFFA3E635, 20 * MS, 1, "Acceleration with gravity taken away. Lay the phone flat to pick up footsteps or machines.", "Vibration");
        c.decimals = 2;
        c.minimumRange = 0.2;
        sensor(c, Sensor.TYPE_ACCELEROMETER, e -> {
            double size = total(e)[3];
            still[0] = Double.isNaN(still[0]) ? size : still[0] + (size - still[0]) * 0.02;
            return new double[]{Math.abs(size - still[0])};
        });
        c = new Channel("steps", "Motion", "Steps", "", 0xFF86EFAC, 500 * MS, 1, "Counted by the phone since it was last restarted.", "Steps");
        c.decimals = 0;
        c.minimumRange = 10;
        c.permission = Manifest.permission.ACTIVITY_RECOGNITION;
        sensor(c, Sensor.TYPE_STEP_COUNTER, e -> new double[]{e.values[0]});

        c = new Channel("compass", "Direction", "Compass", "°", 0xFF60A5FA, 20 * MS, 1, "Magnetic north. Keep it away from metal and magnets. If it's off, move the phone in a figure of eight.", "Heading");
        c.decimals = 0;
        c.minimumRange = 20;
        c.wraps = true;
        c.format = v -> String.format(Locale.US, "%.0f° %s", Math.floor(v[0] + 0.5) % 360, POINTS[(int) Math.round(v[0] / 45) % 8]);
        sensor(c, Sensor.TYPE_ROTATION_VECTOR, e -> new double[]{(Math.toDegrees(orientation(e)[0]) + 360) % 360});
        c = new Channel("tilt", "Direction", "Tilt", "°", 0xFF38BDF8, 20 * MS, 2, "Forward and sideways lean. Lying flat is zero.", "Forward", "Sideways");
        c.minimumRange = 10;
        c.format = v -> String.format(Locale.US, "%.1f° · %.1f°", v[0] + 0.0, v[1] + 0.0);
        sensor(c, Sensor.TYPE_ROTATION_VECTOR, e -> {
            float[] a = orientation(e);
            return new double[]{-Math.toDegrees(a[1]), Math.toDegrees(a[2])};
        });
        c = xyz("magnetic", "Direction", "Magnetic field", "µT", 0xFFFBBF24, "Earth's field is roughly 25 to 65. Tap Zero, then move the phone near metal or wiring to use it as a detector.");
        c.minimumRange = 10;
        sensor(c, Sensor.TYPE_MAGNETIC_FIELD, Hub::total);

        c = new Channel("pressure", "Surroundings", "Air pressure", "hPa", 0xFFF472B6, 200 * MS, 1, "A steady fall over a few hours often means bad weather is coming.", "Pressure");
        c.decimals = 2;
        c.minimumRange = 0.5;
        sensor(c, Sensor.TYPE_PRESSURE, e -> new double[]{e.values[0]});
        double[] height = {Double.NaN, 0};
        c = new Channel("height", "Surroundings", "Height change", "m", 0xFFE879F9, 200 * MS, 1, "Worked out from air pressure since the dashboard started. Weather makes it drift slowly.", "Height");
        c.minimumRange = 1;
        sensor(c, Sensor.TYPE_PRESSURE, e -> {
            double now = SensorManager.getAltitude(SensorManager.PRESSURE_STANDARD_ATMOSPHERE, e.values[0]);
            if (Double.isNaN(height[0])) height[0] = height[1] = now;
            height[1] += (now - height[1]) * 0.2;
            return new double[]{height[1] - height[0]};
        });
        c = new Channel("light", "Surroundings", "Light", "lux", 0xFFE5E7EB, 200 * MS, 1, "Brightness in front of the screen. A lit room is around 100 to 500, daylight is over 10,000.", "Light");
        c.decimals = 0;
        c.minimumRange = 20;
        sensor(c, Sensor.TYPE_LIGHT, e -> new double[]{e.values[0]});
        c = new Channel("proximity", "Surroundings", "Proximity", "cm", 0xFF94A3B8, 100 * MS, 1, "Whether something is close to the top of the screen. Most phones only tell near from far.", "Distance");
        c.minimumRange = 5;
        sensor(c, Sensor.TYPE_PROXIMITY, e -> new double[]{e.values[0]});
        c = new Channel("sound", "Surroundings", "Sound level", "dB", 0xFFC084FC, 50 * MS, 1, "A rough guide, not a calibrated meter. Only the loudness is kept, never the sound itself.", "Level");
        c.decimals = 0;
        c.minimumRange = 30;
        c.permission = Manifest.permission.RECORD_AUDIO;
        c.onDemand = true;
        add(new Listener(c));

        if (sensors.getDefaultSensor(HRM_INFRARED) != null) {
            Pulse[] pulse = {new Pulse()};
            c = new Channel("pulse", "On request", "Pulse", "bpm", 0xFFFF4D5E, 10 * MS, 1, "Rest a fingertip gently on the sensor beside the rear cameras and keep still for ten seconds. Not a medical reading.", "Beat", "Pulse");
            c.decimals = 0;
            c.minimumRange = 1;
            c.permission = Manifest.permission.BODY_SENSORS;
            c.onDemand = true;
            c.format = v -> Double.isNaN(v[1]) ? "Hold still…" : String.format(Locale.US, "%.0f bpm", v[1]);
            sensor(c, HRM_INFRARED, e -> pulse[0].add(e.timestamp, e.values[0]));
        }
        c = new Channel("gps", "On request", "GPS speed", "km/h", 0xFF2DD4BF, 500 * MS, 1, "Works best outside, and the first fix can take a few minutes. Recordings include your position while this is on.",
                "Speed", "Altitude (m)", "Accuracy (m)", "Latitude", "Longitude");
        c.minimumRange = 5;
        c.permission = Manifest.permission.ACCESS_FINE_LOCATION;
        c.onDemand = true;
        add(new Gps(c));

        c = new Channel("battery_temperature", "This phone", "Battery heat", "°C", 0xFFFB923C, 900 * MS, 1, "The battery's temperature. Over about 45 is hot.", "Temperature");
        c.minimumRange = 2;
        add(new Polled(c) {
            @Override
            double[] read() {
                Intent battery = context.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
                int t = battery == null ? Integer.MIN_VALUE : battery.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Integer.MIN_VALUE);
                return t == Integer.MIN_VALUE ? null : new double[]{t / 10.0};
            }
        });
        c = new Channel("battery_current", "This phone", "Battery current", "mA", 0xFFFDBA74, 900 * MS, 1, "Above zero is charging, below zero is draining.", "Current");
        c.decimals = 0;
        c.minimumRange = 100;
        BatteryManager battery = context.getSystemService(BatteryManager.class);
        add(new Polled(c) {
            @Override
            double[] read() {
                int now = battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW);
                if (now == Integer.MIN_VALUE) return null;
                // Android asks for microamps, but Samsung phones report milliamps.
                return new double[]{"samsung".equalsIgnoreCase(android.os.Build.MANUFACTURER) && Math.abs(now) < 20000 ? now : now / 1000.0};
            }
        });
        c = new Channel("wifi", "This phone", "Wi-Fi signal", "dBm", 0xFFFCD34D, 900 * MS, 1, "Closer to zero is stronger. About -50 is excellent and -80 is poor. Walk around to find dead spots.", "Signal");
        c.decimals = 0;
        c.minimumRange = 20;
        WifiManager wifi = context.getSystemService(WifiManager.class);
        add(new Polled(c) {
            @Override
            double[] read() {
                int rssi = wifi.getConnectionInfo().getRssi();
                if (rssi > -127 && rssi < 0) return new double[]{rssi};
                channel.note = "Not connected";
                return null;
            }
        });
    }

    private static Channel xyz(String id, String group, String title, String unit, int colour, String help) {
        return new Channel(id, group, title, unit, colour, 20 * MS, 4, help, "Total", "X", "Y", "Z");
    }

    /** Overall size, then the three directions. */
    private static double[] total(SensorEvent e) {
        double x = e.values[0], y = e.values[1], z = e.values[2];
        return new double[]{Math.sqrt(x * x + y * y + z * z), x, y, z};
    }

    private static float[] orientation(SensorEvent e) {
        float[] rotation = new float[9], angles = new float[3];
        SensorManager.getRotationMatrixFromVector(rotation, e.values);
        return SensorManager.getOrientation(rotation, angles);
    }

    private void sensor(Channel c, int type, Convert convert) {
        add(new Hardware(c, sensors.getDefaultSensor(type), convert));
    }

    private void add(Source s) {
        s.channel.enabled = !s.channel.onDemand;
        if (s.channel.onDemand) s.channel.state = Channel.State.OFF;
        channels.add(s.channel);
        sources.put(s.channel.id, s);
    }

    Channel find(String id) {
        for (Channel c : channels) if (c.id.equals(id)) return c;
        Source raw;
        synchronized (this) {
            raw = sources.get(id);
        }
        return raw == null ? null : raw.channel;
    }

    /** Opens one of the phone's sensors directly, with whatever values it gives. */
    synchronized Channel raw(int index) {
        List<Sensor> all = sensors.getSensorList(Sensor.TYPE_ALL);
        if (index < 0 || index >= all.size()) return null;
        String id = "raw" + index;
        Source known = sources.get(id);
        if (known != null) return known.channel;
        Sensor s = all.get(index);
        String[] names = {"Value 1", "Value 2", "Value 3", "Value 4", "Value 5", "Value 6"};
        Channel c = new Channel(id, "", s.getName().trim(), "", 0xFF60A5FA, 20 * MS, 6, "The sensor's own numbers, unlabelled. Some sensors only fill in the first one or two.", names);
        c.decimals = 3;
        c.minimumRange = 0.01;
        c.enabled = false;
        c.state = Channel.State.OFF;
        sources.put(id, new Hardware(c, s, e -> {
            double[] v = new double[6];
            for (int i = 0; i < 6 && i < e.values.length; i++) v[i] = e.values[i];
            return v;
        }));
        return c;
    }

    // ---- Running

    /** Keeps readings coming until release() is called. */
    void acquire() {
        worker.post(() -> {
            worker.removeCallbacks(shutdown);
            if (users++ > 0) return;
            worker.removeCallbacks(watch);
            watch();
        });
    }

    void release() {
        worker.post(() -> {
            if (--users == 0) worker.postDelayed(shutdown, 1500); // screens hand over to each other
        });
    }

    /** Turns one channel on or off, or tries it again after a permission was given. */
    void set(Channel c, boolean on) {
        worker.post(() -> {
            Source s = sources.get(c.id);
            c.enabled = on;
            halt(s);
            if (!on) {
                c.state = Channel.State.OFF;
                return;
            }
            c.clear();
            if (users > 0) begin(s);
        });
    }

    private void stopAll() {
        if (users > 0) return;
        worker.removeCallbacks(watch);
        for (Source s : copy()) halt(s);
    }

    private synchronized List<Source> copy() {
        return new ArrayList<>(sources.values());
    }

    private void begin(Source s) {
        Channel c = s.channel;
        if (c.permission != null && context.checkSelfPermission(c.permission) != PackageManager.PERMISSION_GRANTED) {
            c.state = Channel.State.NO_PERMISSION;
            return;
        }
        c.state = Channel.State.WAITING;
        c.note = "";
        s.startedAt = SystemClock.elapsedRealtimeNanos();
        try {
            s.running = s.start();
        } catch (RuntimeException e) {
            Log.w("EverKit", "Couldn't start " + c.id, e);
            c.state = Channel.State.MISSING;
        }
    }

    private void halt(Source s) {
        if (!s.running) return;
        s.running = false;
        try {
            s.stop();
        } catch (RuntimeException e) {
            Log.w("EverKit", "Couldn't stop " + s.channel.id, e);
        }
    }

    /** Once a second: starts what should be running, and restarts what has gone quiet. */
    private void watch() {
        long now = SystemClock.elapsedRealtimeNanos();
        for (Source s : copy()) {
            Channel c = s.channel;
            if (!c.enabled) continue;
            if (!s.running) {
                if (c.state != Channel.State.MISSING) begin(s);
                if (!s.running) continue;
            }
            try {
                s.poll();
            } catch (RuntimeException e) {
                Log.w("EverKit", "Couldn't read " + c.id, e);
            }
            long limit = Math.max(3 * Channel.SECOND, 5 * c.period), heard = Math.max(s.startedAt, c.latestAt());
            if (c.latestAt() >= s.startedAt && now - c.latestAt() < limit || c.onChange && c.latest() != null) c.state = Channel.State.LIVE;
            else if (!c.onChange && now - heard > limit && !(s instanceof Gps)) {
                halt(s);
                begin(s);
                if (s.running) c.state = c.note.isEmpty() ? Channel.State.STALLED : Channel.State.BLOCKED;
            }
        }
        worker.postDelayed(watch, 1000);
    }

    // ---- Sources

    private final class Hardware extends Source implements SensorEventListener {
        private final Sensor sensor;
        private final Convert convert;

        Hardware(Channel c, Sensor s, Convert convert) {
            super(c);
            sensor = s;
            this.convert = convert;
            if (s == null) {
                c.state = Channel.State.MISSING;
                return;
            }
            c.onChange = s.getReportingMode() != Sensor.REPORTING_MODE_CONTINUOUS;
            c.hardware = String.format(Locale.US, "%s\nMade by %s\nRange up to %.5g, steps of %.3g\nUses %.2f mA", s.getName().trim(), s.getVendor().trim(), s.getMaximumRange(), s.getResolution(), s.getPower());
        }

        @Override
        boolean start() {
            if (sensor != null && sensor.getReportingMode() == Sensor.REPORTING_MODE_ONE_SHOT) {
                channel.state = Channel.State.BLOCKED;
                channel.note = "Trigger only";
                return false;
            }
            if (sensor == null || !sensors.registerListener(this, sensor, (int) (channel.period / 1000), worker)) {
                channel.state = Channel.State.MISSING;
                return false;
            }
            return true;
        }

        @Override
        void stop() {
            sensors.unregisterListener(this);
        }

        @Override
        public void onSensorChanged(SensorEvent e) {
            if (!running) return;
            double[] v = convert.from(e);
            long now = SystemClock.elapsedRealtimeNanos();
            // Some sensors keep a different clock. Use the arrival time when theirs makes no sense.
            boolean sane = e.timestamp <= now && now - e.timestamp < Channel.SECOND;
            if (v != null && channel.push(sane ? e.timestamp : now, v)) channel.state = Channel.State.LIVE;
        }

        @Override
        public void onAccuracyChanged(Sensor s, int accuracy) {
            boolean magnetic = s.getType() == Sensor.TYPE_MAGNETIC_FIELD || s.getType() == Sensor.TYPE_ROTATION_VECTOR;
            channel.note = magnetic && accuracy <= SensorManager.SENSOR_STATUS_ACCURACY_LOW ? "Move the phone in a figure of eight to calibrate" : "";
        }
    }

    /** Something read once a second. */
    private abstract static class Polled extends Source {
        Polled(Channel c) {
            super(c);
        }

        abstract double[] read();

        @Override
        boolean start() {
            poll();
            return true;
        }

        @Override
        void stop() {
        }

        @Override
        void poll() {
            double[] v = read();
            if (v != null && channel.push(SystemClock.elapsedRealtimeNanos(), v)) {
                channel.note = "";
                channel.state = Channel.State.LIVE;
            }
        }
    }

    /** Loudness from the microphone. The sound itself is thrown away straight after measuring. */
    private static final class Listener extends Source {
        private volatile Thread listener;

        Listener(Channel c) {
            super(c);
        }

        @Override
        boolean start() {
            listener = new Thread(this::listen, "sound level");
            listener.start();
            return true;
        }

        @Override
        void stop() {
            listener = null;
        }

        @SuppressLint("MissingPermission")
        private void listen() {
            int rate = 16000, smallest = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            AudioRecord mic = null;
            try {
                mic = new AudioRecord(MediaRecorder.AudioSource.UNPROCESSED, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, Math.max(6400, smallest * 2));
                if (mic.getState() != AudioRecord.STATE_INITIALIZED) return;
                mic.startRecording();
                short[] samples = new short[800];
                while (listener == Thread.currentThread()) {
                    int n = mic.read(samples, 0, samples.length);
                    if (n <= 0) return; // the hub notices the silence and starts again
                    double sum = 0;
                    for (int i = 0; i < n; i++) sum += (double) samples[i] * samples[i];
                    if (sum == 0) continue; // another app has the microphone
                    if (channel.push(SystemClock.elapsedRealtimeNanos(), 20 * Math.log10(Math.sqrt(sum / n) + 1) + 20)) channel.state = Channel.State.LIVE;
                }
            } catch (RuntimeException e) {
                Log.w("EverKit", "Microphone", e);
            } finally {
                if (mic != null) mic.release();
            }
        }
    }

    private final class Gps extends Source implements LocationListener {
        private final LocationManager locations = context.getSystemService(LocationManager.class);
        private final GnssStatus.Callback satellites = new GnssStatus.Callback() {
            @Override
            public void onSatelliteStatusChanged(GnssStatus s) {
                int used = 0;
                for (int i = 0; i < s.getSatelliteCount(); i++) if (s.usedInFix(i)) used++;
                channel.note = s.getSatelliteCount() + " satellites heard, " + used + " in use";
            }
        };

        Gps(Channel c) {
            super(c);
        }

        @Override
        @SuppressLint("MissingPermission")
        boolean start() {
            if (!locations.getAllProviders().contains(LocationManager.GPS_PROVIDER)) {
                channel.state = Channel.State.MISSING;
                return false;
            }
            if (!locations.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                channel.state = Channel.State.BLOCKED;
                channel.note = "Location is off";
                return false; // the hub keeps trying, so it starts once location is on
            }
            locations.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000, 0, this, worker.getLooper());
            locations.registerGnssStatusCallback(satellites, worker);
            return true;
        }

        @Override
        void stop() {
            locations.removeUpdates(this);
            locations.unregisterGnssStatusCallback(satellites);
        }

        @Override
        void poll() {
            if (SystemClock.elapsedRealtimeNanos() - channel.latestAt() > 10 * Channel.SECOND || channel.latest() == null) channel.state = Channel.State.WAITING;
        }

        @Override
        public void onLocationChanged(Location l) {
            if (channel.push(SystemClock.elapsedRealtimeNanos(), l.getSpeed() * 3.6, l.hasAltitude() ? l.getAltitude() : Double.NaN,
                    l.hasAccuracy() ? l.getAccuracy() : Double.NaN, l.getLatitude(), l.getLongitude())) channel.state = Channel.State.LIVE;
        }

        @Override
        public void onProviderDisabled(String provider) {
            halt(this); // the next check says that location is off
        }

        @Override
        public void onProviderEnabled(String provider) {
        }

        @Override
        public void onStatusChanged(String provider, int status, Bundle extras) {
        }
    }
}
