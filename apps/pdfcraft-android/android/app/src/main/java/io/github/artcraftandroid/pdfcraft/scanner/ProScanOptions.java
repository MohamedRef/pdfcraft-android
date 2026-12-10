package io.github.artcraftandroid.pdfcraft.scanner;

/** Shared page geometry and per-look finger-removal choices, stored in the page recipe. */
final class ProScanOptions {
  static final int FLATTEN = 1;
  static final int FILL = 2;
  static final int FINGERS = 4;
  static final int DEFAULT = FLATTEN | FILL | FINGERS;

  private ProScanOptions() {}

  static int set(int options, int bit, boolean enabled) {
    return enabled ? options | bit : options & ~bit;
  }

  static boolean has(int options, int bit) { return (options & bit) != 0; }

  // Bit 2 is the existing Pro Scan choice. Other looks have opt-in bits above the original three.
  static int fingerBit(int filter) {
    if (filter < 0 || filter >= ScanFilters.NAMES.length) throw new IllegalArgumentException("Unknown filter");
    return filter == 3 ? FINGERS : 1 << (filter + 3);
  }

  static boolean removeFingers(int filter, int options) {
    return has(options, fingerBit(filter));
  }

  static int forFilter(int filter, int options) {
    return options & (FLATTEN | FILL | fingerBit(filter));
  }

  static boolean flattenGeometry(int filter, boolean curvedCrop, int options) {
    return has(options, FLATTEN);
  }

  static boolean fillMargins(int filter, int options) {
    return has(options, FILL);
  }
}
