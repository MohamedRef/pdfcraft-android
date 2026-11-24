package org.folioscan.mobile;

import java.util.Arrays;

/** Camera preview action state machine reconstructed from classes4.dex. */
final class AutoShutter {
    enum State { SEARCH, CLOSER, HOLD, NOT_FOUND, CAPTURE }
    private final int[][] frames = new int[5][];
    private final int[] lastBorder = new int[8];
    private int next;
    private State state = State.SEARCH;
    private long entered, lastMotion;

    void reset(long now) {
        Arrays.fill(lastBorder, 0);
        enterSearch(now);
    }

    private void enterSearch(long now) {
        state = State.SEARCH;
        entered = lastMotion = now;
        Arrays.fill(frames, null);
        next = 0;
    }

    float[] retainedCorners(int w, int h) {
        float[] points = new float[8];
        for (int i = 0; i < points.length; i++) points[i] = lastBorder[i] / (float)((i & 1) == 0 ? w : h);
        return points;
    }

    State update(float[] quad, int w, int h, int searchTolerance, int holdTolerance, long now) {
        if (entered == 0) reset(now);
        int[] pixels = null;
        if (quad != null && quad.length == 8) {
            // The preview handler retains each sensor point until its movement exceeds seven dp.
            int minTravelSquared = searchTolerance * searchTolerance;
            for (int i = 0; i < 8; i += 2) {
                int x = Math.round(quad[i] * w), y = Math.round(quad[i + 1] * h);
                int dx = x - lastBorder[i], dy = y - lastBorder[i + 1];
                if (dx * dx + dy * dy > minTravelSquared) {
                    lastBorder[i] = x;
                    lastBorder[i + 1] = y;
                }
            }
            pixels = lastBorder.clone();
        } else {
            Arrays.fill(lastBorder, 0);
        }
        frames[next] = pixels;
        next = (next + 1) % frames.length;
        long elapsed = now - entered;
        if (elapsed < 1000) return state;
        for (int[] sample : frames) if (sample == null) return state;
        int small = 0, large = 0, maxDeviation = 0;
        boolean allFull = true;
        int[] fullBorder = {0, 0, w, 0, w, h, 0, h};
        int[] sum = new int[8];
        for (int[] sample : frames) {
            allFull &= Arrays.equals(sample, fullBorder);
            int left = w, right = 0, top = h, bottom = 0;
            for (int i = 0; i < 8; i += 2) {
                left = Math.min(left, sample[i]); right = Math.max(right, sample[i]);
                top = Math.min(top, sample[i+1]); bottom = Math.max(bottom, sample[i+1]);
                sum[i] += sample[i]; sum[i+1] += sample[i+1];
            }
            if (right <= left || bottom <= top) continue;
            float extent = Math.max((right - left) / (float)w, (bottom - top) / (float)h);
            if (extent <= .5f) small++;
            if (extent >= .5f) large++;
        }
        for (int[] sample : frames) for (int i = 0; i < 8; i++)
            maxDeviation = Math.max(maxDeviation, Math.abs(sum[i] / frames.length - sample[i]));
        State nextState = state;
        switch (state) {
            case SEARCH:
                if (small >= frames.length - 1) nextState = State.CLOSER;
                else if (elapsed > 10000) nextState = State.NOT_FOUND;
                else if (maxDeviation > searchTolerance) lastMotion = now;
                else if (now - lastMotion > 500) nextState = State.HOLD;
                break;
            case CLOSER:
                if (large >= frames.length - 1) nextState = State.SEARCH;
                break;
            case HOLD:
                if (small >= frames.length - 1) nextState = State.CLOSER;
                else if (maxDeviation > holdTolerance) nextState = State.SEARCH;
                else if (elapsed > 800) nextState = State.CAPTURE;
                break;
            case NOT_FOUND:
                if (elapsed > 5000) nextState = State.SEARCH;
                else if (!allFull && maxDeviation <= searchTolerance) nextState = State.HOLD;
                break;
            case CAPTURE: break;
        }
        if (nextState != state) {
            entered = now;
            state = nextState;
            if (state == State.SEARCH) enterSearch(now);
        }
        return state;
    }
}
