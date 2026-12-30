package io.github.artcraftandroid.pdfcraft.scanner;

import android.content.Context;
import io.github.artcraftandroid.pdfcraft.R;
import io.github.artcraftandroid.pdfcraft.StringsKt;
import io.github.artcraftandroid.pdfcraft.engine.StorageFullKt;
import java.io.IOException;

/** A failure whose message is already written for the person, in the app's language. */
final class ScanNotice extends IOException {
  ScanNotice(String message) {
    super(message);
  }

  ScanNotice(String message, Throwable cause) {
    super(message, cause);
  }

  /**
   * What an error box says. The scanner's own checks and Android word their failures in English for
   * the log, so outside English a sentence in the app's language comes first and the reason follows
   * it. A failure with no reason never shows its class name.
   */
  static String wordsOf(Context context, Throwable e) {
    return words(e, StringsKt.appLanguage().equals("en"), StorageFullKt.isStorageFull(e)
        ? context.getString(R.string.error_storage_full)
        : null, context.getString(R.string.files_error_generic));
  }

  static String words(Throwable e, boolean english, String storageFull, String generic) {
    String reason = e.getMessage();
    if (e instanceof ScanNotice) return reason;
    if (storageFull != null) return storageFull;
    if (reason == null || reason.trim().isEmpty()) return generic;
    return english ? reason : generic + "\n" + reason;
  }
}
