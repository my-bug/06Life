/* SPDX-License-Identifier: Apache-2.0 */
package com.sixcast.receiver.core;

/** One compound CarLife event carries the positions of both contacts. */
public final class TouchGesture {
    public static final int DOWN = 0, UP = 1, MOVE = 2, CANCEL = 3, POINTER_DOWN = 5, POINTER_UP = 6;
    private static final int SECOND = 1 << 8;
    private static final int UNUSED = -1;

    public interface Sink { void send(Event event); }

    public static final class Event {
        private final int action;
        private final float x, y, secondX, secondY;
        private final boolean hasSecond;

        Event(int action, float x, float y) {
            this(action, x, y, false, 0, 0);
        }

        private Event(int action, float x, float y, boolean hasSecond, float secondX, float secondY) {
            this.action = action;
            this.x = x;
            this.y = y;
            this.hasSecond = hasSecond;
            this.secondX = secondX;
            this.secondY = secondY;
        }

        public int action() { return action; }

        public byte[] encode(int viewWidth, int viewHeight, int videoWidth, int videoHeight) {
            Proto.Builder packet = new Proto.Builder().number(1, action)
                .number(2, TouchMap.coordinate(x, viewWidth, videoWidth))
                .number(3, TouchMap.coordinate(y, viewHeight, videoHeight));
            if (hasSecond) {
                int px = TouchMap.coordinate(secondX, viewWidth, videoWidth);
                int py = TouchMap.coordinate(secondY, viewHeight, videoHeight);
                // Legacy phone implementations reserve (0,0) for missing secondary coordinates.
                if (px == 0 && py == 0) px = 1;
                packet.number(4, px).number(5, py);
            }
            return packet.build();
        }
    }

    private final Contact first = new Contact(), second = new Contact();

    public void event(int action, int index, int[] ids, float[] xs, float[] ys, int size, Sink sink) {
        if (action == CANCEL) { cancel(sink); return; }
        if (size < 1 || index < 0 || index >= size) return;
        int changedId = ids[index];
        if (action == DOWN) {
            cancel(sink);
            first.start(changedId, xs[index], ys[index]);
            sink.send(single(DOWN, first));
            return;
        }
        if (first.id == UNUSED) return;

        boolean moved = false;
        for (int i = 0; i < size; i++) {
            if (ids[i] == first.id) moved |= first.update(xs[i], ys[i]);
            else if (ids[i] == second.id) moved |= second.update(xs[i], ys[i]);
        }
        switch (action) {
            case POINTER_DOWN:
                if (second.id == UNUSED && changedId != first.id) {
                    second.start(changedId, xs[index], ys[index]);
                    sink.send(pair(POINTER_DOWN | SECOND));
                }
                break;
            case MOVE:
                if (moved) sink.send(second.id == UNUSED ? single(MOVE, first) : pair(MOVE));
                break;
            case POINTER_UP:
            case UP:
                lift(changedId, sink);
                if (action == UP) cancel(sink);
                break;
            default:
                break;
        }
    }

    private void lift(int id, Sink sink) {
        if (id == second.id) {
            sink.send(pair(POINTER_UP | SECOND));
            second.id = UNUSED;
        } else if (id == first.id) {
            if (second.id != UNUSED) {
                sink.send(pair(POINTER_UP));
                // Affected clients use ID 1 for the final UP but revert MOVE to ID 0.
                // Finish this gesture before accepting a fresh physical DOWN.
                sink.send(single(UP, second));
            } else {
                sink.send(single(UP, first));
            }
            first.id = second.id = UNUSED;
        }
    }

    public void cancel(Sink sink) {
        if (second.id != UNUSED) sink.send(pair(POINTER_UP | SECOND));
        if (first.id != UNUSED) sink.send(single(CANCEL, first));
        first.id = second.id = UNUSED;
    }

    private static Event single(int action, Contact contact) { return new Event(action, contact.x, contact.y); }

    private Event pair(int action) {
        return new Event(action, first.x, first.y, true, second.x, second.y);
    }

    private static final class Contact {
        int id = UNUSED;
        float x, y;
        void start(int id, float x, float y) { this.id = id; update(x, y); }
        boolean update(float x, float y) {
            boolean moved = this.x != x || this.y != y;
            this.x = x;
            this.y = y;
            return moved;
        }
    }
}
