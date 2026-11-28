package com.sonpro.app;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;

/** Home screen: how-to, strength setting, and the live queue with cancel / open / report. */
public class MainActivity extends Activity {
    private static final int BG = Color.rgb(16, 18, 23), CARD = Color.rgb(28, 31, 39), FG = Color.WHITE,
            MUTE = Color.rgb(165, 172, 186), ACC = Color.rgb(83, 115, 255), BAD = Color.rgb(255, 110, 110), OK = Color.rgb(80, 210, 140);
    private LinearLayout list;
    private final Handler h = new Handler(Looper.getMainLooper());
    private final Runnable tick = new Runnable() { @Override public void run() { render(); h.postDelayed(this, 700); } };
    private float dp;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        dp = getResources().getDisplayMetrics().density;
        getWindow().setStatusBarColor(BG); getWindow().setNavigationBarColor(BG);
        ScrollView sv = new ScrollView(this); sv.setBackgroundColor(BG); sv.setFitsSystemWindows(true);
        LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL);
        int p = px(20); l.setPadding(p, px(28), p, px(40));
        sv.addView(l);

        TextView t = text("Son Pro", 32, FG); t.setTypeface(Typeface.DEFAULT_BOLD); l.addView(t);
        l.addView(gap(6));
        l.addView(text("Galerie → ouvre une vidéo → Partager → Son Pro.\nLa voix est nettoyée et mise en valeur automatiquement, sur ton téléphone. Une nouvelle vidéo arrive dans l'album « Son Pro » ; l'originale ne change pas.", 15, MUTE));
        l.addView(gap(18));

        l.addView(label("Force du nettoyage"));
        final SharedPreferences sp = getSharedPreferences("sonpro", MODE_PRIVATE);
        RadioGroup rg = new RadioGroup(this); rg.setOrientation(RadioGroup.VERTICAL);
        String[] opts = {"Légère — garde l'ambiance, enlève le gros du bruit", "Normale — voix claire, moins d'écho, fond discret (conseillé)", "Maximale — voix seule, sans écho de pièce, effet studio"};
        for (int i = 0; i < 3; i++) {
            RadioButton r = new RadioButton(this); r.setId(100 + i); r.setText(opts[i]); r.setTextColor(FG); r.setTextSize(15);
            r.setButtonTintList(android.content.res.ColorStateList.valueOf(ACC)); r.setPadding(px(6), px(8), 0, px(8));
            rg.addView(r);
        }
        rg.check(100 + sp.getInt("strength", 1));
        rg.setOnCheckedChangeListener(new RadioGroup.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(RadioGroup g, int id) { sp.edit().putInt("strength", id - 100).apply(); }
        });
        l.addView(rg);
        l.addView(gap(14));

        Button pick = button("Choisir des vidéos", ACC, FG);
        pick.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) {
            startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("video/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true), 7);
        } });
        l.addView(pick);
        l.addView(gap(24));
        l.addView(label("Vidéos"));
        list = new LinearLayout(this); list.setOrientation(LinearLayout.VERTICAL);
        l.addView(list);
        setContentView(sv);
    }

    @Override protected void onResume() { super.onResume(); h.post(tick); }
    @Override protected void onPause() { super.onPause(); h.removeCallbacks(tick); }

    private void render() {
        list.removeAllViews();
        List<Job> jobs = Job.snapshot();
        if (jobs.isEmpty()) { list.addView(text("Aucune vidéo en cours. Partage une vidéo depuis la Galerie pour commencer.", 14, MUTE)); return; }
        boolean anyFinished = false;
        for (int i = jobs.size() - 1; i >= 0; i--) {
            final Job j = jobs.get(i);
            LinearLayout c = new LinearLayout(this); c.setOrientation(LinearLayout.VERTICAL);
            GradientDrawable bg = new GradientDrawable(); bg.setColor(CARD); bg.setCornerRadius(px(14)); c.setBackground(bg);
            c.setPadding(px(16), px(14), px(16), px(14));
            TextView n = text(j.name, 15, FG); n.setTypeface(Typeface.DEFAULT_BOLD); n.setSingleLine(true); n.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
            c.addView(n);
            String st;
            int col = MUTE;
            switch (j.state) {
                case QUEUED: st = "En attente"; break;
                case RUNNING: st = j.step + "  " + j.percent + " %"; break;
                case DONE: st = "Prête ✓ — album Son Pro"; col = OK; break;
                case CANCELLED: st = "Annulée"; break;
                default: st = "Échec : " + j.error; col = BAD;
            }
            c.addView(text(st, 14, col));
            if (j.state == Job.State.RUNNING || j.state == Job.State.QUEUED) {
                ProgressBar pb = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
                pb.setMax(100); pb.setProgress(j.percent); pb.setIndeterminate(j.state == Job.State.QUEUED || j.percent == 0);
                pb.setProgressTintList(android.content.res.ColorStateList.valueOf(ACC));
                c.addView(pb);
            }
            LinearLayout row = new LinearLayout(this); row.setOrientation(LinearLayout.HORIZONTAL);
            if (!j.finished()) row.addView(small("Annuler", new View.OnClickListener() { @Override public void onClick(View v) {
                startService(new Intent(MainActivity.this, ProcessService.class).setAction(ProcessService.ACTION_CANCEL).putExtra(ProcessService.EXTRA_JOB, j.id));
            } }));
            if (j.state == Job.State.DONE && j.out != null) row.addView(small("Ouvrir", new View.OnClickListener() { @Override public void onClick(View v) {
                try { startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(j.out, "video/mp4").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)); }
                catch (Exception e) { Toast.makeText(MainActivity.this, "Ouvre-la depuis la Galerie, album Son Pro.", Toast.LENGTH_LONG).show(); }
            } }));
            if (j.finished()) row.addView(small("Copier le rapport", new View.OnClickListener() { @Override public void onClick(View v) {
                getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("Son Pro", j.report()));
                Toast.makeText(MainActivity.this, "Rapport copié. Colle-le dans ta conversation avec Claude.", Toast.LENGTH_LONG).show();
            } }));
            if (j.finished()) anyFinished = true;
            if (row.getChildCount() > 0) { c.addView(gap(6)); c.addView(row); }
            list.addView(c);
            list.addView(gap(10));
        }
        if (Job.active() > 1) list.addView(small("Tout annuler", new View.OnClickListener() { @Override public void onClick(View v) {
            startService(new Intent(MainActivity.this, ProcessService.class).setAction(ProcessService.ACTION_CANCEL));
        } }));
        if (anyFinished) list.addView(small("Effacer la liste des terminées", new View.OnClickListener() { @Override public void onClick(View v) { Job.clearFinished(); render(); } }));
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        if (req != 7 || res != RESULT_OK || data == null) return;
        Intent s = new Intent(this, ShareActivity.class).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        if (data.getClipData() != null) s.setClipData(data.getClipData()); else s.setData(data.getData());
        startActivity(s);
    }

    private int px(int v) { return (int) (v * dp + 0.5f); }
    private View gap(int v) { View g = new View(this); g.setLayoutParams(new LinearLayout.LayoutParams(1, px(v))); return g; }
    private TextView text(String s, int size, int color) { TextView t = new TextView(this); t.setText(s); t.setTextSize(size); t.setTextColor(color); t.setLineSpacing(0, 1.2f); return t; }
    private TextView label(String s) { TextView t = text(s.toUpperCase(), 12, MUTE); t.setLetterSpacing(0.08f); t.setPadding(0, 0, 0, px(6)); return t; }
    private Button button(String s, int bg, int fg) {
        Button b = new Button(this); b.setText(s); b.setTextColor(fg); b.setAllCaps(false); b.setTextSize(16);
        GradientDrawable d = new GradientDrawable(); d.setColor(bg); d.setCornerRadius(px(12)); b.setBackground(d);
        b.setPadding(px(16), px(14), px(16), px(14));
        return b;
    }
    private Button small(String s, View.OnClickListener l) {
        Button b = new Button(this, null, android.R.attr.borderlessButtonStyle); b.setText(s); b.setTextColor(ACC); b.setAllCaps(false); b.setTextSize(14);
        b.setOnClickListener(l); return b;
    }
}
