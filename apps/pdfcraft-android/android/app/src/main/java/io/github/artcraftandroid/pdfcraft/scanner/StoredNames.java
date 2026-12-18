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
  /**
   * The link value a PDF made from a draft carries: this prefix, the draft's id and, since
   * 2026.12.17, a dash and this install's tag ({@link #installTag}).
   */
  static final String LINK_PREFIX = "draft-";
  /** This install's tag in the ids' preferences, and whether untagged links may be its own. */
  static final String INSTALL_TAG = "install_tag";
  static final String UNTAGGED_OURS = "untagged_links_ours";
  /** A tag: 16 lower-case hex digits. */
  static final String TAG_PATTERN = "[0-9a-f]{16}";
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
    if (database == null) {
      database = moveOld(context);
      // before the database is first made, so a new install knows untagged links aren't its own
      installTag(context);
    }
    return database;
  }

  /**
   * This install's tag, made once at random. Draft ids start again at 1 after the app's data is
   * cleared or it is installed again, and every phone or tablet counts its own, so a PDF naming
   * only "draft-5" can name an unrelated scan here; the tag in its link says it was saved here.
   * When the tag is made, whether PDFs with no tag (saved before 2026.12.17) can name drafts of
   * this install is kept too: only when this install already had drafts.
   */
  static synchronized String installTag(Context context) {
    SharedPreferences prefs = context.getSharedPreferences(IDS, Context.MODE_PRIVATE);
    String tag = prefs.getString(INSTALL_TAG, null);
    if (tag != null && tag.matches(TAG_PATTERN)) return tag;
    boolean hadDrafts = prefs.getLong(Store.LAST_DOC_ID, 0) > 0
        || context.getDatabasePath(DATABASE).isFile()
        || context.getDatabasePath(OLD_DATABASE).isFile();
    byte[] bytes = new byte[8];
    new java.security.SecureRandom().nextBytes(bytes);
    StringBuilder made = new StringBuilder();
    for (byte b : bytes) made.append(String.format(java.util.Locale.ROOT, "%02x", b & 0xff));
    tag = made.toString();
    prefs.edit().putString(INSTALL_TAG, tag).putBoolean(UNTAGGED_OURS, hadDrafts).commit();
    return tag;
  }

  /** The link value written into a PDF made from draft [id] on this install. */
  static String link(Context context, long id) {
    return LINK_PREFIX + id + "-" + installTag(context);
  }

  /**
   * The draft of this install a PDF's link value names; 0 when it names none, or one saved on
   * another phone or tablet or before this install's data was cleared (its draft with that id, if
   * any, is another scan).
   */
  static long ownDraft(Context context, String value) {
    long id = linkedDraft(value);
    if (id == 0) return 0;
    String tag = linkTag(value);
    if (tag != null) return tag.equals(installTag(context)) ? id : 0;
    installTag(context);
    boolean ours = context.getSharedPreferences(IDS, Context.MODE_PRIVATE).getBoolean(UNTAGGED_OURS, false);
    return ours ? id : 0;
  }

  /** The install tag in a link value; null for an untagged or unreadable one. */
  static String linkTag(String value) {
    if (value == null) return null;
    String v = value.trim();
    int dash = v.lastIndexOf('-');
    if (!v.startsWith(LINK_PREFIX) || dash < LINK_PREFIX.length()) return null;
    String tag = v.substring(dash + 1);
    return tag.matches(TAG_PATTERN) ? tag : null;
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
    if (prefix == null) return 0;
    String number = v.substring(prefix.length());
    if (prefix.equals(LINK_PREFIX) && linkTag(v) != null) number = number.substring(0, number.lastIndexOf('-'));
    if (number.length() > 18) return 0;
    try {
      long id = Long.parseLong(number);
      return id > 0 ? id : 0;
    } catch (NumberFormatException notADraft) {
      return 0;
    }
  }
}
