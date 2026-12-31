package io.github.artcraftandroid.pdfcraft.scanner;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** The lines the recognizer found on a page, and what is put right in them before they are kept. */
final class OcrLines {
  /** How sure (0 to 100) the recognizer must be of a word that only stands on a picture. */
  private static final double SURE = 60;
  /** How sure it must be of a number read again to try no other spaces. */
  private static final double CERTAIN = 85;
  /** How sure it must be of a number read again to take it. */
  private static final double LEAST = 50;
  /** The most times a page's numbers are read again, a few hundredths of a second each. */
  static final int MOST_READS = 60;
  /** The spaces between digits that a number is tried with again, in heights of a digit. */
  private static final double[] SPACES = {.25, .5, .12, .35, 1};

  static final class Word {
    String text;
    /** Left, top, right, bottom in pixels. */
    int[] box;
    double confidence;

    Word(String text, int[] box, double confidence) {
      this.text = text;
      this.box = box;
      this.confidence = confidence;
    }
  }

  static final class Line {
    String text;
    int[] box;
    double confidence;
    /** Its words in reading order, or null when they don't match its text. */
    List<Word> words;
    /** Whether a paragraph starts with it. */
    boolean newBlock;

    Line(String text, int[] box, double confidence, List<Word> words) {
      this.text = text;
      this.box = box;
      this.confidence = confidence;
      this.words = words;
    }

    /** This line with only [kept] of its words. */
    private Line with(List<Word> kept) {
      Line line = new Line(OcrLines.text(kept), around(kept), confidence, kept);
      line.newBlock = newBlock;
      return line;
    }
  }

  private OcrLines() {}

  /**
   * The [words] of a line that reads [line], or null when they don't match one to one. The
   * recognizer may give a right-to-left word's letters in either order; the line's are always in
   * reading order.
   */
  static List<Word> matched(String line, List<Word> words) {
    String[] tokens = line.trim().split("\\s+");
    if (tokens.length != words.size()) return null;
    for (int i = 0; i < tokens.length; i++) {
      String one = words.get(i).text;
      if (!tokens[i].equals(one) && !tokens[i].equals(new StringBuilder(one).reverse().toString())) return null;
      words.get(i).text = tokens[i];
    }
    return words;
  }

  /**
   * The lines of a page read twice: as it is ([whole]) and without its [pictures] ([clear]). The
   * second finds the text around them; words the first was sure of on a picture (a white title on
   * a dark band, the sign in a photo) are kept too, and crumbs of a picture read as letters are
   * not. Whichever says less in the end is dropped.
   */
  static List<Line> combine(List<Line> whole, List<Line> clear, List<int[]> pictures) {
    List<Line> out = new ArrayList<>();
    for (Line line : clear) {
      if (line.words == null) {
        out.add(line);
        continue;
      }
      List<Word> kept = new ArrayList<>();
      for (Word w : line.words) if (sure(w) || !within(pictures, middleX(w), middleY(w))) kept.add(w);
      if (kept.size() == line.words.size()) out.add(line);
      else if (!kept.isEmpty()) out.add(line.with(kept));
    }
    for (Line line : whole) {
      if (line.words == null) continue;
      List<Word> kept = new ArrayList<>();
      for (Word w : line.words) {
        int x = middleX(w), y = middleY(w);
        if (sure(w) && within(pictures, x, y) && !taken(out, x, y)) kept.add(w);
      }
      if (kept.isEmpty()) continue;
      Line more = line.with(kept);
      int at = 0;
      while (at < out.size() && middle(out.get(at)) <= middle(more)) at++;
      out.add(at, more);
    }
    return said(out) >= .9 * said(whole) ? out : whole;
  }

  private static boolean sure(Word w) {
    return w.confidence >= SURE && letters(w.text) >= 2;
  }

  private static int middleX(Word w) {
    return (w.box[0] + w.box[2]) / 2;
  }

  private static int middleY(Word w) {
    return (w.box[1] + w.box[3]) / 2;
  }

  /** How much was read, by letters the recognizer was sure of. */
  private static double said(List<Line> lines) {
    double sum = 0;
    for (Line line : lines) {
      if (line.words == null) {
        if (line.confidence >= SURE) sum += letters(line.text) * line.confidence;
      } else for (Word w : line.words) if (w.confidence >= SURE) sum += letters(w.text) * w.confidence;
    }
    return sum;
  }

  private static int letters(String text) {
    return (int) text.codePoints().filter(Character::isLetterOrDigit).count();
  }

  private static boolean within(List<int[]> boxes, int x, int y) {
    for (int[] b : boxes) if (x >= b[0] && x < b[2] && y >= b[1] && y < b[3]) return true;
    return false;
  }

  private static boolean taken(List<Line> lines, int x, int y) {
    for (Line line : lines) {
      if (line.words == null) {
        if (within(Collections.singletonList(line.box), x, y)) return true;
      } else for (Word w : line.words) if (within(Collections.singletonList(w.box), x, y)) return true;
    }
    return false;
  }

  private static int middle(Line line) {
    return (line.box[1] + line.box[3]) / 2;
  }

  private static String text(List<Word> words) {
    StringBuilder out = new StringBuilder();
    for (Word w : words) out.append(out.length() == 0 ? "" : " ").append(w.text);
    return out.toString();
  }

  private static int[] around(List<Word> words) {
    int[] box = words.get(0).box.clone();
    for (Word w : words) {
      box[0] = Math.min(box[0], w.box[0]);
      box[1] = Math.min(box[1], w.box[1]);
      box[2] = Math.max(box[2], w.box[2]);
      box[3] = Math.max(box[3], w.box[3]);
    }
    return box;
  }

  /**
   * Puts numbers and dates printed with wide spaces back in one piece. The recognizer takes the
   * pieces for words, and on an Arabic line it gives them from right to left, so the number would
   * be copied back to front.
   */
  static void joinNumbers(List<Line> lines, TextInk ink) {
    for (Line line : lines) {
      if (line.words == null) continue;
      List<Word> out = new ArrayList<>();
      boolean joined = false;
      for (int i = 0; i < line.words.size(); ) {
        int end = i;
        while (end < line.words.size() && numeric(line.words.get(end).text)) end++;
        if (end - i < 2) {
          out.add(line.words.get(i++));
          continue;
        }
        List<Word> pieces = new ArrayList<>(line.words.subList(i, end));
        boolean leftToRight = pieces.get(0).box[0] < pieces.get(pieces.size() - 1).box[0];
        pieces.sort((a, b) -> Integer.compare(a.box[0], b.box[0]));
        List<Word> numbers = new ArrayList<>();
        for (Word piece : pieces) {
          Word last = numbers.isEmpty() ? null : numbers.get(numbers.size() - 1);
          if (last != null && ink.sameNumber(last.box, piece.box)) {
            int[] box = {last.box[0], Math.min(last.box[1], piece.box[1]), Math.max(last.box[2], piece.box[2]), Math.max(last.box[3], piece.box[3])};
            numbers.set(numbers.size() - 1, new Word(last.text + piece.text, box, Math.min(last.confidence, piece.confidence)));
            joined = true;
          } else numbers.add(piece);
        }
        if (!leftToRight) Collections.reverse(numbers);
        out.addAll(numbers);
        i = end;
      }
      if (!joined) continue;
      line.words = out;
      line.text = text(out);
    }
  }

  /** Reads a picture of one line: its words from left to right as one. */
  interface Reader {
    Word read(TextInk.Strip strip) throws Exception;
  }

  /**
   * Reads a number printed with wide spaces again when it has more or fewer signs than there are
   * marks on the page: the recognizer drops or repeats a digit when they stand far apart. The
   * marks alone, brought closer, are read, whole or in halves, until the count is right; otherwise it stays.
   */
  static void checkNumbers(List<Line> lines, TextInk ink, Reader page) throws Exception {
    int[] reads = {0};
    Reader reader = strip -> reads[0]++ < MOST_READS ? page.read(strip) : null;
    for (Line line : lines) {
      if (line.words == null) continue;
      boolean changed = false;
      for (Word w : line.words) {
        if (w.text.length() < 4 || !numeric(w.text)) continue;
        int least = 0, most = ink.width;
        for (Word other : line.words) {
          if (other == w) continue;
          if (middleX(other) < middleX(w)) least = Math.max(least, other.box[2]);
          else most = Math.min(most, other.box[0]);
        }
        List<int[]> figures = ink.figures(w.box, least, most);
        if (figures.size() < 4) continue;
        Word best = null;
        if (figures.size() != w.text.length()) {
          // fewer marks than signs may be two that touch, unless they stand well apart
          if (figures.size() < w.text.length() && 6 * gap(figures) < w.box[3] - w.box[1]) continue;
          best = readFigures(figures, ink, reader);
          if (best == null || best.confidence < LEAST) continue;
          if (parts(best.text) < parts(w.text)) continue;
        }
        String text = zeros(best == null ? w.text : best.text, figures);
        if (text.equals(w.text)) continue;
        w.text = text;
        if (best != null) {
          w.confidence = best.confidence;
          w.box = new int[] {figures.get(0)[0], w.box[1], figures.get(figures.size() - 1)[2], w.box[3]};
        }
        changed = true;
      }
      if (changed) line.text = text(line.words);
    }
  }

  /** The words of a picture of one number as one, or null. The pieces of a number may come from either end. */
  static Word oneNumber(List<Line> lines) {
    List<Word> pieces = new ArrayList<>();
    for (Line line : lines) {
      if (line.words == null) return null;
      pieces.addAll(line.words);
    }
    if (pieces.isEmpty()) return null;
    pieces.sort((a, b) -> Integer.compare(a.box[0], b.box[0]));
    StringBuilder text = new StringBuilder();
    double sure = 100;
    for (Word w : pieces) {
      text.append(w.text);
      sure = Math.min(sure, w.confidence);
    }
    return new Word(text.toString(), around(pieces), sure);
  }

  /** The usual space between [figures]. */
  private static int gap(List<int[]> figures) {
    List<Integer> gaps = new ArrayList<>();
    for (int i = 1; i < figures.size(); i++) gaps.add(figures.get(i)[0] - figures.get(i - 1)[2]);
    java.util.Collections.sort(gaps);
    return gaps.get(gaps.size() / 2);
  }

  /** How many signs part the groups of a number, as in a date. */
  private static long parts(String text) {
    return text.chars().filter(c -> c == '/' || c == ',' || c == '،' || c == '-').count();
  }

  /** The number these [figures] make, when a reading of them has as many signs as there are, or null. */
  private static Word readFigures(List<int[]> figures, TextInk ink, Reader reader) throws Exception {
    int tall = 0;
    for (int[] f : figures) tall = Math.max(tall, f[3] - f[1]);
    Word best = null;
    for (double space : SPACES) {
      Word again = reader.read(ink.strip(figures, (int) Math.round(space * tall)));
      if (again != null && again.text.length() == figures.size() && numeric(again.text)
          && (best == null || again.confidence > best.confidence)) best = again;
      if (best != null && best.confidence >= CERTAIN) break;
    }
    if (best != null || figures.size() < 6) return best;
    // fewer at a time are counted right more often
    int half = figures.size() / 2;
    Word first = readFigures(figures.subList(0, half), ink, reader);
    Word last = first == null ? null : readFigures(figures.subList(half, figures.size()), ink, reader);
    return last == null ? null : new Word(first.text + last.text, first.box, Math.min(first.confidence, last.confidence));
  }

  /** The Arabic zero is a dot: one that stands above the foot of the line is no point or comma. */
  private static String zeros(String text, List<int[]> figures) {
    boolean arabic = text.codePoints().anyMatch(c -> c >= 0x660 && c <= 0x669);
    if (!arabic || (text.indexOf('.') < 0 && text.indexOf(',') < 0)) return text;
    int top = Integer.MAX_VALUE, bottom = 0;
    for (int[] f : figures) {
      top = Math.min(top, f[1]);
      bottom = Math.max(bottom, f[3]);
    }
    StringBuilder out = new StringBuilder(text);
    for (int i = 0; i < text.length(); i++)
      if ((text.charAt(i) == '.' || text.charAt(i) == ',') && bottom - figures.get(i)[3] > (bottom - top) / 6) out.setCharAt(i, '٠');
    return out.toString();
  }

  /** Digits, with the marks a date or an amount has between them. */
  private static boolean numeric(String text) {
    boolean digit = false;
    for (int i = 0; i < text.length(); i++) {
      char c = text.charAt(i);
      if (Character.isDigit(c)) digit = true;
      else if ("/.,\u066B\u066C".indexOf(c) < 0) return false;
    }
    return digit;
  }

  /**
   * Gives each line a height of its own. A speck or a long stroke makes a line's box reach into
   * its neighbours, and text laid out by such boxes is selected and copied letter by letter from
   * two lines at once.
   */
  static void separate(List<Line> lines) {
    for (Line line : lines) {
      if (line.words == null || line.words.isEmpty()) continue;
      List<Integer> tall = new ArrayList<>();
      for (Word w : line.words) for (int i = 0; i < Math.max(1, letters(w.text)); i++) tall.add(w.box[3] - w.box[1]);
      Collections.sort(tall);
      int usual = tall.get(tall.size() / 2);
      int top = Integer.MAX_VALUE, bottom = 0;
      for (Word w : line.words) {
        if (w.box[3] - w.box[1] > 1.5 * usual) continue;
        top = Math.min(top, w.box[1]);
        bottom = Math.max(bottom, w.box[3]);
      }
      line.box = new int[] {line.box[0], Math.max(top, line.box[1]), line.box[2], Math.min(bottom, line.box[3])};
    }
    for (Line line : lines) if (line.words != null) part(line.words, (line.box[3] - line.box[1]) / 4);
    for (int i = 0; i < lines.size(); i++)
      for (int k = 0; k < lines.size(); k++) {
        int[] a = lines.get(i).box, b = lines.get(k).box;
        if (a[1] + a[3] >= b[1] + b[3] || a[0] >= b[2] || b[0] >= a[2]) continue;
        int over = a[3] - b[1];
        // more than that and they stand side by side, or on one another
        if (over <= 0 || over > .6 * Math.min(a[3] - a[1], b[3] - b[1])) continue;
        int cut = b[1] + over / 2;
        a[3] = cut;
        b[1] = cut;
      }
  }

  /**
   * Leaves at least [space] between the words of a line. A slash or the tail of an Arabic letter
   * reaches under its neighbour, and the two words would be copied as one, or mixed.
   */
  private static void part(List<Word> words, int space) {
    int arabic = 0;
    for (Word w : words) arabic += rightToLeft(w.text) ? 1 : leftToRight(w.text) ? -1 : 0;
    for (int i = 1; i < words.size(); i++) {
      Word one = words.get(i - 1), next = words.get(i);
      // which stands on the left: the first in reading order, but not on an Arabic line. A box may
      // be too far off to tell, except where words of the other direction run their own way
      boolean own = arabic > 0
          ? !rightToLeft(one.text) && !rightToLeft(next.text) && (leftToRight(one.text) || leftToRight(next.text))
          : rightToLeft(one.text) || rightToLeft(next.text);
      boolean nextLeft = own ? next.box[0] + next.box[2] < one.box[0] + one.box[2] : arabic > 0;
      int[] a = nextLeft ? next.box : one.box, b = nextLeft ? one.box : next.box;
      int over = a[2] + space - b[0], wideA = a[2] - a[0], wideB = b[2] - b[0];
      if (over <= 0) continue;
      // the longer word gives way, as a whole letter of it may be the other's
      if (wideA >= wideB && over <= wideA * 3 / 4) a[2] -= over;
      else if (over <= wideB * 3 / 4) b[0] += over;
      else {
        int middle = (Math.max(a[0], b[0]) + Math.min(a[2], b[2])) / 2;
        a[2] = Math.max(a[0] + 1, Math.min(a[2], middle));
        b[0] = Math.min(b[2] - 1, Math.max(b[0], middle));
      }
    }
  }

  private static boolean rightToLeft(String text) {
    return text.codePoints().anyMatch(c -> {
      byte way = Character.getDirectionality(c);
      return way == Character.DIRECTIONALITY_RIGHT_TO_LEFT || way == Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC;
    });
  }

  /** Latin letters or a number: words that run from left to right even on an Arabic line. */
  private static boolean leftToRight(String text) {
    return !rightToLeft(text) && text.codePoints().anyMatch(Character::isLetterOrDigit);
  }
}
