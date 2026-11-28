package com.sonpro.app;

import android.Manifest;
import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.widget.Toast;

import java.util.ArrayList;

/** Invisible screen opened from "Partager" (or the picker); hands the videos to the service. */
public class ShareActivity extends Activity {
    private ArrayList<Uri> uris = new ArrayList<>();

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Intent in = getIntent();
        if (Intent.ACTION_SEND.equals(in.getAction())) {
            Uri u = in.getParcelableExtra(Intent.EXTRA_STREAM, Uri.class);
            if (u != null) uris.add(u);
        } else if (Intent.ACTION_SEND_MULTIPLE.equals(in.getAction())) {
            ArrayList<Uri> l = in.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri.class);
            if (l != null) uris.addAll(l);
        } else if (in.getData() != null) uris.add(in.getData());
        if (in.getClipData() != null && uris.isEmpty())
            for (int i = 0; i < in.getClipData().getItemCount(); i++) uris.add(in.getClipData().getItemAt(i).getUri());
        if (uris.isEmpty()) { finish(); return; }
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        else go();
    }

    @Override public void onRequestPermissionsResult(int c, String[] p, int[] r) { go(); }

    private void go() {
        ClipData cd = ClipData.newRawUri("video", uris.get(0));
        for (int i = 1; i < uris.size(); i++) cd.addItem(new ClipData.Item(uris.get(i)));
        String[] names = new String[uris.size()];
        for (int i = 0; i < names.length; i++) names[i] = name(uris.get(i));
        Intent s = new Intent(this, ProcessService.class).setAction(ProcessService.ACTION_ADD)
                .putExtra(ProcessService.EXTRA_NAMES, names).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        s.setClipData(cd);
        startForegroundService(s);
        Toast.makeText(this, uris.size() > 1 ? "Son Pro : " + uris.size() + " vidéos en cours…" : "Son Pro : amélioration du son en cours… (suivi dans la notification)", Toast.LENGTH_SHORT).show();
        finish();
    }

    private String name(Uri u) {
        try (android.database.Cursor c = getContentResolver().query(u, new String[]{android.provider.OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst() && c.getString(0) != null) return c.getString(0);
        } catch (Exception ignored) { }
        return "Vidéo";
    }
}
