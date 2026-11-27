package org.folioscan.mobile;

import android.content.Context;
import android.graphics.Bitmap;
import io.github.artcraftandroid.pdfcraft.core.BookShutterTracker;
import java.util.ArrayList;
import java.util.Comparator;

/** Observes the local book/page-turn graph and keeps the original ten-frame decision history. */
final class BookTurn {
  private static final int ROWS = 6300;

  private final io.github.artcraftandroid.pdfcraft.core.PortableBookTracker portable = new io.github.artcraftandroid.pdfcraft.core.PortableBookTracker();
  private final BookShutterTracker shutter = new BookShutterTracker();


  private static native float[] prepare(Bitmap image, double[] blur);

  static final class Observation {
    final int[] box;
    final double blur;
    final boolean ready, turning;

    Observation(int[] box, double blur, boolean ready, boolean turning) {
      this.box = box;
      this.blur = blur;
      this.ready = ready;
      this.turning = turning;
    }
  }

  private static final class Proposal {
    int x, y, w, h, kind;
    float score;
    boolean suppressed;

    float overlap(Proposal other) {
      // The native NMS interprets the four integer fields as a Rect before center decoding.
      int dx = Math.max(0, Math.min(x+w,other.x+other.w)-Math.max(x,other.x));
      int dy = Math.max(0, Math.min(y+h,other.y+other.h)-Math.max(y,other.y));
      float intersection = dx*dy;
      return intersection / (w*h + other.w*other.h - intersection);
    }

    int[] coordinates(int sourceW, int sourceH) {
      float factor = 320f/Math.max(sourceW,sourceH);
      float padX = (320f - factor*sourceW)*.5f, padY = (320f - factor*sourceH)*.5f;
      float top = (y-h/2-padY)/factor;
      return new int[]{(int)Math.max(0f,(x-w/2-padX)/factor),
          (int)(kind==2 ? Math.max(0f,top) : top),
          (int)Math.min(sourceW,(x+w/2-padX)/factor), (int)Math.min(sourceH,(y+h/2-padY)/factor)};
    }
  }

  static Observation observe(Context context, Bitmap image) {
    double[] blur = new double[1];
    float[] input = prepare(image, blur);
    RustBookNetwork.TurnResult result =
        RustBookNetwork.observeTurnIfAvailable(context, input, image.getWidth(), image.getHeight());
    if (result != null) {
      var observation = result.getObservation();
      if (observation == null) return null;
      var bounds = observation.getBounds();
      int[] rect = {bounds.get(0), bounds.get(1), bounds.get(2), bounds.get(3)};
      return new Observation(rect, blur[0], observation.getReady(), observation.getTurning());
    }
    float[] data = ProCpu.forward(context.getAssets(),"book-turn",input,ROWS*8);
    ArrayList<Proposal> boxes = new ArrayList<>();
    for (int i=0;i<data.length;i+=8) {
      if (data[i+4] <= .25f) continue;
      int best = i+5;
      if (data[i+6] > data[best]) best = i+6;
      if (data[i+7] > data[best]) best = i+7;
      int kind = best-i-5;
      float score = data[best]*data[i+4];
      if (!(score > (kind==2 ? .45f : .65f))) continue;
      Proposal p = new Proposal();
      p.x=(int)data[i]; p.y=(int)data[i+1]; p.w=(int)data[i+2]; p.h=(int)data[i+3];
      p.kind=kind; p.score=score;
      boxes.add(p);
    }
    boxes.sort(Comparator.comparingDouble((Proposal p) -> p.score).reversed());
    Proposal book = null;
    ArrayList<int[]> blockers = new ArrayList<>(8);
    for (int i=0;i<boxes.size();i++) {
      Proposal p=boxes.get(i);
      if (p.suppressed) continue;
      if (p.kind<2 && book==null) book=p;
      if (p.kind==2 && blockers.size()<8) blockers.add(p.coordinates(image.getWidth(),image.getHeight()));
      for (int j=i+1;j<boxes.size();j++)
        if (!boxes.get(j).suppressed && p.overlap(boxes.get(j))>.45f) boxes.get(j).suppressed=true;
    }
    if (book==null) return null;
    int[] rect=book.coordinates(image.getWidth(),image.getHeight());
    boolean ready=book.kind==0;
    float width=rect[2]-rect[0], height=rect[3]-rect[1];
    for (int[] block:blockers) {
      int dx=Math.min(rect[2],block[2])-Math.max(rect[0],block[0]);
      int dy=Math.min(rect[3],block[3])-Math.max(rect[1],block[1]);
      if (dx>0 && dy>0 && dy/height>.15f && dx*dy/(width*height)>.05f) ready=false;
    }
    return new Observation(rect,blur[0],ready,book.kind==1);
  }

  // Sample the same interior positions as the phone moves around the spread.
  boolean capturePortable(Bitmap image, float[] q) {
    if (q == null || q.length != 8 || !Images.valid(q))
      return portable.observe(new byte[0], java.util.Collections.emptyList());
    int w = image.getWidth(), h = image.getHeight();
    byte[] values = new byte[256];
    float left = 1, top = 1, right = 0, bottom = 0;
    for (int i = 0; i < 8; i += 2) {
      left = Math.min(left,q[i]); right = Math.max(right,q[i]);
      top = Math.min(top,q[i+1]); bottom = Math.max(bottom,q[i+1]);
    }
    for (int y=0; y<16; y++) {
      float v = (y+2.5f)/20;
      for (int x=0; x<16; x++) {
        float u = (x+2.5f)/20;
        float px = (1-v)*((1-u)*q[0]+u*q[2]) + v*((1-u)*q[6]+u*q[4]);
        float py = (1-v)*((1-u)*q[1]+u*q[3]) + v*((1-u)*q[7]+u*q[5]);
        int pixel = image.getPixel(Math.max(0, Math.min(w-1, Math.round(px*(w-1)))),
                Math.max(0, Math.min(h-1, Math.round(py*(h-1)))));
        values[y*16+x] = (byte)((77*((pixel>>16)&255) + 150*((pixel>>8)&255) + 29*(pixel&255))>>8);
      }
    }
    return portable.observe(values, java.util.Arrays.asList(Math.round(left*320),Math.round(top*320),
            Math.round(right*320),Math.round(bottom*320)));
  }

  void reset() { shutter.reset(); portable.reset(); }
  void shutterReleased() { shutter.released(); portable.released(); }
  void close() { shutter.close(); portable.close(); }

  boolean capture(Observation current) {
    if (current == null) return false;
    int[] bounds = current.box;
    return shutter.observe(java.util.Arrays.asList(bounds[0], bounds[1], bounds[2], bounds[3]), current.blur, current.ready, current.turning);
  }
}
