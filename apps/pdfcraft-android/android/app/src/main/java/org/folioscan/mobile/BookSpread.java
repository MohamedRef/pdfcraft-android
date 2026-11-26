package org.folioscan.mobile;

import android.content.Context;
import android.graphics.Bitmap;
import java.util.Arrays;
import java.util.ArrayList;
import java.util.List;

/** Two quads measured on the same upright source image. Coordinates are TL, TR, BR, BL. */
final class BookSpread {
  private BookSpread() {}

  static float[][] detect(Context context, Bitmap source) {
    int width = source.getWidth(), height = source.getHeight();
    double scale = Math.min(1., 600. / Math.max(width, height));
    int w = width >= height ? Math.min(600, width) : (int)(width * scale);
    int h = height >= width ? Math.min(600, height) : (int)(height * scale);
    if (w < 10 || h < 10) return null;
    io.github.artcraftandroid.pdfcraft.core.ScanBorderNetwork network = RustBorderNetwork.get(context);
    byte[] edge;
    if (network != null) {
      edge = RustBorderNetwork.bookOuterMask(network, source, w, h);
      if (edge.length != w * h) return null;
    } else {
      if (!LearnedCorners.available(context)) return FolioRust.bookLeaves(source, w, h, BookScanFacts.options(context).getBookGutter());
      float[] input = LearnedCorners.prepareBook(source, w, h);
      float[] prediction = ProCpu.forwardCpu(context.getAssets(), "page-border", input, 0, 4);
      int side = (int)Math.sqrt(prediction.length / 2);
      if (side < 1 || 2 * side * side != prediction.length) return null;
      edge = BorderConfidence.resize(prediction, side, w, h, 0);
    }
    byte[] gray = grayPixels(source, w, h);
    // The first source map supplies the two outside lines. A vertical opening on the
    // grayscale difference suppresses isolated text strokes when looking for the binding.
    byte[] outer = verticalDifference(edge, w, h);
    byte[] fold = morphology(morphology(verticalDifference(gray,w,h),w,h,0,4,false),w,h,0,4,true);
    double[][] outerLines = hough(outer, w, h, false);
    double[] gutter = hough(fold, w, h, true)[1];
    if (gutter == null) {
      int midpoint = w / 2;
      gutter = new double[]{midpoint, midpoint};
    }
    double[] left = outerLines[0], right = outerLines[2];
    if (left == null) left = new double[]{0,0};
    if (right == null) right = new double[]{w-1.,w-1.};
    return new float[][] {
      leaf(edge, w, h, width, height, left, gutter),
      leaf(edge, w, h, width, height, gutter, right)
    };
  }

  private static byte[] verticalDifference(byte[] src, int w, int h) {
    byte[] x = morphology(src,w,h,4,0,false), y = morphology(src,w,h,0,4,false);
    for (int i=0; i<x.length; i++) x[i]=(byte)Math.max(0,(y[i]&255)-(x[i]&255));
    return x;
  }

  private static byte[] morphology(byte[] src,int w,int h,int dx,int dy,boolean maximum) {
    byte[] out = new byte[src.length];
    for (int y=0; y<h; y++) for (int x=0; x<w; x++) {
      int best = maximum ? 0 : 255;
      for (int yy=Math.max(0,y-dy); yy<=Math.min(h-1,y+dy); yy++) {
        for (int xx=Math.max(0,x-dx); xx<=Math.min(w-1,x+dx); xx++) {
          int sample = src[yy*w+xx] & 255;
          best = maximum ? Math.max(best,sample) : Math.min(best,sample);
        }
      }
      out[y*w+x]=(byte)best;
    }
    return out;
  }

  private static double[][] hough(byte[] map, int w, int h, boolean middle) {
    // Unit rho, one degree per normal, ±30 degrees about the horizontal normal.
    int reach = w+h, bins = 2*reach+1;
    int[] votes = new int[bins*60], weights = new int[256];
    int start=0, segment=1, level=0;
    while (start<256) {
      Arrays.fill(weights,start,Math.min(256,start+segment),level++);
      start+=segment;
      segment = start == 1 ? 1 : 2 * segment;
    }
    float[] cs=new float[60], sn=new float[60];
    float angle=(float)Math.toRadians(-30), step=(float)Math.toRadians(1);
    for (int a=0;a<60;a++,angle+=step) { cs[a]=(float)Math.cos(angle); sn[a]=(float)Math.sin(angle); }
    for (int y=0;y<h;y++) for (int x=0;x<w;x++) {
      int strength=weights[map[y*w+x]&255];
      if(strength==0) continue;
      for(int a=0;a<60;a++) votes[a*bins+reach+(int)Math.rint(x*cs[a]+y*sn[a])]+=strength;
    }
    int[] best={h/2,h/2,h/2};
    double[][] lines=new double[3][];
    for(int a=0;a<60;a++) for(int r=1;r<bins-1;r++) {
      int i=a*bins+r, v=votes[i];
      if (v<=h/2 || v<=votes[i-1] || v<votes[i+1] ||
          (a>0 && v<=votes[i-bins]) || (a<59 && v<votes[i+bins])) continue;
      double rho=r-reach;
      double mid=Math.rint((rho-(h/2)*sn[a])/cs[a]);
      int region=mid<=(int)(w*.3) ? 0 : mid>=(int)(w*.7) ? 2 : 1;
      if ((region==1)!=middle || v<=best[region]) continue;
      best[region]=v;
      lines[region]=new double[]{(int)(rho/cs[a]+.5),(int)((rho-(h-1)*sn[a])/cs[a]+.5)};
    }
    return lines;
  }

  private static float[] leaf(byte[] map,int w,int h,int fullWidth,int fullHeight,double[] left,double[] right) {
    int[][] cuts = new int[9][];
    int first = (int)Math.round(Math.max(left[0],left[1]));
    int end = (int)Math.round(Math.min(right[0],right[1]));
    int step = (end-first)/8;
    for (int probe=0;probe<9;probe++) {
      int x = Math.max(0,Math.min(w-1,first+probe*step));
      cuts[probe]=cutPositions(map,w,h,x);
    }
    int[][] chains={{0,0,0},{0,h-1,h-1}};
    List<int[]> candidates = new ArrayList<>();
    link(cuts,0,0,0,0,h,candidates);
    EdgeScoreOrder rank = new EdgeScoreOrder();
    for (int[] chain : candidates) rank.add(-chain[0]);
    // The source sorts nontrivial 24-byte vectors by decreasing length. The final
    // candidate for each side at its longest supported length wins equal scores.
    for (int index : rank.ordered(6)) {
      int[] chain = candidates.get(index);
      int band = chain[1] < (int)(h*.3) ? 0 : 1;
      if (chain[0] >= chains[band][0]) chains[band] = chain;
    }
    int[] upper=chains[0], lower=chains[1];
    double[] yy={upper[1],upper[2],lower[2],lower[1]};
    float[] q=new float[8];
    // bookSplitLRBoundary maps both axes by the ratio of source height to working height.
    double restore = fullHeight / (double)h;
    for (int i=0;i<4;i++) {
      double y=Math.max(0,Math.min(h-1,yy[i]));
      double[] edge=(i==0||i==3) ? left : right;
      float slope=(float)(edge[1]-edge[0])/(h-1);
      int x=(int)((float)edge[0]+(float)y*slope+.5);
      int sx=(int)(x*restore+.5), sy=(int)(y*restore+.5);
      q[i*2]=Math.max(0,Math.min(fullWidth,sx))/(float)fullWidth;
      q[i*2+1]=Math.max(0,Math.min(fullHeight,sy))/(float)fullHeight;
    }
    return q;
  }

  private static final class Cut {
    final int start, end, point;
    final float gain;
    Cut(int[] sums, int begin, int finish) {
      start=begin; end=finish;
      int length=end-start, n=sums.length-1, selected=-1;
      float best=-1;
      if (length>=5) {
        // The source searches from the second sample through the penultimate one of the segment.
        for (int i=start+1;i<end-1;i++) {
          float a=sums[i]-sums[start], b=sums[end]-sums[i];
          float meanA=a/(i-start), meanB=b/(end-i);
          float spread=meanA*((i-start)/(float)length)*meanA+meanB*((end-i)/(float)length)*meanB;
          if (spread>best) {best=spread; selected=i;}
        }
      }
      point=selected;
      if (point<0) gain=-1;
      else {
        float a=sums[point]-sums[start], b=sums[end]-sums[point], total=sums[end]-sums[start];
        gain=a*a/((point-start)*(float)n)+b*b/((end-point)*(float)n)-total*total/(length*(float)n);
      }
    }
  }

  private static int[] cutPositions(byte[] map,int w,int h,int x) {
    int[] sums=new int[h+1];
    float squares=0;
    for (int y=0;y<h;y++) {
      int value=map[y*w+x]&255;
      sums[y+1]=sums[y]+value;
      squares+=value*value;
    }
    float mean=sums[h]/(float)h, variance=squares/h-mean*mean;
    if (!(variance>0)) return new int[0];
    List<Cut> open=new ArrayList<>();
    open.add(new Cut(sums,0,h));
    int[] chosen=new int[7];
    int count=0;
    float explained=0;
    while (count<chosen.length && explained/variance<.99f) {
      int best=-1;
      for (int i=0;i<open.size();i++) {
        Cut candidate=open.get(i);
        if(candidate.point>=0 && (best<0 || candidate.gain>open.get(best).gain)) best=i;
      }
      if(best<0) break;
      Cut c=open.remove(best);
      if(c.gain<0) break;
      chosen[count++]=c.point;
      explained+=c.gain;
      open.add(best,new Cut(sums,c.point,c.end));
      open.add(best,new Cut(sums,c.start,c.point));
    }
    if(count<2) return Arrays.copyOf(chosen,count);
    Arrays.sort(chosen,0,count);
    int first=chosen[0], prev=first, sum=first, n=0;
    int spacing=(h-1)/50;
    int[] clustered=new int[count];
    for(int i=1;i<count;i++) {
      if(chosen[i]-prev>spacing) {clustered[n++]=(first+prev)/2;first=chosen[i];}
      prev=chosen[i]; sum+=prev;
    }
    if(n==0) clustered[n++]=sum/count;
    else if(prev-clustered[n-1]>spacing) clustered[n++]=prev;
    return Arrays.copyOf(clustered,n);
  }

  // Each native probe can be skipped. On a used probe the nearest y must differ
  // from the preceding observation by strictly less than height / 20.
  private static void link(int[][] cuts,int index,int count,int first,int last,int h,List<int[]> candidates) {
    if (count+cuts.length-index<5) return;
    if (index==cuts.length) {
      candidates.add(new int[]{count,first,last});
      return;
    }
    link(cuts,index+1,count,first,last,h,candidates);
    if(count==0) {
      for(int y:cuts[index]) link(cuts,index+1,1,y,y,h,candidates);
    } else {
      int nearest=-1, delta=Integer.MAX_VALUE;
      for(int y:cuts[index]) {
        int distance=Math.abs(y-last);
        if(distance<delta) {delta=distance;nearest=y;}
      }
      if(delta<h/20) link(cuts,index+1,count+1,first,nearest,h,candidates);
    }
  }

  static native void fillEdgeFingers(Bitmap leaf);
  private static native byte[] grayPixels(Bitmap source,int width,int height);
}
