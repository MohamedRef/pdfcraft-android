package org.folioscan.mobile;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Rect;
import java.util.ArrayDeque;

/** The ordinary preview path in documentCrop, including the seven-observation region tracker. */
final class PreviewCorners {
  private final ArrayDeque<int[]> history = new ArrayDeque<>(7);
  private final Rect region = new Rect();
  private int width, height, observationW, observationH;

  float[] detect(Context context, Bitmap frame, int logicalWidth, int logicalHeight) {
    int w=frame.getWidth(), h=frame.getHeight();
    if (w!=width || h!=height || observationW!=logicalWidth || observationH!=logicalHeight) {
      width=w; height=h; observationW=logicalWidth; observationH=logicalHeight;
      history.clear();
      region.set(0,0,w,h);
    }
    int left=region.left, top=region.top, rw=region.width(), rh=region.height();
    Bitmap crop=Bitmap.createBitmap(frame,left,top,rw,rh);
    int[] points;
    try {
      points=LearnedCorners.preview(context,crop);
    } finally {
      if (crop!=frame) crop.recycle();
    }
    region.set(0,0,w,h);
    if (points==null) return null;
    int[] observed=new int[8];
    int minX=Integer.MAX_VALUE, minY=Integer.MAX_VALUE, maxX=Integer.MIN_VALUE, maxY=Integer.MIN_VALUE;
    for (int i=0;i<8;i+=2) {
      points[i]+=left;
      points[i+1]+=top;
      int x=points[i], y=points[i+1];
      minX=Math.min(minX,x); maxX=Math.max(maxX,x);
      minY=Math.min(minY,y); maxY=Math.max(maxY,y);
      observed[i]=Math.round((x/(float)w)*logicalWidth);
      observed[i+1]=Math.round((y/(float)h)*logicalHeight);
    }
    if (history.size()==7) {
      history.removeFirst();
      int nearby=0;
      for (int[] previous:history) {
        boolean close=true;
        for (int i=0;i<8;i++) if (Math.abs(previous[i]-observed[i])>150) { close=false; break; }
        if (close) nearby++;
      }
      if (nearby>=5) {
        double padX=(maxX-minX)*.3, padY=(maxY-minY)*.3;
        int x0=Math.max(0,(int)(minX-padX)), y0=Math.max(0,(int)(minY-padY));
        int x1=Math.min(w,(int)(maxX+padX)), y1=Math.min(h,(int)(maxY+padY));
        if (x1>x0 && y1>y0) region.set(x0,y0,x1,y1);
      }
    }
    history.addLast(observed);
    BorderGeometry.adjust(points, 0f);
    return BorderGeometry.scanBounds(points,w,h);
  }
}
