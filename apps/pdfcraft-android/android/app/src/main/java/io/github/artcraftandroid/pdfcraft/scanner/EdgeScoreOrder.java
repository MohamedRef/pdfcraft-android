package io.github.artcraftandroid.pdfcraft.scanner;

import java.util.Arrays;

/** Reproduces the pinned native index order when several detected candidates score equally. */
final class EdgeScoreOrder {
  private float[] scores = new float[16];
  private int size;
  private int[] order;
  private int insertionLimit;

  int add(float score) {
    if (size == scores.length) scores = Arrays.copyOf(scores, size * 2);
    scores[size] = score;
    return size++;
  }

  int last() {
    return ordered(30)[size - 1];
  }

  int[] ordered(int smallRange) {
    insertionLimit = smallRange;
    order = new int[size];
    for (int i = 0; i < size; i++) order[i] = i;
    sort(0, size);
    return order;
  }

  private boolean less(int left, int right) {
    return scores[order[left]] < scores[order[right]];
  }

  private void swap(int left, int right) {
    int temp = order[left];
    order[left] = order[right];
    order[right] = temp;
  }

  private boolean sortSamples(int... positions) {
    boolean moved = false;
    for (int i = 1; i < positions.length; i++) {
      for (int j = i; j > 0 && less(positions[j], positions[j - 1]); j--) {
        swap(positions[j], positions[j - 1]);
        moved = true;
      }
    }
    return moved;
  }

  private boolean insertion(int start, int end, boolean limited) {
    if (end - start < 2) return true;
    int sorted = Math.min(3, end - start);
    if (sorted == 3) sortSamples(start, start + 1, start + 2);
    else if (less(start + 1, start)) swap(start, start + 1);
    int changes = 0;
    for (int i = start + sorted; i < end; i++) {
      int key = order[i], j = i;
      while (j > start && scores[key] < scores[order[j - 1]]) {
        order[j] = order[j - 1];
        j--;
      }
      order[j] = key;
      if (limited && j != i && ++changes == 8) return i + 1 == end;
    }
    return true;
  }

  private void sort(int start, int end) {
    while (end - start > insertionLimit) {
      int n = end - start, pivot = start + n / 2;
      boolean moved = n < 1000
          ? sortSamples(start, pivot, end - 1)
          : sortSamples(start, start + n / 4, pivot, pivot + n / 4, end - 1);
      int low = start, high = end - 1;
      if (!less(start, pivot)) {
        while (--high != start && !less(high, pivot)) {}
        if (high == start) {
          // The pivot is a minimum. Put all equivalent keys on its left, then skip them.
          low = start + 1;
          high = end - 1;
          if (!less(start, high)) {
            while (low < high && !less(start, low)) low++;
            if (low == high) return;
            swap(low++, high);
          }
          if (low == high) return;
          while (true) {
            while (!less(start, low)) low++;
            do { high--; } while (less(start, high));
            if (low >= high) break;
            swap(low++, high);
          }
          start = low;
          continue;
        }
        swap(start, high);
        moved = true;
      }
      low++;
      if (low < high) {
        while (true) {
          while (less(low, pivot)) low++;
          do { high--; } while (!less(high, pivot));
          if (low > high) break;
          swap(low, high);
          moved = true;
          if (pivot == low) pivot = high;
          low++;
        }
      }
      if (low != pivot && less(pivot, low)) {
        swap(low, pivot);
        moved = true;
      }
      if (!moved) {
        boolean left = insertion(start, low, true);
        boolean right = insertion(low + 1, end, true);
        if (left && right) return;
        if (left) {
          start = low + 1;
          continue;
        }
        if (right) {
          end = low;
          continue;
        }
      }
      if (low - start < end - low - 1) {
        sort(start, low);
        start = low + 1;
      } else {
        sort(low + 1, end);
        end = low;
      }
    }
    insertion(start, end, false);
  }
}
