package com.sonpro.app;

import android.net.Uri;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** One video in the queue. Shared between the service (worker) and the screen. */
final class Job implements Pipeline.Progress {
    enum State { QUEUED, RUNNING, DONE, FAILED, CANCELLED }

    static final List<Job> ALL = new ArrayList<>();
    private static int nextId = 1;

    final int id;
    final Uri src;
    final String name;
    volatile State state = State.QUEUED;
    volatile int percent;
    volatile String step = "En attente…";
    volatile String error;
    volatile Uri out;
    volatile boolean cancel;
    private final StringBuilder log = new StringBuilder();

    Job(Uri src, String name) {
        synchronized (ALL) { id = nextId++; ALL.add(this); }
        this.src = src; this.name = name;
        log("video: " + name + " (" + src + ")");
        log("device: " + android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL + ", Android " + android.os.Build.VERSION.RELEASE);
    }

    static Job find(int id) { synchronized (ALL) { for (Job j : ALL) if (j.id == id) return j; } return null; }

    static List<Job> snapshot() { synchronized (ALL) { return new ArrayList<>(ALL); } }

    static int active() {
        int n = 0;
        synchronized (ALL) { for (Job j : ALL) if (j.state == State.QUEUED || j.state == State.RUNNING) n++; }
        return n;
    }

    static void clearFinished() {
        synchronized (ALL) {
            for (int i = ALL.size() - 1; i >= 0; i--) {
                State s = ALL.get(i).state;
                if (s == State.DONE || s == State.FAILED || s == State.CANCELLED) ALL.remove(i);
            }
        }
    }

    boolean finished() { return state == State.DONE || state == State.FAILED || state == State.CANCELLED; }

    @Override public void update(int p, String s) { percent = p; step = s; }
    @Override public boolean cancelled() { return cancel; }
    @Override public synchronized void log(String line) {
        log.append(new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date())).append("  ").append(line).append('\n');
    }
    synchronized String report() { return "Son Pro 1.4 — rapport\n" + log; }
}
