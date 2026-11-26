package org.folioscan.mobile;

/** Per-page Magic Pro operations. Keep these bits aligned with the native renderer. */
final class MagicProOptions {
  static final int FLATTEN = 1;
  static final int FILL = 2;
  static final int FINGERS = 4;
  static final int DEFAULT = FLATTEN | FILL | FINGERS;

  private MagicProOptions() {}

  static int set(int options, int bit, boolean enabled) {
    return enabled ? options | bit : options & ~bit;
  }

  static boolean has(int options, int bit) { return (options & bit) != 0; }

  static boolean flattenGeometry(int filter, boolean curvedCrop, int options) {
    return filter == 3 ? has(options, FLATTEN) : curvedCrop;
  }

  static boolean fillMargins(int filter, int options) {
    return filter != 3 || has(options, FILL);
  }
}
