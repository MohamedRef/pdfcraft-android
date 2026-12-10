package io.github.artcraftandroid.pdfcraft.scanner;

import android.content.Context;
import android.content.SharedPreferences;
import java.io.File;

/**
 * The names the scanner keeps its drafts under, and the move from the names versions before
 * 2026.12.10 used. The old names appear only here: the drafts' database and the highest draft id
 * are moved once, and a PDF saved before then still names its draft with the old link prefix.
 */
public final class StoredNames {
  static final String DATABASE = "scans.db";
  static final String IDS = "scan_store_ids";
  /** The link value a PDF made from a draft carries: this prefix and the draft's id. */
  static final String LINK_PREFIX = "draft-";
  /** The link prefix of PDFs saved before 2026.12.10. */
  static final String OLD_LINK_PREFIX = "folio-";

  /** The pages' column the look choices were kept in before database version 10. */
  static final String OLD_LOOK_COLUMN = "magic_options";
  /** The cache of rendered pages before 2026.12.10, rebuilt under its new name. */
  static final String OLD_PAGE_CACHE = "magic-pro";
  /** Scan testing's options before 2026.12.10, each with its current key. */
  public static final String[][] OLD_OPTION_KEYS = {
    {"no_watermark", "remove_watermark"},
    {"magic_pro_finish", "pro_scan_finish"},
    {"magic_pro_sharp", "pro_scan_sharp"},
    {"magic_pro_shadow_grey", "pro_scan_shadow_grey"},
  };
  static final String OLD_DATABASE = "folios.db";
  static final String OLD_IDS = "folio_store_ids";
  private static final String[] SIDE_FILES = {"-journal", "-wal", "-shm"};
  private static String database;

  private StoredNames() {}

  /**
   * The drafts' database name, moving an older version's database to it first. Called before
   * any Store opens the database; if a file cannot be moved, the old name is kept and nothing is
   * lost.
   */
  static synchronized String database(Context context) {
    if (database == null) database = moveOld(context);
    return database;
  }

  /** Moves an older version's drafts to the current names; the database name to open. */
  static String moveOld(Context context) {
    moveIds(context);
    File old = context.getDatabasePath(OLD_DATABASE);
    File now = context.getDatabasePath(DATABASE);
    return !old.isFile() || now.exists() || move(old, now) ? DATABASE : OLD_DATABASE;
  }

  /** Moves the database and its side files, side files first; undoes every move if one fails. */
  private static boolean move(File old, File now) {
    java.util.List<File[]> done = new java.util.ArrayList<>();
    String[] suffixes = {SIDE_FILES[0], SIDE_FILES[1], SIDE_FILES[2], ""};
    for (String suffix : suffixes) {
      File from = new File(old.getPath() + suffix), to = new File(now.getPath() + suffix);
      if (!from.exists()) continue;
      if (to.exists() || !from.renameTo(to)) {
        for (int i = done.size() - 1; i >= 0; i--) done.get(i)[1].renameTo(done.get(i)[0]);
        return false;
      }
      done.add(new File[] {from, to});
    }
    return true;
  }

  /** The highest draft id ever used, carried over from the old preferences file. */
  private static void moveIds(Context context) {
    SharedPreferences old = context.getSharedPreferences(OLD_IDS, Context.MODE_PRIVATE);
    if (old.getAll().isEmpty()) return;
    SharedPreferences now = context.getSharedPreferences(IDS, Context.MODE_PRIVATE);
    String key = Store.LAST_DOC_ID;
    long highest = Math.max(old.getLong(key, 0), now.getLong(key, 0));
    if (now.edit().putLong(key, highest).commit()) context.deleteSharedPreferences(OLD_IDS);
  }

  /** The draft id a PDF's link value names, under the current or the old prefix; 0 when none. */
  static long linkedDraft(String value) {
    if (value == null) return 0;
    String v = value.trim();
    String prefix = v.startsWith(LINK_PREFIX) ? LINK_PREFIX : v.startsWith(OLD_LINK_PREFIX) ? OLD_LINK_PREFIX : null;
    if (prefix == null || v.length() > prefix.length() + 18) return 0;
    try {
      long id = Long.parseLong(v.substring(prefix.length()));
      return id > 0 ? id : 0;
    } catch (NumberFormatException notADraft) {
      return 0;
    }
  }
}
