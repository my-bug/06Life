/* SPDX-License-Identifier: Apache-2.0 */
package com.sixcast.receiver.core;

/** Optional car integration boundary. Providers depend on the selected car and settings.
 * Callbacks run on the control reader; providers must dispatch work without blocking it.
 * An unavailable sensor provider must return the zero-count list, never placeholder values.
 */
public interface VehicleExtensions {
    VehicleExtensions NONE = new VehicleExtensions() {};
    default byte[] supportedSensors(Proto.Message request) {
        return new Proto.Builder().number(1,0).build();
    }
    default void sensorControl(boolean start,Proto.Message request) {}
    default void navigation(int message,Proto.Message info) {}
    default void telephony(int message,Proto.Message info) {}
    default void phoneDisplay(Proto.Message info) {}
}
