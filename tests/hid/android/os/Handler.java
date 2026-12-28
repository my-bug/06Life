/* SPDX-License-Identifier: Apache-2.0 */
package android.os;
import java.util.ArrayList;
import java.util.List;
/** Deterministic main queue, including timers; never sleeps or opens device connections. */
public final class Handler {
    private static final class Task {
        final Runnable runnable; final long at;
        Task(Runnable runnable, long at) { this.runnable = runnable; this.at = at; }
    }
    private static final List<Task> tasks = new ArrayList<>();
    private static long now;
    public Handler(Looper looper) {}
    public boolean post(Runnable task) { return postDelayed(task, 0); }
    public boolean postDelayed(Runnable task, long delay) { tasks.add(new Task(task, now + delay)); return true; }
    public void removeCallbacks(Runnable task) { tasks.removeIf(t -> t.runnable == task); }
    public static void reset() { tasks.clear(); now = 0; }
    public static long clockNow() { return now; }
    public static int pending() { return tasks.size(); }
    public static void runReady() { advance(0); }
    public static void advance(long delay) {
        long until = now + delay;
        int count = 0;
        while (true) {
            Task next = null;
            for (Task task : tasks) if (task.at <= until && (next == null || task.at < next.at)) next = task;
            if (next == null) break;
            if (++count > 1000) throw new AssertionError("Unbounded callback loop");
            tasks.remove(next); now = next.at; next.runnable.run();
        }
        now = until;
    }
}
