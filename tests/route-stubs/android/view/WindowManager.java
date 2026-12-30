/* SPDX-License-Identifier: Apache-2.0 */
package android.view;
public interface WindowManager {
    class InvalidDisplayException extends RuntimeException {}
    class BadTokenException extends RuntimeException {}
    class LayoutParams {
        public static final int FLAG_FULLSCREEN=1024,FLAG_HARDWARE_ACCELERATED=16777216;
        public static final int TYPE_PHONE=2002,FLAG_NOT_FOCUSABLE=8,FLAG_NOT_TOUCHABLE=16,MATCH_PARENT=-1;
    }
}
