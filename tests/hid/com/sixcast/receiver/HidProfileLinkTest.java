/* SPDX-License-Identifier: Apache-2.0 */
package com.sixcast.receiver;
import android.bluetooth.*;
import android.content.Context;
import android.os.Handler;
import java.util.*;
import static android.bluetooth.BluetoothProfile.*;

/** Runs the production Android adapter with deterministic API doubles, not a copy of its policy. */
public final class HidProfileLinkTest {
    static int checks, scenarios;
    static void check(boolean condition, String message) {
        checks++; if (!condition) throw new AssertionError(message);
    }
    static final class Events implements BluetoothProfileLink.Listener {
        final List<String> status = new ArrayList<>(), ended = new ArrayList<>();
        public void status(String message) { status.add(message); }
        public void ended(String message) { ended.add(message); }
    }
    static final class Fixture {
        final BluetoothDevice peer = new BluetoothDevice("00:00:00:00:00:01");
        final BluetoothDevice old = new BluetoothDevice("00:00:00:00:00:02");
        final BluetoothAdapter adapter = new BluetoothAdapter();
        final BluetoothHidDevice hid = new BluetoothHidDevice();
        final Events events = new Events();
        final HidProfileLinkApi28 link;
        Fixture() {
            scenarios++; Handler.reset(); BluetoothAdapter.instance = adapter;
            link = new HidProfileLinkApi28(new Context(), peer, events);
        }
        void start() {
            link.start(); adapter.listener.onServiceConnected(19, hid); Handler.runReady();
        }
        void ready(BluetoothDevice plugged) { hid.app(plugged, true); Handler.runReady(); }
        void event(BluetoothDevice device, int state) { hid.event(device, state); Handler.runReady(); }
        void connectsOnce() { check(hid.connects.equals(Arrays.asList(peer)), "Connect exactly once to selected phone"); }
        void noEnd() { check(events.ended.isEmpty(), "Unexpected failure: " + events.ended); }
        void ended(String text) { check(events.ended.size() == 1 && events.ended.get(0).contains(text), "Expected one end: " + text); }
        void close() {
            link.close(); link.close(); Handler.advance(60000);
            check(hid.unregistrations == 1 && adapter.proxyCloses == 1, "Release registration and proxy exactly once");
            check(Handler.pending() == 0, "No timers survive close");
        }
    }
    public static void main(String[] args) {
        staleAssociation(); activeOldHost(); missingCallback(); selectedHost(); rejectedOperations(); cancellation(); reports(); phoneConfirmation();
        System.out.println("PASS " + checks + " assertions in " + scenarios + " HID lifecycle scenarios; production adapter with host API doubles (no Android device).");
    }
    static void staleAssociation() {
        Fixture f = new Fixture(); f.start(); f.ready(f.old);
        f.connectsOnce(); f.noEnd();
        check(f.hid.disconnects.isEmpty(), "A stale virtual cable must not cause a disconnect");
        f.ready(f.old); Handler.advance(2000); f.connectsOnce();
        check(f.events.status.size() == 2, "Repeated callbacks and polls do not spam status");
        f.event(f.peer, STATE_CONNECTED); Handler.advance(60000); f.noEnd();
        check(Handler.pending() == 0, "Connected link stops setup timers");
        f.close(); check(f.hid.disconnects.equals(Arrays.asList(f.peer)), "Close only the owned selected link");
    }
    static void activeOldHost() {
        for (int state : new int[]{STATE_CONNECTED, STATE_CONNECTING, STATE_DISCONNECTING}) {
            Fixture f = new Fixture(); f.hid.states.put(f.old, state); f.start(); f.ready(f.old);
            check(f.hid.connects.isEmpty(), "Wait for old live link before connecting");
            check(f.hid.disconnects.size() == (state == STATE_DISCONNECTING ? 0 : 1), "Release old HID once, or await existing disconnect");
            f.ready(f.old); Handler.advance(1500); f.noEnd();
            check(f.hid.disconnects.size() == (state == STATE_DISCONNECTING ? 0 : 1), "Do not repeat old disconnect");
            f.event(f.old, STATE_DISCONNECTED); f.connectsOnce();
            f.event(f.peer, STATE_CONNECTED); f.noEnd(); f.close();
        }
        Fixture f = new Fixture(); f.hid.states.put(f.old, STATE_CONNECTED); f.start(); f.ready(null);
        check(f.hid.disconnects.equals(Arrays.asList(f.old)), "Find actual live host even when pluggedDevice is null");
        f.event(f.old, STATE_DISCONNECTED); f.connectsOnce(); f.close();
        f = new Fixture(); f.hid.omitActiveList = true; f.hid.states.put(f.old, STATE_CONNECTED); f.start(); f.ready(f.old);
        check(f.hid.disconnects.equals(Arrays.asList(f.old)), "Also inspect the reported virtual-cable host directly"); f.close();
    }
    static void missingCallback() {
        Fixture f = new Fixture(); f.hid.states.put(f.old, STATE_CONNECTED); f.start(); f.ready(f.old);
        f.hid.states.put(f.old, STATE_DISCONNECTED); Handler.advance(500); f.connectsOnce();
        f.hid.states.put(f.peer, STATE_CONNECTED); Handler.advance(500); Handler.advance(40000); f.noEnd(); f.close();
        f = new Fixture(); f.hid.states.put(f.old, STATE_CONNECTED); f.start(); f.ready(f.old);
        Handler.advance(30000); f.ended("旧辅助蓝牙连接尚未结束");
        check(f.hid.connects.isEmpty(), "Never connect selected phone while old disconnect is unresolved");
        check(f.hid.disconnects.equals(Arrays.asList(f.old)), "Timeout does not disconnect an unowned selected phone"); f.close();
    }
    static void selectedHost() {
        Fixture f = new Fixture(); f.hid.states.put(f.peer, STATE_CONNECTED); f.start(); f.ready(f.peer);
        check(f.hid.connects.isEmpty(), "Reuse selected host already connected");
        Handler.advance(40000); f.noEnd(); f.event(f.peer, STATE_DISCONNECTED); f.ended("来源手机已断开"); f.close();
        f = new Fixture(); f.hid.states.put(f.peer, STATE_CONNECTING); f.start(); f.ready(f.peer);
        Handler.advance(500); check(f.hid.connects.isEmpty(), "Do not duplicate in-flight connection");
        f.event(f.peer, STATE_CONNECTED); f.noEnd(); f.close();
        f = new Fixture(); f.hid.states.put(f.peer, STATE_DISCONNECTING); f.start(); f.ready(f.peer);
        check(f.hid.connects.isEmpty(), "Wait for selected phone's old disconnect");
        f.event(f.peer, STATE_DISCONNECTED); f.connectsOnce(); f.close();
        f = new Fixture(); f.start(); f.ready(null); Handler.advance(30000); f.ended("辅助蓝牙连接未完成");
        f.connectsOnce(); f.close();
    }
    static void rejectedOperations() {
        Fixture f = new Fixture(); f.hid.registerAccepted = false; f.start(); f.ended("系统没有接受辅助连接注册");
        check(f.hid.unregistrations == 0 && f.hid.disconnects.isEmpty(), "Failed registration never releases someone else's app");
        check(Handler.pending() == 0 && f.adapter.proxyCloses == 1, "Rejected registration closes proxy and timer");
        f = new Fixture(); f.hid.connectAccepted = false; f.start(); f.ready(null); f.ended("系统未能发起");
        check(f.hid.disconnects.isEmpty(), "Rejected connect is not owned"); f.close();
        f = new Fixture(); f.hid.states.put(f.old, STATE_CONNECTED); f.hid.disconnectAccepted = false; f.start(); f.ready(f.old);
        f.ended("旧辅助蓝牙连接未能释放"); check(f.hid.connects.isEmpty(), "Do not race refused release"); f.close();
        for (int after : new int[]{STATE_DISCONNECTED, STATE_DISCONNECTING}) {
            f = new Fixture(); f.hid.states.put(f.old, STATE_CONNECTED); f.hid.disconnectAccepted = false;
            f.hid.disconnectState = after; f.start(); f.ready(f.old); f.noEnd();
            if (after == STATE_DISCONNECTING) {
                check(f.hid.connects.isEmpty(), "False disconnect can mean already disconnecting"); f.event(f.old, STATE_DISCONNECTED);
            }
            f.connectsOnce(); f.close();
        }
        f = new Fixture(); f.hid.queryError = new SecurityException("permission revoked"); f.start(); f.ready(f.old);
        f.ended("SecurityException"); check(f.hid.connects.isEmpty(), "Permission error stops connection"); f.close();
        f = new Fixture(); f.start(); f.ready(null); f.hid.app(null, false); Handler.runReady();
        f.ended("注册已结束"); f.close();
    }
    static void cancellation() {
        Fixture f = new Fixture(); f.link.start(); f.link.close(); f.adapter.listener.onServiceConnected(19, f.hid); Handler.runReady();
        check(f.hid.registrations == 0 && f.adapter.proxyCloses == 1, "Late proxy cannot register after close");
        check(Handler.pending() == 0, "Cancelled proxy setup has no timeout");
        f = new Fixture(); f.start(); f.close(); f.ready(f.old); f.event(f.peer, STATE_CONNECTED);
        check(f.hid.connects.isEmpty() && f.hid.disconnects.isEmpty(), "Late registration/state callbacks cannot resurrect cancelled link");
        f.noEnd();
        f = new Fixture(); f.hid.states.put(f.old, STATE_CONNECTED); f.start(); f.ready(f.old); f.close();
        f.event(f.old, STATE_DISCONNECTED); Handler.advance(30000);
        check(f.hid.connects.isEmpty(), "Cancelling switch never later connects selected phone");
        f = new Fixture(); f.start(); f.link.start(); f.adapter.listener.onServiceConnected(19, f.hid); Handler.runReady();
        check(f.hid.registrations == 1 && f.adapter.proxyRequests == 1 && f.adapter.proxyCloses == 0, "Duplicate start/proxy event cannot replace active registration");
        f.ready(null); f.connectsOnce(); f.link.onServiceDisconnected(19); Handler.runReady(); f.ended("系统蓝牙服务已断开"); f.close();
        f = new Fixture(); f.start(); f.ready(null); f.close();
        Events secondEvents = new Events();
        HidProfileLinkApi28 second = new HidProfileLinkApi28(new Context(), f.peer, secondEvents);
        BluetoothHidDevice nextHid = new BluetoothHidDevice();
        second.start(); f.adapter.listener.onServiceConnected(19, nextHid); Handler.runReady();
        f.hid.app(f.old, true); f.hid.event(f.peer, STATE_DISCONNECTED);
        nextHid.app(f.old, true); Handler.runReady();
        check(nextHid.connects.equals(Arrays.asList(f.peer)) && secondEvents.ended.isEmpty(), "Previous instance callbacks cannot stop a new connection");
        second.close(); check(Handler.pending() == 0, "Second instance cleans its own timer");
    }
    static void phoneConfirmation() {
        Fixture f = new Fixture(); f.start(); f.ready(f.old); f.event(f.peer, STATE_CONNECTED);
        Handler.advance(1000); f.event(f.peer, STATE_DISCONNECTED); f.noEnd();
        check(f.hid.unregistrations == 0 && f.hid.disconnects.isEmpty(), "Keep SDP registered after immediate remote rejection");
        check(f.events.status.get(f.events.status.size()-1).contains("手机蓝牙设置"), "Explain required phone-side confirmation");
        Handler.advance(60000); f.connectsOnce(); f.noEnd();
        f.event(f.peer, STATE_CONNECTING); f.event(f.peer, STATE_CONNECTED); Handler.advance(120000); f.noEnd();
        check(Handler.pending() == 0, "Phone-initiated success cancels confirmation deadline and poll");
        f.event(f.peer, STATE_DISCONNECTED); f.ended("来源手机已断开"); f.close();
        f = new Fixture(); f.start(); f.ready(null); f.event(f.peer, STATE_CONNECTED);
        f.event(f.peer, STATE_DISCONNECTED); Handler.advance(119999); f.noEnd(); Handler.advance(1);
        f.ended("等待手机确认超时"); f.connectsOnce(); f.close();
        f = new Fixture(); f.start(); f.ready(null); f.event(f.peer, STATE_CONNECTED); f.event(f.peer, STATE_DISCONNECTED);
        f.close(); f.event(f.peer, STATE_CONNECTED); f.noEnd();
        check(Handler.pending() == 0, "Late phone approval after cancellation cannot revive link");
        f = new Fixture(); f.start(); f.ready(null); f.event(f.peer, STATE_CONNECTED); Handler.advance(5001);
        f.event(f.peer, STATE_DISCONNECTED); f.ended("来源手机已断开"); f.close();
        f = new Fixture(); f.start(); f.ready(null); f.event(f.peer, STATE_CONNECTED); f.event(f.peer, STATE_DISCONNECTED);
        f.event(f.peer, STATE_CONNECTED); f.event(f.peer, STATE_DISCONNECTED); f.ended("来源手机已断开");
        f.close(); check(Handler.pending() == 0, "Repeated immediate rejection never opens an endless confirmation loop");
    }
    static void reports() {
        Fixture f = new Fixture(); f.start(); f.ready(f.old); f.event(f.peer, STATE_CONNECTED);
        f.hid.callback.onGetReport(f.old, (byte)1, (byte)1, 1);
        check(f.hid.replies == 0, "No reports sent to unrelated old host");
        f.hid.callback.onGetReport(f.peer, (byte)1, (byte)1, 1);
        check(f.hid.replies == 1 && Arrays.equals(f.hid.lastReport, new byte[]{0}), "Selected phone receives released state only");
        f.hid.callback.onSetReport(f.peer, (byte)2, (byte)0, new byte[]{1});
        check(f.hid.errors == 1, "Unsupported input stays rejected");
        f.hid.callback.onVirtualCableUnplug(f.old); f.noEnd();
        f.hid.callback.onVirtualCableUnplug(f.peer); f.ended("来源手机已结束"); f.close();
    }
}
