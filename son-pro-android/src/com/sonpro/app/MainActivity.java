package com.sonpro.app;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Shown when opening the app icon: short how-to + a button to pick videos directly. */
public class MainActivity extends Activity {
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        int p = (int) (28 * getResources().getDisplayMetrics().density);
        l.setPadding(p, p, p, p);
        l.setBackgroundColor(Color.rgb(16, 18, 23));
        TextView t = new TextView(this);
        t.setText("Son Pro");
        t.setTextSize(34); t.setTypeface(Typeface.DEFAULT_BOLD); t.setTextColor(Color.WHITE);
        TextView d = new TextView(this);
        d.setText("Dans ta Galerie, ouvre une vidéo → Partager → Son Pro.\n\nLe son est nettoyé automatiquement (bruit, vent, brouhaha) directement sur ton téléphone, sans Internet. Une nouvelle vidéo apparaît dans ta Galerie, album « Son Pro ». L'originale n'est pas modifiée et l'image garde sa qualité d'origine.\n");
        d.setTextSize(17); d.setTextColor(Color.rgb(200, 205, 215)); d.setLineSpacing(0, 1.2f);
        Button pick = new Button(this);
        pick.setText("Choisir des vidéos");
        pick.setOnClickListener(new android.view.View.OnClickListener() { @Override public void onClick(android.view.View v) { startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("video/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true), 7); } });
        l.addView(t); l.addView(d); l.addView(pick);
        setContentView(l);
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        if (req != 7 || res != RESULT_OK || data == null) return;
        Intent s = new Intent(this, ShareActivity.class).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        if (data.getClipData() != null) s.setClipData(data.getClipData());
        else s.setData(data.getData());
        startActivity(s);
    }
}
