package com.gillcentre;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.provider.Settings;

final class Permissions {
    static void ask(Activity a, Channel c) {
        // Android only offers precise location together with approximate.
        a.requestPermissions(c.permission.equals(Manifest.permission.ACCESS_FINE_LOCATION)
                ? new String[]{c.permission, Manifest.permission.ACCESS_COARSE_LOCATION} : new String[]{c.permission}, 1);
    }

    /** Restarts whatever was waiting for this answer. */
    static void answered(Activity a, String[] names, int[] results) {
        if (names.length == 0) return;
        for (Channel c : Hub.get(a).channels) if (names[0].equals(c.permission) && c.enabled) Hub.get(a).set(c, true);
        if (results[0] == PackageManager.PERMISSION_GRANTED || a.shouldShowRequestPermissionRationale(names[0])) return;
        new AlertDialog.Builder(a).setMessage("Android won't ask again for this one. You can allow it in the app's settings, under Permissions.")
                .setPositiveButton("Open settings", (d, w) -> a.startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", a.getPackageName(), null))))
                .setNegativeButton("Not now", null).show();
    }
}
