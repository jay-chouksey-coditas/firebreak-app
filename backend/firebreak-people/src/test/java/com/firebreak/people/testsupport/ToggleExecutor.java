package com.firebreak.people.testsupport;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;

/** Runs tasks inline, or holds them while paused so a test can act between "triggered" and "dispatched". */
public class ToggleExecutor implements Executor {

    public volatile boolean paused;
    private final List<Runnable> held = new ArrayList<>();

    @Override
    public synchronized void execute(Runnable task) {
        if (paused) {
            held.add(task);
        } else {
            task.run();
        }
    }

    public int held() {
        synchronized (this) {
            return held.size();
        }
    }

    public void resume() {
        List<Runnable> run;
        synchronized (this) {
            paused = false;
            run = new ArrayList<>(held);
            held.clear();
        }
        run.forEach(Runnable::run);
    }
}
