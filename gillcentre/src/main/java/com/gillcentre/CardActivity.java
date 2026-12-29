package com.gillcentre;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import org.json.JSONObject;

/** Details for whoever helps you in an emergency. Kept only on this phone. */
public class CardActivity extends Page {
    private static final String[] KEYS = {"name", "born", "blood", "conditions", "allergies", "medicines", "contact", "phone"},
            NAMES = {"Name", "Date of birth", "Blood type", "Conditions", "Allergies", "Medicines", "Emergency contact", "Their phone number"};

    @Override protected void onCreate(Bundle state) {
        setup("Emergency card");
        super.onCreate(state);
    }

    @Override View show(int tab) {
        LinearLayout l = Ui.column(this);
        JSONObject card = Store.get(this, "card");
        if (card.length() == 0) l.addView(Ui.text(this, "Fill this in so someone helping you can see what matters. It is kept in your vault folder as ordinary text, and the phone must be unlocked to see it.", 15, Ui.DIM));
        for (int i = 0; i < KEYS.length; i++) {
            String v = card.optString(KEYS[i]);
            if (v.isEmpty()) continue;
            LinearLayout c = Ui.card(this);
            c.addView(Ui.text(this, NAMES[i], 13, Ui.DIM));
            c.addView(Ui.bold(this, v, 20, Ui.TEXT));
            l.addView(c, Ui.below(this, 8));
        }
        String phone = card.optString("phone");
        if (!phone.isEmpty()) l.addView(Ui.main(this, "Call " + (card.optString("contact").isEmpty() ? phone : card.optString("contact")), () ->
                startActivity(new Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", phone, null)))), Ui.below(this, 12));
        l.addView(Ui.plain(this, card.length() == 0 ? "Fill it in" : "Edit", () -> {
            EditText[] f = new EditText[KEYS.length];
            for (int i = 0; i < f.length; i++) f[i] = Ui.field(this, NAMES[i], card.optString(KEYS[i]), i == 7 ? android.text.InputType.TYPE_CLASS_PHONE : i > 2 && i < 6 ? Ui.LONG_TEXT : Ui.WORDS);
            Ui.form(this, "Emergency card", "Save", () -> {
                JSONObject now = new JSONObject();
                for (int i = 0; i < f.length; i++) if (!f[i].getText().toString().trim().isEmpty()) Store.put(now, KEYS[i], f[i].getText().toString().trim());
                Store.save(this, "card", now);
                redraw();
            }, f);
        }), Ui.below(this, 12));
        return scroll(l);
    }
}
