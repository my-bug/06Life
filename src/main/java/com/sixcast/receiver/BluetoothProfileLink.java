/* SPDX-License-Identifier: Apache-2.0 */
package com.sixcast.receiver;

interface BluetoothProfileLink {
    interface Listener {
        void status(String message);
        void ended(String reason);
    }
    void start();
    void close();
}
