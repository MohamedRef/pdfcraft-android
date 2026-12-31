package io.github.artcraftandroid.pdfcraft.scanner;

import io.github.artcraftandroid.pdfcraft.R;

import android.app.Dialog;
import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.LayerDrawable;
import android.content.Context;
import android.os.Bundle;
import android.view.*;
import android.widget.*;
import org.json.*;
import java.util.ArrayList;
import java.util.List;

/** Handwriting is stored in normalized source-image coordinates and projected onto every output. */
final class PageInk {
    private static final int TEAL=0xff00b796, DARK=0xff202123, WHITE=0xffffffff;
    private PageInk() {}
    /** Markup's remembered choices: the eraser's fill, colour and brush size. */
    static final String PREFS="scan_markup";
    /** Markup's tools, in the order of the toolbar (#857). */
    static final int TOOL_PEN=0,TOOL_PEN_2=1,TOOL_HIGHLIGHTER=2,TOOL_ERASE=3,TOOL_RECT=4,TOOL_SMUDGE=5,TOOL_TEXT=6,TOOL_STAMP=7,TOOL_SHAPE=8,TOOL_REMOVE=9,TOOL_WATERMARK=10;
    /** The tool's own colour among Markup's remembered inks: the pens, the highlighter and text (#861); -1 for none. */
    static int inkSlot(int tool){return tool<=TOOL_HIGHLIGHTER?tool:tool==TOOL_TEXT?3:tool==TOOL_STAMP?4:tool==TOOL_SHAPE?5:tool==TOOL_WATERMARK?6:-1;}
    /** A text box or a stamp (#860): both are words at a point, a stamp bold in a frame. */
    static boolean wordsMark(Stroke s){return (s.effect.equals("text")||s.effect.equals("stamp")||watermark(s))&&s.text!=null;}
    /** A watermark (#1043): words across the page, see-through and turned (see MarkupWatermark). */
    static boolean watermark(Stroke s){return s.effect.equals("watermark");}
    /** Text sizes as shares of the page's longer side: the earlier scanner's small, medium and large (#495). */
    static final float[] TEXT_SIZES={.018f,.026f,.04f};

    static final class Stroke {
        int color;
        float width;
        String effect="ink";
        /** Whiteout and Erase rectangle drawn by the engine's eraser (#858): MarkupFill.PAPER, EDGE or COLOUR; null for the flat colour of older pages. */
        String fill;
        /** A pen of the app's pen engine (#856), effect "pen": its style, width in pen points, whether its width varies, and per point its width multiple and pencil density. */
        String style;float widthPt;boolean varies;float[] scales=new float[0],densities=new float[0];
        /** The pen's oval tip (#896): its angle in page degrees and its roundness; empty for a round tip. */
        float[] nib=new float[0];
        /** The screen's copy of a pen stroke's outline (main thread only) and the page shape it is for. */
        MarkupPen.Saved shown;float shownFor;
        /** A text box (#861), effect "text": its words and size (a share of the page's longer side); its one point is its centre. */
        String text;float size;
        /**
         * A watermark's (#1043) turn, degrees counter-clockwise from the source picture's x axis, and
         * its opacity 0–1. Its [size] is the words' width as a share of the page's diagonal.
         */
        float angle,alpha=1f;
        /** Words and shapes: the page's quarter turns clockwise from the photo when they were put on it, so they turn with it; -1 not kept (older marks). */
        int quarter=-1;
        /** The page it was put on (MarkPlace): its points move with the print when the page is flattened or no longer is; null not kept (older marks). */
        String placed;
        /** Set on a mark that took another's place (moved, changed or removed, effect "none"): undo puts that one back where it was. */
        Stroke replaces;int replacedAt;
        /** Set on the mark (effect "none") that Remove marks left (#864): the marks one drag took away, and where each was, in the order taken. */
        List<Stroke> removed;int[] removedAt;
        final List<float[]> points = new ArrayList<>();
        Stroke(int color,float width){this.color=color;this.width=width;}
    }

    static List<Stroke> decode(String json) {
        List<Stroke> strokes=new ArrayList<>();
        if(json==null||json.isEmpty()) return strokes;
        try {
            JSONArray items=new JSONArray(json);
            String placed=null;
            for(int i=0;i<items.length();i++){
                JSONObject item=items.getJSONObject(i);
                Stroke stroke=new Stroke(item.getInt("color"),(float)item.getDouble("width"));
                stroke.effect=item.optString("effect","ink");
                if(item.has("fill"))stroke.fill=item.getString("fill");
                if(item.has("text")){stroke.text=item.getString("text");stroke.size=(float)item.optDouble("size",TEXT_SIZES[1]);}
                stroke.quarter=item.optInt("quarter",-1);
                // written where it changes from one mark to the next
                if(item.has("placed"))placed=item.getString("placed");
                stroke.placed=placed==null||placed.isEmpty()?null:placed;
                if(watermark(stroke)){stroke.angle=(float)item.optDouble("angle",MarkupWatermark.DIAGONAL);stroke.alpha=(float)item.optDouble("alpha",MarkupWatermark.OPACITY);}
                if(item.has("style")){
                    stroke.style=item.getString("style");stroke.widthPt=(float)item.optDouble("widthPt",2);stroke.varies=item.optBoolean("varies",false);
                    stroke.scales=floats(item.optJSONArray("scales"));stroke.densities=floats(item.optJSONArray("densities"));
                    stroke.nib=floats(item.optJSONArray("nib"));
                }
                JSONArray xy=item.getJSONArray("points");
                for(int j=0;j+1<xy.length();j+=2)stroke.points.add(new float[]{(float)xy.getDouble(j),(float)xy.getDouble(j+1)});
                if(!stroke.points.isEmpty())strokes.add(stroke);
            }
        } catch(JSONException e){throw new IllegalArgumentException("Cannot read the saved marks.",e);}
        return strokes;
    }
    private static float[] floats(JSONArray a) throws JSONException {
        if(a==null)return new float[0];
        float[] out=new float[a.length()];for(int i=0;i<out.length;i++)out[i]=(float)a.getDouble(i);
        return out;
    }
    /** Whether [s] is drawn by the app's pen engine (#856). */
    static boolean penStroke(Stroke s){return s.effect.equals("pen")&&MarkupPen.known(s.style);}
    /** A page of [area]'s shape in pen points: its width and height. */
    static float[] penPage(RectF area){float l=Math.max(area.width(),area.height());return new float[]{MarkupPen.PAGE_LONG*area.width()/l,MarkupPen.PAGE_LONG*area.height()/l};}
    /** [screen]: drawn on the main thread, so the stroke's outline is kept for the next frame. */
    private static void drawPen(Canvas canvas,RectF area,Matrix sourceToPage,Stroke s,boolean screen){
        float[] page=penPage(area);
        MarkupPen.Saved made=screen&&s.shown!=null&&s.shownFor==page[0]/page[1]?s.shown:null;
        if(made==null){
            float[] p=new float[2],xy=new float[s.points.size()*2];
            for(int i=0;i<s.points.size();i++){sourceToPage.mapPoints(p,s.points.get(i));xy[2*i]=p[0]*page[0];xy[2*i+1]=p[1]*page[1];}
            made=MarkupPen.saved(s.style,s.color,s.widthPt,s.varies,xy,s.scales,s.densities,s.nib);
            if(made==null)return;
            if(screen){s.shown=made;s.shownFor=page[0]/page[1];}
        }
        MarkupPen.draw(canvas,made,area.left,area.top,area.width()/page[0],page[1]);
    }
    /** A text box laid out on [area]: centre x, y, width, height and the font size, in its pixels. */
    static float[] textLayout(RectF area,Matrix sourceToPage,Stroke s,Paint paint){
        float[] p=new float[2];sourceToPage.mapPoints(p,s.points.get(0));
        String[] lines=s.text.split("\n",-1);float wide=0;
        float px;
        if(watermark(s)){
            // fitted to its share of the page's diagonal (#1043)
            paint.setTextSize(100);
            for(String line:lines)wide=Math.max(wide,paint.measureText(line));
            px=MarkupWatermark.fontPixels(s.size,area.width(),area.height(),wide);wide=0;
        } else px=Math.max(1,s.size*Math.max(area.width(),area.height()));
        paint.setTextSize(px);
        Paint.FontMetrics m=paint.getFontMetrics();
        for(String line:lines)wide=Math.max(wide,paint.measureText(line));
        float pad=px*(s.effect.equals("stamp")?.4f:.15f);
        return new float[]{area.left+p[0]*area.width(),area.top+p[1]*area.height(),wide+2*pad,(m.descent-m.ascent)*lines.length+2*pad,px};
    }
    /** A shape (#862): its kind in [Stroke.style], its two points where the drag began and ended. */
    private static void drawShape(Canvas canvas,RectF area,Matrix sourceToPage,Stroke s){
        if(s.points.size()<2||!MarkupShapes.known(s.style))return;
        float[][] parts=shapeParts(area,sourceToPage,s);
        float k=area.width()/penPage(area)[0];
        Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);paint.setColor(s.color|0xff000000);paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);paint.setStrokeJoin(Paint.Join.ROUND);paint.setStrokeWidth(Math.max(1,s.widthPt*k));
        for(float[] part:parts){
            Path path=new Path();
            for(int i=0;i+1<part.length;i+=2){float x=area.left+part[i]*k,y=area.top+part[i+1]*k;if(i==0)path.moveTo(x,y);else path.lineTo(x,y);}
            canvas.drawPath(path,paint);
        }
    }
    /** Whether mark [s] as drawn in [area] comes within [reach] pixels of (x, y): what Remove marks takes away (#864). */
    static boolean touches(Stroke s,RectF area,Matrix sourceToPage,float x,float y,float reach){
        if(s.points.isEmpty()||s.effect.equals("none"))return false;
        if(wordsMark(s))return wordsHit(area,sourceToPage,s,new Paint(Paint.ANTI_ALIAS_FLAG),x,y,reach);
        float[] page=penPage(area),p=new float[2];float k=area.width()/page[0];
        if(s.effect.equals("shape")){
            if(s.points.size()<2||!MarkupShapes.known(s.style))return false;
            float half=Math.max(1,s.widthPt*k)/2;
            for(float[] part:shapeParts(area,sourceToPage,s)){
                float[] xy=new float[part.length];
                for(int i=0;i+1<part.length;i+=2){xy[i]=area.left+part[i]*k;xy[i+1]=area.top+part[i+1]*k;}
                if(near(xy,false,x,y,reach+half))return true;
            }
            return false;
        }
        float[] xy=new float[s.points.size()*2];
        for(int i=0;i<s.points.size();i++){sourceToPage.mapPoints(p,s.points.get(i));xy[2*i]=area.left+p[0]*area.width();xy[2*i+1]=area.top+p[1]*area.height();}
        if(s.effect.equals("eraseRect")&&s.points.size()==4)return inside(xy,x,y)||near(xy,true,x,y,reach);
        float half;
        if(penStroke(s)){float most=1;for(float v:s.scales)most=Math.max(most,v);half=Math.max(1,s.widthPt*k*most)/2;}
        else half=Math.max(1,s.width*Math.min(area.width(),area.height()))/2;
        return near(xy,false,x,y,reach+half);
    }
    /** Whether (x, y) is within [reach] of a text box, stamp or watermark (turned as it is drawn). */
    static boolean wordsHit(RectF area,Matrix sourceToPage,Stroke s,Paint paint,float x,float y,float reach){
        float[] b=textLayout(area,sourceToPage,s,paint);
        return MarkupWatermark.hits(b[0],b[1],b[2],b[3],wordsTurn(area,sourceToPage,s),x,y,reach);
    }
    /** Quarter turns clockwise the page is turned from the photo: 0 to 3. */
    static int quarter(RectF area,Matrix sourceToPage){
        // read at the photo's centre: near an edge of a slanted photo it could round the other way
        float[] q={.5f,.5f,.51f,.5f};
        sourceToPage.mapPoints(q);
        double degrees=Math.toDegrees(Math.atan2((q[3]-q[1])*area.height(),(q[2]-q[0])*area.width()));
        return Math.floorMod((int)Math.round(degrees/90),4);
    }
    /** Quarter turns the page took since words or a shape were put on it; 0 for marks from before this was kept. */
    static int turnedSince(RectF area,Matrix sourceToPage,Stroke s){
        return s.quarter<0?0:Math.floorMod(quarter(area,sourceToPage)-s.quarter,4);
    }
    /** Degrees clockwise words are drawn turned: a watermark's own turn, or the page's turns since. */
    private static float wordsTurn(RectF area,Matrix sourceToPage,Stroke s){
        return watermark(s)?MarkupWatermark.canvasDegrees(s.angle,sourceTurn(area,sourceToPage,s)):90*turnedSince(area,sourceToPage,s);
    }
    /**
     * A shape's lines in pen points on [area]. They are made on the page as it was turned when the
     * shape was drawn, then turned with it: a right triangle would otherwise change corners.
     */
    static float[][] shapeParts(RectF area,Matrix sourceToPage,Stroke s){
        float[] page=penPage(area),a=new float[2],b=new float[2];
        sourceToPage.mapPoints(a,s.points.get(0));sourceToPage.mapPoints(b,s.points.get(s.points.size()-1));
        int turned=turnedSince(area,sourceToPage,s);
        float w=turned%2==0?page[0]:page[1],h=turned%2==0?page[1]:page[0];
        turnBack(a,turned);turnBack(b,turned);
        float[][] parts=MarkupShapes.parts(s.style,a[0]*w,a[1]*h,b[0]*w,b[1]*h,w,h);
        if(turned!=0)for(float[] part:parts)for(int i=0;i+1<part.length;i+=2){
            float[] p={part[i]/w,part[i+1]/h};turnBack(p,4-turned);
            part[i]=p[0]*page[0];part[i+1]=p[1]*page[1];
        }
        return parts;
    }
    /** (x, y) in shares of a page, on the page [turns] quarter turns clockwise earlier. */
    private static void turnBack(float[] p,int turns){
        for(int i=0;i<turns%4;i++){float x=p[0];p[0]=p[1];p[1]=1-x;}
    }
    /** Degrees clockwise the source picture's x axis is turned on [area] at mark [s]: the page's quarter turns. */
    static float sourceTurn(RectF area,Matrix sourceToPage,Stroke s){
        float[] p=s.points.get(0),q={p[0],p[1],p[0]+.01f,p[1]};
        sourceToPage.mapPoints(q);
        return (float)Math.toDegrees(Math.atan2((q[3]-q[1])*area.height(),(q[2]-q[0])*area.width()));
    }
    /** Whether the line through [xy] (x, y, x, y …; [closed] back to its start) passes within [r] of (x, y). */
    private static boolean near(float[] xy,boolean closed,float x,float y,float r){
        int n=xy.length/2;
        if(n==0)return false;
        if(n==1)return Math.hypot(xy[0]-x,xy[1]-y)<=r;
        for(int i=0;i<(closed?n:n-1);i++){
            int j=(i+1)%n;
            float ax=xy[2*i],ay=xy[2*i+1],dx=xy[2*j]-ax,dy=xy[2*j+1]-ay;
            float len=dx*dx+dy*dy,t=len>0?Math.max(0,Math.min(1,((x-ax)*dx+(y-ay)*dy)/len)):0;
            if(Math.hypot(ax+t*dx-x,ay+t*dy-y)<=r)return true;
        }
        return false;
    }
    private static boolean inside(float[] xy,float x,float y){
        boolean in=false;int n=xy.length/2;
        for(int i=0,j=n-1;i<n;j=i++){
            float yi=xy[2*i+1],yj=xy[2*j+1];
            if((yi>y)!=(yj>y)&&x<(xy[2*j]-xy[2*i])*(y-yi)/(yj-yi)+xy[2*i])in=!in;
        }
        return in;
    }
    /** A text box or stamp edited with the other tool keeps its own colour (#1009). */
    static int colourAfterEdit(String markEffect,int markColour,String toolEffect,int toolColour){
        return markEffect.equals(toolEffect)?toolColour:markColour;
    }
    /** Put back what a Remove marks drag took (#864), last taken first, each where it was. */
    static void putBack(List<Stroke> strokes,Stroke gone){
        for(int k=gone.removed.size()-1;k>=0;k--)strokes.add(Math.min(gone.removedAt[k],strokes.size()),gone.removed.get(k));
    }
    private static Paint textPaint(Stroke s){
        Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.SUBPIXEL_TEXT_FLAG);
        paint.setColor(s.color|0xff000000);paint.setTypeface(s.effect.equals("stamp")||watermark(s)?Typeface.DEFAULT_BOLD:Typeface.DEFAULT);
        if(watermark(s))paint.setAlpha(Math.round(255*Math.max(0f,Math.min(1f,s.alpha))));
        return paint;
    }
    private static void drawText(Canvas canvas,RectF area,Matrix sourceToPage,Stroke s){
        if(s.text==null||s.text.isEmpty())return;
        Paint paint=textPaint(s);
        float[] box=textLayout(area,sourceToPage,s,paint);
        Paint.FontMetrics m=paint.getFontMetrics();
        boolean stamp=s.effect.equals("stamp");
        float degrees=wordsTurn(area,sourceToPage,s);
        boolean turned=degrees!=0;
        if(turned){canvas.save();canvas.rotate(degrees,box[0],box[1]);}
        float lineHeight=m.descent-m.ascent,pad=box[4]*(stamp?.4f:.15f),top=box[1]-box[3]/2+pad;
        if(stamp){
            // the stamp's frame, a little inside its box
            Paint frame=new Paint(Paint.ANTI_ALIAS_FLAG);frame.setColor(s.color|0xff000000);frame.setStyle(Paint.Style.STROKE);
            float line=Math.max(1,box[4]*.12f),inset=box[4]*.12f;frame.setStrokeWidth(line);
            RectF r=new RectF(box[0]-box[2]/2+inset,box[1]-box[3]/2+inset,box[0]+box[2]/2-inset,box[1]+box[3]/2-inset);
            canvas.drawRoundRect(r,box[4]*.3f,box[4]*.3f,frame);
        }
        String[] lines=s.text.split("\n",-1);
        // each line centred in the box, as a label reads
        for(int i=0;i<lines.length;i++)canvas.drawText(lines[i],box[0]-paint.measureText(lines[i])/2,top-m.ascent+i*lineHeight,paint);
        if(turned)canvas.restore();
    }
    static String encode(List<Stroke> strokes) throws JSONException {
        JSONArray items=new JSONArray();
        String placed="";
        for(Stroke stroke:strokes){
            if(stroke.effect.equals("none"))continue;
            JSONArray xy=new JSONArray();
            for(float[] p:stroke.points){xy.put((double)p[0]);xy.put((double)p[1]);}
            JSONObject item=new JSONObject().put("color",stroke.color).put("width",(double)stroke.width).put("effect",stroke.effect).put("points",xy);
            if(stroke.fill!=null)item.put("fill",stroke.fill);
            if(stroke.text!=null)item.put("text",stroke.text).put("size",(double)stroke.size);
            if(stroke.quarter>=0)item.put("quarter",stroke.quarter);
            String on=stroke.placed==null?"":stroke.placed;
            if(!on.equals(placed)){item.put("placed",on);placed=on;}
            if(watermark(stroke))item.put("angle",(double)stroke.angle).put("alpha",(double)stroke.alpha);
            if(stroke.style!=null){
                item.put("style",stroke.style).put("widthPt",(double)stroke.widthPt).put("varies",stroke.varies);
                JSONArray sc=new JSONArray();for(float v:stroke.scales)sc.put(Math.round(v*1000)/1000.0);item.put("scales",sc);
                if(stroke.densities.length>0){JSONArray de=new JSONArray();for(float v:stroke.densities)de.put(Math.round(v*1000)/1000.0);item.put("densities",de);}
                if(stroke.nib.length==2){JSONArray nb=new JSONArray();for(float v:stroke.nib)nb.put(Math.round(v*1000)/1000.0);item.put("nib",nb);}
            }
            items.put(item);
        }
        return items.toString();
    }

    private static Matrix forward(Store.Page page) {
        float[] unit={0,0,1,0,1,1,0,1},dest=new float[8];
        int turns=((page.turns%4)+4)%4;
        for(int i=0;i<4;i++){
            int j=(i+turns)%4;
            dest[2*i]=unit[2*j];dest[2*i+1]=unit[2*j+1];
        }
        Matrix matrix=new Matrix();
        if(!matrix.setPolyToPoly(Images.corners(page.corners),0,dest,0,4))throw new IllegalArgumentException("Cannot project the page corners.");
        return matrix;
    }
    /**
     * Edit Text (#1043): the page's marks with a recognized line painted over by the Erase
     * rectangle's edge fill and [text] written in its place (see PageTextEdit). [box] is the line
     * (left, top, right, bottom) as shares of the made page, [pageW] × [pageH] pixels.
     */
    static String replaceLine(Store.Page page,float[] box,String text,int colour,int pageW,int pageH) throws JSONException {
        Matrix toSource=new Matrix();
        if(!forward(page).invert(toSource))throw new IllegalArgumentException("Cannot project the page corners.");
        List<Stroke> strokes=decode(page.ink);
        float[] e=PageTextEdit.eraseBox(box);
        Stroke erase=new Stroke(Color.WHITE,.01f);erase.effect="eraseRect";erase.fill=MarkupFill.EDGE;
        float[] corners={e[0],e[1],e[2],e[1],e[2],e[3],e[0],e[3]};
        toSource.mapPoints(corners);
        for(int i=0;i<4;i++)erase.points.add(new float[]{corners[2*i],corners[2*i+1]});
        strokes.add(erase);
        Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);paint.setTextSize(100);
        float px=PageTextEdit.fontPixels(box,pageW,pageH,paint.measureText(text));
        Stroke words=new Stroke(colour|0xff000000,0);words.effect="text";words.text=text;
        words.size=px/Math.max(pageW,pageH);
        float[] centre={(box[0]+box[2])/2,(box[1]+box[3])/2};
        toSource.mapPoints(centre);
        words.points.add(centre);
        words.quarter=quarter(new RectF(0,0,pageW,pageH),forward(page));
        strokes.add(words);
        MarkPlace.place(strokes,MarkPlace.key(page));
        return encode(strokes);
    }
    /** [at] moved so that a mark reaching from [low] to [high] around it stays on the page (0 to 1). */
    static float inside(float at,float low,float high){
        return high-low>=1?.5f-(low+high)/2:Math.max(-low,Math.min(1-high,at));
    }
    /**
     * [ink] for a page cut out at [after] instead of [before] (corners as shares of a photo [w] × [h]
     * in size). Widths and text sizes are kept as shares of the page, so a tighter crop drew them
     * smaller on the same print, and what an eraser had covered showed at its edges.
     */
    static String resized(String ink,float[] before,float[] after,float w,float h){
        if(ink==null||ink.isEmpty()||ink.equals("[]"))return ink;
        float[] was=sides(before,w,h),now=sides(after,w,h);
        float brush=Math.min(was[0],was[1])/Math.min(now[0],now[1]),line=Math.max(was[0],was[1])/Math.max(now[0],now[1]);
        if(!(brush>0&&line>0)||Float.isInfinite(brush)||Float.isInfinite(line))return ink;
        try{
            List<Stroke> strokes=decode(ink);
            for(Stroke s:strokes){
                s.width*=brush;s.widthPt*=line;
                // a watermark is fitted to the page, whatever its size
                if(!watermark(s))s.size*=line;
            }
            return encode(strokes);
        }catch(JSONException e){throw new IllegalArgumentException("Cannot resize the marks.",e);}
    }
    private static float[] sides(float[] q,float w,float h){
        return new float[]{(side(q,0,1,w,h)+side(q,3,2,w,h))/2,(side(q,0,3,w,h)+side(q,1,2,w,h))/2};
    }
    private static float side(float[] q,int a,int b,float w,float h){
        return (float)Math.hypot((q[2*a]-q[2*b])*w,(q[2*a+1]-q[2*b+1])*h);
    }
    /** Draws [page]'s marks on [rendered], the page cut out as [place] (MarkPlace). Call off the UI thread. */
    static void paint(Store store,Bitmap rendered,Store.Page page,String place) throws java.io.IOException {
        if(page.ink==null||page.ink.isEmpty()||page.ink.equals("[]"))return;
        List<Stroke> strokes=decode(page.ink);
        MarkPlace.settle(store,page,place,strokes);
        paint(rendered,page,strokes);
    }
    static void paint(Bitmap rendered,Store.Page page) {
        if(page.ink==null||page.ink.isEmpty()||page.ink.equals("[]"))return;
        paint(rendered,page,decode(page.ink));
    }
    private static void paint(Bitmap rendered,Store.Page page,List<Stroke> strokes) {
        Bitmap matte=blurSource(rendered,strokes);
        try {paintOn(rendered,forward(page),strokes,matte);}
        finally{if(matte!=null)matte.recycle();}
    }
    /** Whether the engine's eraser draws [s] (#858). */
    static boolean engineFill(Stroke s){
        if(s.effect.equals("smudge"))return MarkupFill.BLUR.equals(s.fill);
        return MarkupFill.tool(s.fill)!=null&&!MarkupFill.BLUR.equals(s.fill)&&(s.effect.equals("whiteout")||(s.effect.equals("eraseRect")&&s.points.size()==4));
    }
    /**
     * Draw [strokes] in order on [target]: runs of engine erasers through MarkupFill, the rest on a
     * canvas. If the engine cannot draw a run, it is painted in its flat colour as before.
     */
    private static void paintOn(Bitmap target,Matrix sourceToPage,List<Stroke> strokes,Bitmap matte){
        Canvas canvas=new Canvas(target);RectF area=new RectF(0,0,target.getWidth(),target.getHeight());
        int i=0;
        while(i<strokes.size()){
            boolean engine=engineFill(strokes.get(i));
            int j=i;
            while(j<strokes.size()&&engineFill(strokes.get(j))==engine)j++;
            List<Stroke> run=strokes.subList(i,j);
            if(!engine||!erase(target,sourceToPage,run))draw(canvas,area,sourceToPage,run,matte,false);
            i=j;
        }
    }
    /** The share of the page's longer side an Erase rectangle's rows are apart, at most half its short side. */
    static final float RECT_ROW=.004f;
    private static boolean erase(Bitmap target,Matrix sourceToPage,List<Stroke> run){
        int w=target.getWidth(),h=target.getHeight();float longSide=Math.max(w,h),shortSide=Math.min(w,h);
        String[] tools=new String[run.size()];int[] colours=new int[run.size()];float[] widths=new float[run.size()];float[][] points=new float[run.size()][];
        float[] p=new float[2];
        for(int k=0;k<run.size();k++){
            Stroke s=run.get(k);
            tools[k]=MarkupFill.tool(s.fill);colours[k]=s.color;
            if(s.effect.equals("eraseRect")){
                float[] quad=new float[8];
                for(int c=0;c<4;c++){sourceToPage.mapPoints(p,s.points.get(c));quad[2*c]=p[0]*w;quad[2*c+1]=p[1]*h;}
                float r=MarkupFill.rowRadius(quad,Math.max(1.5f,RECT_ROW*longSide));
                float[] rows=MarkupFill.quadRows(quad,r);
                for(int c=0;c<rows.length;c+=2){rows[c]/=w;rows[c+1]/=h;}
                points[k]=rows;widths[k]=2*r/longSide;
            } else {
                float[] xy=new float[s.points.size()*2];
                for(int c=0;c<s.points.size();c++){sourceToPage.mapPoints(p,s.points.get(c));xy[2*c]=p[0];xy[2*c+1]=p[1];}
                points[k]=xy;widths[k]=Math.max(1,s.width*shortSide)/longSide;
            }
        }
        return MarkupFill.apply(target,tools,colours,widths,points);
    }
    private static Bitmap blurSource(Bitmap base,List<Stroke> strokes) {
        for(Stroke stroke:strokes)if(stroke.effect.equals("smudge"))return reduced(base);
        return null;
    }
    private static Bitmap reduced(Bitmap src) {
        int w=Math.max(1,Math.min(85,src.getWidth()/12)),h=Math.max(1,Math.round(w*src.getHeight()/(float)src.getWidth()));
        Bitmap result=Bitmap.createScaledBitmap(src,w,h,true);
        return result==src?src.copy(Bitmap.Config.ARGB_8888,false):result;
    }
    /** [live]: an engine eraser not drawn by the engine yet shows as a pale wash where it will paint. */
    private static void draw(Canvas canvas,RectF area,Matrix sourceToPage,List<Stroke> strokes,Bitmap matte,boolean live){
        Paint pen=new Paint(Paint.ANTI_ALIAS_FLAG);
        pen.setStrokeJoin(Paint.Join.ROUND);pen.setStrokeCap(Paint.Cap.ROUND);
        canvas.save();canvas.clipRect(area);
        for(Stroke s:strokes){
            if(s.points.isEmpty())continue;
            if(penStroke(s)){drawPen(canvas,area,sourceToPage,s,live);continue;}
            if(s.effect.equals("none"))continue;
            if(wordsMark(s)){drawText(canvas,area,sourceToPage,s);continue;}
            if(s.effect.equals("shape")){drawShape(canvas,area,sourceToPage,s);continue;}
            pen.setShader(null);pen.setColor(s.color);pen.setFilterBitmap(true);
            if(live&&engineFill(s)&&!MarkupFill.COLOUR.equals(s.fill)&&!MarkupFill.BLUR.equals(s.fill))pen.setColor(0xc8ffffff);
            if(s.effect.equals("smudge") && matte!=null) {
                BitmapShader shader=new BitmapShader(matte,Shader.TileMode.CLAMP,Shader.TileMode.CLAMP);
                Matrix map=new Matrix();map.setRectToRect(new RectF(0,0,matte.getWidth(),matte.getHeight()),area,Matrix.ScaleToFit.FILL);
                shader.setLocalMatrix(map);pen.setShader(shader);pen.setColor(Color.WHITE);
            }
            pen.setStrokeWidth(Math.max(1,s.width*Math.min(area.width(),area.height())));
            Path path=new Path();float[] p=new float[2];float firstX=0,firstY=0;
            for(int i=0;i<s.points.size();i++){
                sourceToPage.mapPoints(p,s.points.get(i));
                float x=area.left+p[0]*area.width(),y=area.top+p[1]*area.height();
                if(i==0){path.moveTo(x,y);firstX=x;firstY=y;}else path.lineTo(x,y);
            }
            if (s.effect.equals("eraseRect") && s.points.size() == 4) {
                path.close();
                pen.setStyle(Paint.Style.FILL);
                canvas.drawPath(path, pen);
            } else if(s.points.size()==1){pen.setStyle(Paint.Style.FILL);canvas.drawCircle(firstX,firstY,pen.getStrokeWidth()/2,pen);}
            else{pen.setStyle(Paint.Style.STROKE);canvas.drawPath(path,pen);}
        }
        canvas.restore();
    }

    /** The Markup screen that is open: its page, and its marks as they are now. Main thread only. */
    private static final class Open {
        ScanActivity owner;long page;boolean signing;Dialog dialog;InkView sheet;int[] options;
    }
    /** Marks not saved yet of a Markup screen whose activity is being made again (a turned device, the dark theme). */
    private static final class Kept {
        long page;boolean signing;String ink;int options;
    }
    private static Open open;
    private static Kept kept;

    /** The activity may be made again now: remember the open Markup's marks, which are only on screen. */
    static void keepOpen(ScanActivity a){
        kept=null;
        if(open==null||open.owner!=a)return;
        try{
            Kept k=new Kept();
            k.page=open.page;k.signing=open.signing;k.options=open.options[0];k.ink=open.sheet.marks();
            kept=k;
        }catch(JSONException|RuntimeException e){android.util.Log.w("PdfCraftScan","Markup not kept",e);}
    }
    /** The activity that showed Markup is gone: its window closes, what [keepOpen] remembered stays. */
    static void closeOpen(ScanActivity a){
        if(open==null||open.owner!=a)return;
        Kept k=kept;Dialog dialog=open.dialog;open=null;
        dialog.dismiss();
        kept=k;
    }
    /** Open Markup again on the marks [keepOpen] remembered, over the screen the activity has drawn. */
    static void reopen(ScanActivity a){
        Kept k=kept;kept=null;
        if(k==null||a.isFinishing()||a.isDestroyed())return;
        EditorSurface editor=a.editor;
        boolean editing=editor!=null&&editor.page.id==k.page;
        Store.Page page=editing?editor.page:a.store.pagesById(java.util.Collections.singletonList(k.page)).get(k.page);
        if(page==null)return;
        ScanKeep.markupKept(k.ink.length());
        show(a,page,k.signing,editing?editor::show:a::draw,k);
    }

    static void show(ScanActivity a, Store.Page page, boolean signing, Runnable refresh) {
        show(a,page,signing,refresh,null);
    }
    /** The page to draw on, and its marks where their print is on it. */
    private static final class Ready {
        Bitmap picture;String place,saved,ink;
    }
    /** The page cut out with [options] (flattening moves a curved page's lines) for [ink], its saved marks when null. */
    private static Ready base(ScanActivity a,Store.Page page,int options,String ink) throws java.io.IOException {
        Store.Page made=new Store.Page();
        made.id=page.id;made.doc=page.doc;made.file=page.file;made.corners=page.corners;made.turns=page.turns;
        made.curvedCrop=page.curvedCrop;made.filter=page.filter;made.lookOptions=options;
        made.brightness=page.brightness;made.contrast=page.contrast;made.sharpness=page.sharpness;made.batchRender=page.batchRender;
        Ready ready=new Ready();
        ready.place=MarkPlace.key(made);
        try{
            ready.saved=settled(a.store,made,ready.place,MarkPlace.tagged(page.ink,page));
            ready.ink=ink==null?ready.saved:settled(a.store,made,ready.place,ink);
        }catch(JSONException e){throw new java.io.IOException(e);}
        ready.picture=Images.renderBase(a.store,made,1200);
        return ready;
    }
    private static String settled(Store store,Store.Page page,String place,String ink) throws java.io.IOException,JSONException {
        List<Stroke> strokes=decode(ink);
        MarkPlace.settle(store,page,place,strokes);
        return encode(strokes);
    }
    private static void show(ScanActivity a, Store.Page page, boolean signing, Runnable refresh, Kept from) {
        // cutting out a full-size photo takes a while: the page is made beside the screen
        a.job(a.getString(R.string.scan_caption_preparing_images),()->base(a,page,from==null?page.lookOptions:from.options,from==null?null:from.ink),
            ready->show(a,page,signing,refresh,from,ready));
    }
    private static void show(ScanActivity a, Store.Page page, boolean signing, Runnable refresh, Kept from, Ready ready) {
        final String[] before={null};final List<InkView> marks=new ArrayList<>();
        Dialog dialog=new Dialog(a){
            @Override public void onBackPressed(){
                // a swipe from the screen's edge while writing is also Back: ask before marks are lost
                String now=null;
                try{now=marks.get(0).marks();}catch(JSONException|RuntimeException e){/* asks */}
                if(before[0]!=null&&before[0].equals(now)){super.onBackPressed();return;}
                new android.app.AlertDialog.Builder(a)
                    .setTitle(a.getString(R.string.root_discard_title,a.getString(signing?R.string.scan_caption_sign:R.string.scan_caption_markup)))
                    .setMessage(R.string.root_discard_body)
                    .setPositiveButton(R.string.root_discard,(d,w)->dismiss())
                    .setNegativeButton(R.string.scan_caption_cancel,null).show();
            }
        };
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout panel=new LinearLayout(a);panel.setOrientation(LinearLayout.VERTICAL);panel.setBackgroundColor(DARK);
        LinearLayout header=row(a),tools=row(a);
        InkView sheet=new InkView(a,ready,page);
        final int[] stagedLookOptions = {page.lookOptions};
        marks.add(sheet);
        try{before[0]=sheet.marks();}catch(JSONException e){android.util.Log.w("PdfCraftScan","Marks not compared",e);}
        if(from!=null){
            sheet.strokes.clear();sheet.strokes.addAll(decode(ready.ink));sheet.rebake();
            stagedLookOptions[0]=from.options;
        }
        final boolean deferBatchSave = a.editor != null && a.editor.batchEdit;
        Button cancel=button(a,a.getString(R.string.scan_caption_cancel),dialog::dismiss);
        TextView title=new TextView(a);title.setText(signing?a.getString(R.string.scan_caption_sign):a.getString(R.string.scan_caption_markup));title.setTextColor(WHITE);title.setTextSize(20);title.setGravity(Gravity.CENTER);
        Button done=button(a,a.getString(R.string.scan_caption_done),()->{
            try{
                String value=sheet.marks();
                // nothing drawn and no option changed: the page keeps its recognized text
                if(value.equals(before[0])&&stagedLookOptions[0]==page.lookOptions){dialog.dismiss();refresh.run();return;}
                String old=page.ink, oldOcr=page.ocr, oldOcrLayout=page.ocrLayout;
                int oldOptions=page.lookOptions;
                page.ink=value; page.lookOptions=stagedLookOptions[0]; page.ocr="";page.ocrLayout="";
                try{if(!deferBatchSave)a.store.edit(page);}catch(RuntimeException e){page.ink=old;page.lookOptions=oldOptions;page.ocr=oldOcr;page.ocrLayout=oldOcrLayout;throw e;}
                dialog.dismiss();refresh.run();
            }catch(Exception e){a.error(e);}
        });
        done.setTextColor(TEAL);header.addView(cancel);header.addView(title,new LinearLayout.LayoutParams(0,-1,1));
        // Undo and Redo sit at the top, next to Done, as in other editors (#829).
        ImageButton undo=iconButton(a,"undo-2",a.getString(R.string.scan_caption_undo));
        ImageButton redo=iconButton(a,"redo-2",a.getString(R.string.scan_caption_redo));
        Runnable history=()->{enable(undo,!sheet.strokes.isEmpty());enable(redo,!sheet.redo.isEmpty());};
        undo.setOnClickListener(v->{sheet.undo();history.run();});
        redo.setOnClickListener(v->{sheet.redo();history.run();});
        sheet.changed=history;
        sheet.setOnTouchListener((v,e)->{if(e.getActionMasked()==MotionEvent.ACTION_UP||e.getActionMasked()==MotionEvent.ACTION_CANCEL)v.post(history);return false;});
        history.run();
        header.addView(undo);header.addView(redo);header.addView(done);
        panel.addView(header);
        FrameLayout stage = new FrameLayout(a);
        panel.addView(stage, new LinearLayout.LayoutParams(-1, 0, 1));
        stage.addView(sheet, new FrameLayout.LayoutParams(-1, -1));
        // Tools are Lucide line icons (#855); the one that is on sits on a round backdrop.
        ToolRow row=new ToolRow(a,tools);
        // Each pen and the highlighter keep their own colour, picked from the colour sheet or the page (#857).
        android.content.SharedPreferences prefs=a.getSharedPreferences(PREFS,android.content.Context.MODE_PRIVATE);
        final int[] inks={prefs.getInt("pen_colour_1",0xff202020),prefs.getInt("pen_colour_2",0xff164aa6),prefs.getInt("highlighter_colour",0xffffcc00),prefs.getInt("text_colour",0xff202020),prefs.getInt("stamp_colour",0xffc62828),prefs.getInt("shape_colour",0xffc62828),prefs.getInt("watermark_colour",MarkupWatermark.COLOUR)};
        final String[] inkKeys={"pen_colour_1","pen_colour_2","highlighter_colour","text_colour","stamp_colour","shape_colour","watermark_colour"};
        final int[] tool={TOOL_PEN};
        final String[] penStyles={prefs.getString("pen_style_1","ballpoint"),prefs.getString("pen_style_2","fountain")};
        for(int i=0;i<2;i++)if(!MarkupPen.known(penStyles[i])||"highlighter".equals(penStyles[i]))penStyles[i]="ballpoint";
        final float[] penWidths={prefs.getFloat("pen_width_1",2f),prefs.getFloat("pen_width_2",2f),prefs.getFloat("highlighter_width",14f)};
        Runnable[] penMenu=new Runnable[1];
        final View[] inkViews=new View[7];
        final String[] shape={prefs.getString("shape","arrow")};
        if(!MarkupShapes.known(shape[0]))shape[0]="arrow";
        final float[] shapeWidth={prefs.getFloat("shape_width",2f)};
        final View[] colourButton=new View[1];
        Runnable[] use=new Runnable[1];
        use[0]=()->{
            int t=tool[0];
            if(signing&&(t==TOOL_PEN||t==TOOL_PEN_2)){sheet.color=inks[t]|0xff000000;sheet.width=.006f;sheet.effect="ink";}
            else if(t<=TOOL_HIGHLIGHTER){
                // the app's pens (#856): each keeps its style and width
                sheet.color=inks[t]|0xff000000;sheet.effect="pen";
                sheet.penStyle=t==TOOL_HIGHLIGHTER?"highlighter":penStyles[t];sheet.penWidthPt=penWidths[t];
            }
            else if(t==TOOL_ERASE||t==TOOL_RECT)sheet.eraseTool(t==TOOL_RECT);
            else if(t==TOOL_TEXT){sheet.color=inks[3]|0xff000000;sheet.effect="text";}
            else if(t==TOOL_STAMP){sheet.color=inks[4]|0xff000000;sheet.effect="stamp";}
            else if(t==TOOL_WATERMARK){sheet.color=inks[6]|0xff000000;sheet.effect="watermark";}
            else if(t==TOOL_SHAPE){sheet.color=inks[5]|0xff000000;sheet.effect="shape";sheet.shape=shape[0];sheet.penWidthPt=shapeWidth[0];}
            else if(t==TOOL_REMOVE)sheet.effect="remove";
            else{sheet.color=Color.WHITE;sheet.width=.07f;sheet.effect="smudge";}
            if(colourButton[0]!=null){
                boolean coloured=t!=TOOL_SMUDGE&&t!=TOOL_REMOVE;
                enable(colourButton[0],coloured);
                row.setDot(colourButton[0],inkSlot(t)>=0?inks[inkSlot(t)]:sheet.eraseColor);
            }
        };
        final MarkupColourSheet.Picked take=c->{
            int t=tool[0];
            int slot=inkSlot(t);
            if(slot>=0){
                inks[slot]=c|0xff000000;prefs.edit().putInt(inkKeys[slot],inks[slot]).apply();
                if(inkViews[slot]!=null)row.setDot(inkViews[slot],inks[slot]);
            } else if(t==TOOL_ERASE||t==TOOL_RECT){
                sheet.eraseColor=c|0xff000000;sheet.eraseFill=MarkupFill.COLOUR;
                prefs.edit().putInt("erase_colour",sheet.eraseColor).putString("erase_fill",sheet.eraseFill).apply();
            } else return;
            use[0].run();
        };
        Runnable dropper=()->{
            Toast.makeText(a,a.getString(R.string.scan_markup_dropper_hint),Toast.LENGTH_SHORT).show();
            sheet.dropper=c->{MarkupColours.remember(prefs,c);take.colour(c);};
        };
        // A second tap on a pen that is on opens its style and width (#856); Sign keeps its plain pens.
        penMenu[0]=()->{
            int t=tool[0];
            if(signing||t>TOOL_HIGHLIGHTER)return;
            penOptions(a,t==TOOL_HIGHLIGHTER?null:penStyles[t],penWidths[t],(style,width)->{
                penWidths[t]=width;
                android.content.SharedPreferences.Editor edit=prefs.edit();
                if(t==TOOL_HIGHLIGHTER)edit.putFloat("highlighter_width",width);
                else{penStyles[t]=style;edit.putString(t==TOOL_PEN?"pen_style_1":"pen_style_2",style).putFloat(t==TOOL_PEN?"pen_width_1":"pen_width_2",width);}
                edit.apply();use[0].run();
            });
        };
        View pen=inkViews[0]=row.tool("pen-line",inks[0],a.getString(R.string.scan_caption_pen),()->{tool[0]=TOOL_PEN;use[0].run();},()->penMenu[0].run());
        inkViews[1]=row.tool("pen-line",inks[1],a.getString(R.string.scan_caption_blue_pen),()->{tool[0]=TOOL_PEN_2;use[0].run();},()->penMenu[0].run());
        if(!signing)inkViews[2]=row.tool("highlighter",inks[2],a.getString(R.string.scan_caption_highlight),()->{tool[0]=TOOL_HIGHLIGHTER;use[0].run();},()->penMenu[0].run());
        if (!signing) {
            PageOptionStrip strip = new PageOptionStrip(a, page.filter, stagedLookOptions[0],
                    options -> {
                        boolean flatten=((options^stagedLookOptions[0])&ProScanOptions.FLATTEN)!=0;
                        stagedLookOptions[0]=options;
                        if(!flatten)return;
                        // flattening moves a curved page's lines: marks are drawn on the page as it will be
                        Kept k=new Kept();
                        try{
                            k.page=page.id;k.signing=signing;k.options=options;k.ink=sheet.marks();
                        }catch(JSONException e){a.error(e);return;}
                        a.job(a.getString(R.string.scan_caption_preparing_images),()->base(a,page,options,k.ink),again->{
                            dialog.dismiss();
                            show(a,page,signing,refresh,k,again);
                        });
                    });
            strip.attachTo(stage, null);
            // Keep every page pixel reachable with the pen, including when labels grow with font scale.
            strip.addOnLayoutChangeListener((v, l, t, r, b, oldL, oldT, oldR, oldB) -> {
                FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) sheet.getLayoutParams();
                if (lp.bottomMargin != b - t) { lp.bottomMargin = b - t; sheet.setLayoutParams(lp); }
            });
        }
        if(!signing){
            row.tool("whiteout",0,a.getString(R.string.scan_caption_whiteout),()->{tool[0]=TOOL_ERASE;use[0].run();});
            // Remove marks (#864): rubs away your own marks, where the eraser paints over the scan
            row.tool("brush-cleaning",0,a.getString(R.string.scan_markup_remove),()->{
                tool[0]=TOOL_REMOVE;use[0].run();
                Toast.makeText(a,a.getString(R.string.scan_markup_remove_any_hint),Toast.LENGTH_SHORT).show();
            });
            row.tool("square-dashed",0,a.getString(R.string.scan_caption_erase_rectangle),()->{tool[0]=TOOL_RECT;use[0].run();});
            row.tool("blend",0,a.getString(R.string.scan_caption_smudge),()->{tool[0]=TOOL_SMUDGE;use[0].run();});
            inkViews[3]=row.tool("type",inks[3],a.getString(R.string.scan_markup_text),()->{
                tool[0]=TOOL_TEXT;use[0].run();
                Toast.makeText(a,a.getString(R.string.scan_markup_text_hint),Toast.LENGTH_LONG).show();
            });
            // Stamps (#860): the viewer's standard stamps, today's date or your own words
            inkViews[4]=row.tool("stamp",inks[4],a.getString(R.string.toolbar_stamp),()->{
                tool[0]=TOOL_STAMP;use[0].run();sheet.chooseStamp(null);
            },()->sheet.chooseStamp(null));
            // Shapes (#862): the viewer's line, arrows, rectangle, oval and flat shapes; a second tap picks one and its width
            inkViews[5]=row.tool("shapes",inks[5],a.getString(R.string.ink_more_shapes),()->{tool[0]=TOOL_SHAPE;use[0].run();},()->
                shapeOptions(a,shape[0],shapeWidth[0],(key,width)->{
                    shape[0]=key;shapeWidth[0]=width;prefs.edit().putString("shape",key).putFloat("shape_width",width).apply();use[0].run();
                }));
            // Watermark (#1043): words across the page; choosing it opens the page's watermark, or adds one
            if(MarkupWatermark.offered(a))inkViews[6]=row.tool("droplet",inks[6],a.getString(R.string.scan_markup_watermark),()->{
                tool[0]=TOOL_WATERMARK;use[0].run();sheet.watermarkTool();
            },()->sheet.watermarkTool());
            row.action("sliders-horizontal",a.getString(R.string.scan_caption_erase_settings),()->sheet.eraseSettings(a,()->use[0].run()));
        } else {
            row.action("save",a.getString(R.string.scan_caption_save_signature),()->sheet.saveSignature(a));
            row.action("signature",a.getString(R.string.scan_caption_insert_saved),()->sheet.chooseSignature(a));
        }
        colourButton[0]=row.action("palette",inks[0],a.getString(R.string.scan_markup_more_colours),()->{
            int t=tool[0];
            if(t==TOOL_SMUDGE||t==TOOL_REMOVE)return;
            MarkupColourSheet.show(a,prefs,inkSlot(t)>=0?inks[inkSlot(t)]:sheet.eraseColor,take,dropper);
        });
        row.action("pipette",a.getString(R.string.scan_markup_dropper),()->{if(tool[0]!=TOOL_SMUDGE&&tool[0]!=TOOL_REMOVE)dropper.run();});
        row.select(pen);
        use[0].run();
        HorizontalScrollView scroll=new HorizontalScrollView(a);scroll.setFillViewport(true);tools.setGravity(Gravity.CENTER);scroll.addView(tools,new HorizontalScrollView.LayoutParams(-2,-2));panel.addView(scroll);
        if(!signing)Toast.makeText(a,a.getString(R.string.scan_markup_hint),Toast.LENGTH_SHORT).show();
        dialog.setContentView(panel);
        Open shown=new Open();
        shown.owner=a;shown.page=page.id;shown.signing=signing;shown.dialog=dialog;shown.sheet=sheet;shown.options=stagedLookOptions;
        dialog.setOnDismissListener(ignored->{
            if(open==shown){open=null;kept=null;}
            sheet.release(()->{ready.picture.recycle();sheet.matte.recycle();});
        });
        dialog.show();
        open=shown;
        Window win=dialog.getWindow();if(win!=null){win.setBackgroundDrawableResource(android.R.color.black);win.setLayout(-1,-1);}
    }
    /**
     * Where the page shows (#863): [fit] zoomed by [zoom] around its centre moved by [pan] (which is
     * corrected), on a view [vw] × [vh]. A page smaller than the view is centred; a larger one keeps
     * its edges at or past the view's, so no empty band opens beside it.
     */
    static void placed(RectF fit,float zoom,float[] pan,float vw,float vh,RectF out){
        float w=fit.width()*zoom,h=fit.height()*zoom;
        float cx=fit.centerX()+pan[0],cy=fit.centerY()+pan[1];
        if(w<=vw)cx=vw/2;else cx=Math.max(vw-w/2,Math.min(w/2,cx));
        if(h<=vh)cy=vh/2;else cy=Math.max(vh-h/2,Math.min(h/2,cy));
        pan[0]=cx-fit.centerX();pan[1]=cy-fit.centerY();
        out.set(cx-w/2,cy-h/2,cx+w/2,cy+h/2);
    }
    interface PenChosen{void chosen(String style,float widthPt);}
    /** A shape's kind and its line width in points (#862). */
    static void shapeOptions(ScanActivity a,String key,float widthPt,PenChosen chosen){
        LinearLayout panel=new LinearLayout(a);panel.setOrientation(LinearLayout.VERTICAL);
        int pad=Math.round(20*a.getResources().getDisplayMetrics().density);panel.setPadding(pad,pad/2,pad,0);
        final String[] pick={key};
        RadioGroup group=new RadioGroup(a);
        for(String k:MarkupShapes.getKeys()){
            RadioButton b=new RadioButton(a);b.setId(View.generateViewId());b.setText(MarkupShapes.label(k));b.setChecked(k.equals(key));
            b.setOnCheckedChangeListener((v,on)->{if(on)pick[0]=k;});group.addView(b);
        }
        panel.addView(group);
        TextView info=new TextView(a);SeekBar size=new SeekBar(a);size.setMax(23);
        size.setProgress(Math.max(0,Math.min(23,Math.round(widthPt*2)-1)));
        Runnable describe=()->info.setText(a.getString(R.string.ink_width_value,(size.getProgress()+1)/2f));
        size.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onStartTrackingTouch(SeekBar bar){}
            public void onStopTrackingTouch(SeekBar bar){}
            public void onProgressChanged(SeekBar bar,int value,boolean fromUser){describe.run();}
        });
        describe.run();panel.addView(info);panel.addView(size);
        ScrollView scroll=new ScrollView(a);scroll.addView(panel);
        new android.app.AlertDialog.Builder(a).setTitle(a.getString(R.string.ink_more_shapes)).setView(scroll)
                .setNegativeButton(a.getString(R.string.scan_caption_cancel),null)
                .setPositiveButton(a.getString(R.string.scan_caption_apply),(d,w)->chosen.chosen(pick[0],(size.getProgress()+1)/2f)).show();
    }
    interface TextChosen{void chosen(String text,int size);}
    interface StampChosen{void chosen(String words,int size);}
    /** The pen's options (#856): its style (null for the highlighter, which has none) and width in points. */
    static void penOptions(ScanActivity a,String style,float widthPt,PenChosen chosen){
        LinearLayout panel=new LinearLayout(a);panel.setOrientation(LinearLayout.VERTICAL);
        int pad=Math.round(20*a.getResources().getDisplayMetrics().density);panel.setPadding(pad,pad/2,pad,0);
        final String[] pick={style};
        if(style!=null){
            RadioGroup group=new RadioGroup(a);
            for(String key:MarkupPen.getStyles()){
                RadioButton b=new RadioButton(a);b.setId(View.generateViewId());b.setText(MarkupPen.label(key));b.setChecked(key.equals(style));
                b.setOnCheckedChangeListener((v,on)->{if(on)pick[0]=key;});group.addView(b);
            }
            panel.addView(group);
        }
        // widths from half a point to 24 points in half points, as the page is A4 high
        TextView info=new TextView(a);SeekBar size=new SeekBar(a);size.setMax(47);
        size.setProgress(Math.max(0,Math.min(47,Math.round(widthPt*2)-1)));
        Runnable describe=()->info.setText(a.getString(R.string.ink_width_value,(size.getProgress()+1)/2f));
        size.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onStartTrackingTouch(SeekBar bar){}
            public void onStopTrackingTouch(SeekBar bar){}
            public void onProgressChanged(SeekBar bar,int value,boolean fromUser){describe.run();}
        });
        describe.run();panel.addView(info);panel.addView(size);
        new android.app.AlertDialog.Builder(a).setTitle(style==null?a.getString(R.string.scan_caption_highlight):a.getString(R.string.scan_caption_pen)).setView(panel)
                .setNegativeButton(a.getString(R.string.scan_caption_cancel),null)
                .setPositiveButton(a.getString(R.string.scan_caption_apply),(d,w)->chosen.chosen(pick[0],(size.getProgress()+1)/2f)).show();
    }
    private static ImageButton iconButton(ScanActivity a,String icon,String description){
        ImageButton b=new ImageButton(a,null,android.R.attr.borderlessButtonStyle);
        b.setImageDrawable(new LineIcon(icon,WHITE));
        int pad=Math.round(12*a.getResources().getDisplayMetrics().density);
        b.setPadding(pad,pad,pad,pad);
        b.setScaleType(ImageView.ScaleType.FIT_CENTER);
        b.setContentDescription(description);
        int side=Math.round(48*a.getResources().getDisplayMetrics().density);
        b.setLayoutParams(new LinearLayout.LayoutParams(side,side));
        return b;
    }
    /**
     * The Markup and Sign tool icons (#855). A tool stays on until another is chosen and shows a
     * round backdrop with its icon in the accent colour; an action (settings, signatures) only
     * runs. A pen's colour is a dot under its icon. Each icon names itself for TalkBack and on a
     * long press.
     */
    static final class ToolRow {
        private final android.content.Context a;private final LinearLayout row;private final List<ImageButton> tools=new ArrayList<>();
        ToolRow(android.content.Context a,LinearLayout row){this.a=a;this.row=row;}
        View tool(String icon,int dot,String label,Runnable choose){return tool(icon,dot,label,choose,null);}
        /** [again] runs when the tool is tapped while it is already on (its options). */
        View tool(String icon,int dot,String label,Runnable choose,Runnable again){
            ImageButton b=make(icon,dot,label);
            tools.add(b);
            b.setOnClickListener(v->{if(again!=null&&v.isSelected()){again.run();return;}choose.run();select(v);});
            return b;
        }
        View action(String icon,String label,Runnable run){return action(icon,0,label,run);}
        View action(String icon,int dot,String label,Runnable run){ImageButton b=make(icon,dot,label);b.setOnClickListener(v->run.run());return b;}
        /** Show [colour] in the dot under [button]'s icon. */
        void setDot(View button,int colour){
            if(!(button instanceof ImageButton))return;
            Drawable d=((ImageButton)button).getDrawable();
            if(d instanceof LayerDrawable&&((LayerDrawable)d).getNumberOfLayers()>1&&((LayerDrawable)d).getDrawable(1) instanceof android.graphics.drawable.GradientDrawable){
                ((android.graphics.drawable.GradientDrawable)((LayerDrawable)d).getDrawable(1)).setColor(colour|0xff000000);
                button.invalidate();
            }
        }
        void select(View on){
            for(ImageButton b:tools){
                boolean chosen=b==on;
                b.setSelected(chosen);
                b.setBackground(chosen?backdrop():null);
                Drawable d=b.getDrawable();
                Drawable glyph=d instanceof LayerDrawable?((LayerDrawable)d).getDrawable(0):d;
                glyph.setColorFilter(chosen?new PorterDuffColorFilter(TEAL,PorterDuff.Mode.SRC_IN):null);
                b.invalidate();
            }
        }
        private Drawable backdrop(){
            android.graphics.drawable.GradientDrawable g=new android.graphics.drawable.GradientDrawable();
            g.setShape(android.graphics.drawable.GradientDrawable.OVAL);g.setColor(0x33ffffff);
            return g;
        }
        private ImageButton make(String icon,int dot,String label){
            float density=a.getResources().getDisplayMetrics().density;
            ImageButton b=new ImageButton(a,null,android.R.attr.borderlessButtonStyle);
            Drawable glyph=new LineIcon(icon,WHITE);
            if(dot!=0){
                android.graphics.drawable.GradientDrawable spot=new android.graphics.drawable.GradientDrawable();
                spot.setShape(android.graphics.drawable.GradientDrawable.OVAL);spot.setColor(dot|0xff000000);spot.setStroke(Math.max(1,Math.round(density)),WHITE);
                LayerDrawable layers=new LayerDrawable(new Drawable[]{glyph,spot});
                int side=Math.round(24*density),spotSide=Math.round(9*density);
                layers.setLayerSize(0,side,side);layers.setLayerSize(1,spotSide,spotSide);
                layers.setLayerGravity(1,Gravity.BOTTOM|Gravity.END);
                b.setImageDrawable(layers);
            } else b.setImageDrawable(glyph);
            int pad=Math.round(12*density),side=Math.round(48*density),gap=Math.round(4*density);
            b.setPadding(pad,pad,pad,pad);
            b.setScaleType(ImageView.ScaleType.FIT_CENTER);
            b.setContentDescription(label);
            b.setTooltipText(label);
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(side,side);lp.setMargins(gap,gap,gap,gap);
            row.addView(b,lp);
            return b;
        }
    }
    private static void enable(View v,boolean on){v.setEnabled(on);v.setAlpha(on?1f:.35f);}
    private static LinearLayout row(ScanActivity a){LinearLayout l=new LinearLayout(a);l.setOrientation(LinearLayout.HORIZONTAL);l.setGravity(Gravity.CENTER_VERTICAL);return l;}
    private static Button button(ScanActivity a,String text,Runnable action){Button b=new Button(a,null,android.R.attr.borderlessButtonStyle);b.setText(text);b.setTextColor(WHITE);b.setAllCaps(false);b.setOnClickListener(v->action.run());return b;}

    private static final class InkView extends View {
        final Bitmap bitmap,matte;final List<Stroke> strokes,redo=new ArrayList<>();final RectF bounds=new RectF();
        final Matrix matrix,inverse=new Matrix();Stroke active;int color=0xff202020;float width=.006f;
        final Paint imagePaint=new Paint(Paint.FILTER_BITMAP_FLAG);
        String effect="ink";
        int eraseColor=Color.WHITE, brushDp=5;
        String eraseFill=MarkupFill.PAPER;
        /** Scanner testing's Markup patch fill option (#506): the eraser's sheet offers the patch fill. */
        boolean patchOffered;
        /** Set while the eyedropper is out (#857): the next touch shows a loupe and lifting takes its colour. */
        MarkupColourSheet.Picked dropper;
        /** With effect "pen" (#856): the pen's style and width in pen points, and the stroke being written. */
        String penStyle="ballpoint";float penWidthPt=2f;MarkupPen.Live live;
        /** Runs after the marks change outside a stroke (a text added, changed or removed). */
        Runnable changed;
        /** The text box under the finger, and its moved copy while it is dragged (#861). */
        Stroke grabbed,moving;float downX,downY;boolean moved;int textSize=1;
        /** The stamp the next tap places (#860), and its size. */
        String stampWords;int stampSize=1;
        /** The shape a drag draws (#862). */
        String shape="arrow";
        /** The marks the Remove marks drag under way took away, and where each was (#864). */
        List<Stroke> removing;List<Integer> removingAt;
        float loupeX,loupeY;int loupeColour;boolean loupe;
        final Paint loupePaint=new Paint(Paint.ANTI_ALIAS_FLAG);
        /** The preview with every stroke of [bakedOf] drawn as it will be saved (#858), made off the main thread. */
        Bitmap baked;List<Stroke> bakedOf=new ArrayList<>();int generation;
        final java.util.concurrent.ExecutorService baker=java.util.concurrent.Executors.newSingleThreadExecutor();
        float anchorX,anchorY;
        float gripX,gripY;int initialCount;List<Stroke> placement;boolean placing;float placeWidth=.28f;
        /** Zoom and pan (#863): the page fitted to the view, how far it is zoomed and moved, and the gesture under way. */
        final RectF fit=new RectF();float zoom=1,panX,panY,lastFx,lastFy;boolean gesture;
        /** Redo as it was when the finger came down, so a pinch that drops the first finger's mark keeps it (#1009). */
        private List<Stroke> redoAtDown=new ArrayList<>();
        /** The finger came down beside the page: nothing is drawn, but a second finger can still pinch (#1009). */
        private boolean offPage;
        final boolean stylusOnly;
        /** The page on this screen (MarkPlace): every mark drawn or moved here is on it. */
        private final String place;
        /** The marks as they are saved. */
        String marks() throws JSONException {MarkPlace.place(strokes,place);return encode(strokes);}
        final ScaleGestureDetector scaler;
        static final float MAX_ZOOM=6f;
        InkView(ScanActivity a,Ready ready,Store.Page page){
            super(a);
            stylusOnly=a.getSharedPreferences("tools",android.content.Context.MODE_PRIVATE).getBoolean("ink.stylusOnly",false);
            scaler=new ScaleGestureDetector(a,new ScaleGestureDetector.SimpleOnScaleGestureListener(){
                @Override public boolean onScale(ScaleGestureDetector d){
                    float next=Math.max(1f,Math.min(MAX_ZOOM,zoom*d.getScaleFactor()));
                    // the page point under the fingers stays under them
                    float cx=fit.centerX()+panX,cy=fit.centerY()+panY;
                    float px=(d.getFocusX()-cx)/zoom,py=(d.getFocusY()-cy)/zoom;
                    zoom=next;
                    panX=d.getFocusX()-px*zoom-fit.centerX();panY=d.getFocusY()-py*zoom-fit.centerY();
                    place();invalidate();
                    return true;
                }
            });
            bitmap=ready.picture;matte=reduced(bitmap);place=ready.place;strokes=decode(ready.saved);initialCount=strokes.size();matrix=forward(page);matrix.invert(inverse);setBackgroundColor(0xff101112);
            setContentDescription(getContext().getString(R.string.scan_caption_draw_on_the_scanned_page_with_a_finger_or_stylus));
            android.content.SharedPreferences prefs=a.getSharedPreferences(PREFS,android.content.Context.MODE_PRIVATE);
            patchOffered=MarkupFill.patchOffered(a);
            eraseFill=MarkupFill.startWith(prefs.getString("erase_fill",MarkupFill.PAPER),patchOffered);
            eraseColor=prefs.getInt("erase_colour",Color.WHITE);brushDp=Math.max(1,Math.min(32,prefs.getInt("erase_brush_dp",5)));
            rebake();
        }
        /** Draw the strokes again as they will be saved, when any of them needs the engine. */
        void rebake(){
            final List<Stroke> snapshot=new ArrayList<>(strokes);
            final int gen=++generation;
            boolean needed=false;for(Stroke s:snapshot)if(engineFill(s)){needed=true;break;}
            if(!needed){if(baked!=null){baked.recycle();baked=null;}bakedOf=new ArrayList<>();invalidate();return;}
            try{
                baker.execute(()->{
                    if(gen!=generation)return;
                    Bitmap made;
                    try{made=bitmap.copy(Bitmap.Config.ARGB_8888,true);paintOn(made,matrix,snapshot,matte);}
                    catch(RuntimeException|OutOfMemoryError e){android.util.Log.w("PdfCraftScan","Markup preview failed",e);return;}
                    post(()->{
                        if(gen!=generation||bitmap.isRecycled()){made.recycle();return;}
                        if(baked!=null)baked.recycle();
                        baked=made;bakedOf=snapshot;invalidate();
                    });
                });
            }catch(java.util.concurrent.RejectedExecutionException ignored){}
        }
        /** How many of the first strokes [baked] already shows. */
        private int bakedCount(){
            if(baked==null||bakedOf.size()>strokes.size())return 0;
            for(int i=0;i<bakedOf.size();i++)if(bakedOf.get(i)!=strokes.get(i))return 0;
            return bakedOf.size();
        }
        /** Stop making previews; [cleanup] runs after any that is being made, so it can free the pictures it reads. */
        void release(Runnable cleanup){
            generation++;
            if(baked!=null){baked.recycle();baked=null;}
            try{baker.execute(cleanup);}catch(java.util.concurrent.RejectedExecutionException e){cleanup.run();}
            baker.shutdown();
        }
        protected void onSizeChanged(int w,int h,int oldw,int oldh){
            float s=Math.min((float)w/bitmap.getWidth(),(float)h/bitmap.getHeight());
            float ww=bitmap.getWidth()*s,hh=bitmap.getHeight()*s;
            fit.set((w-ww)/2,(h-hh)/2,(w+ww)/2,(h+hh)/2);
            place();
        }
        /** The page as shown (#863): fitted, then [zoom]ed around its centre moved by the pan, its edges kept on the screen. */
        private void place(){
            float[] pan={panX,panY};
            placed(fit,zoom,pan,getWidth(),getHeight(),bounds);
            panX=pan[0];panY=pan[1];
        }
        /** Two fingers zoom and move the page (#863); so does one finger when only the stylus draws. */
        private boolean gestureTouch(MotionEvent e){
            int type=e.getActionMasked();
            int lifting=type==MotionEvent.ACTION_POINTER_UP?e.getActionIndex():-1;
            float fx=0,fy=0;int n=0;
            for(int i=0;i<e.getPointerCount();i++){if(i==lifting)continue;fx+=e.getX(i);fy+=e.getY(i);n++;}
            if(n>0){fx/=n;fy/=n;}
            if(type==MotionEvent.ACTION_POINTER_DOWN||type==MotionEvent.ACTION_POINTER_UP||type==MotionEvent.ACTION_DOWN){lastFx=fx;lastFy=fy;}
            scaler.onTouchEvent(e);
            if(type==MotionEvent.ACTION_MOVE&&n>0){panX+=fx-lastFx;panY+=fy-lastFy;lastFx=fx;lastFy=fy;place();invalidate();}
            if(type==MotionEvent.ACTION_UP||type==MotionEvent.ACTION_CANCEL)gesture=false;
            return true;
        }
        /** A second finger came down: whatever the first was drawing is dropped, and the page moves instead. */
        private void startGesture(MotionEvent e){
            boolean dropped=active!=null||live!=null||moving!=null;
            if(active!=null){strokes.remove(active);active=null;}
            live=null;loupe=false;offPage=false;placing=false;
            putBackMoving();
            grabbed=null;moving=null;moved=false;
            // a Remove marks drag cut short puts back what it took, as a cancel does
            if(removing!=null){
                for(int k=removing.size()-1;k>=0;k--)strokes.add(Math.min(removingAt.get(k),strokes.size()),removing.get(k));
                if(!removing.isEmpty())rebake();
                removing=null;
            }
            // nothing was drawn: Redo is as it was before the first finger came down
            if(dropped){redo.clear();redo.addAll(redoAtDown);}
            gesture=true;
            getParent().requestDisallowInterceptTouchEvent(true);
            invalidate();
        }
        protected void onDraw(Canvas c){
            super.onDraw(c);
            int done=bakedCount();
            c.drawBitmap(done>0?baked:bitmap,null,bounds,imagePaint);
            PageInk.draw(c,bounds,matrix,done>0?strokes.subList(done,strokes.size()):strokes,matte,true);
            if(live!=null){
                float[] page=penPage(bounds);
                c.save();c.clipRect(bounds);live.draw(c,bounds.left,bounds.top,bounds.width()/page[0],page[1]);c.restore();
            }
            if(loupe){
                float d=getResources().getDisplayMetrics().density,r=28*d;
                float cy=loupeY-r-36*d<r?loupeY+r+36*d:loupeY-r-36*d;
                loupePaint.setStyle(Paint.Style.FILL);loupePaint.setColor(loupeColour);c.drawCircle(loupeX,cy,r,loupePaint);
                loupePaint.setStyle(Paint.Style.STROKE);loupePaint.setStrokeWidth(3*d);loupePaint.setColor(WHITE);c.drawCircle(loupeX,cy,r,loupePaint);
                loupePaint.setStrokeWidth(1.5f*d);loupePaint.setColor(0xff000000);c.drawCircle(loupeX,cy,r+2*d,loupePaint);
                loupePaint.setColor(WHITE);loupePaint.setStrokeWidth(2*d);c.drawCircle(loupeX,loupeY,8*d,loupePaint);
            }
        }
        /** The colour of the page as shown under (x, y), averaged over the eyedropper's disc; 0 off the page. */
        int sample(float x,float y){
            Bitmap shown=bakedCount()>0?baked:bitmap;
            int w=shown.getWidth(),h=shown.getHeight();
            float bx=(x-bounds.left)/bounds.width()*w,by=(y-bounds.top)/bounds.height()*h;
            float r=MarkupColours.dropperRadius(w,h);
            int x0=Math.max(0,(int)Math.floor(bx-r)),y0=Math.max(0,(int)Math.floor(by-r));
            int x1=Math.min(w,(int)Math.ceil(bx+r)+1),y1=Math.min(h,(int)Math.ceil(by+r)+1);
            if(x1<=x0||y1<=y0)return 0;
            int[] px=new int[(x1-x0)*(y1-y0)];
            shown.getPixels(px,0,x1-x0,x0,y0,x1-x0,y1-y0);
            Integer mean=MarkupColours.discMean(px,x1-x0,y1-y0,bx-x0,by-y0,r);
            return mean==null?0:mean;
        }
        void eraseTool(boolean rectangle) {
            effect = rectangle ? "eraseRect" : "whiteout";
            color = MarkupFill.COLOUR.equals(eraseFill) ? eraseColor : Color.WHITE;
            width = brushDp * getResources().getDisplayMetrics().density /
                    Math.max(1f, Math.min(bounds.width(), bounds.height()));
        }
        void eraseSettings(ScanActivity a,Runnable applied) {
            final int[] colors = {0xffffffff, 0xfff7f7f7, 0xfff1f1f1, 0xffdcdcdc,
                    0xffcccccc, 0xff9c9c9c, 0xff5a5a5a, 0xff000000};
            final int[] selection = {eraseColor};
            final String[] fills = MarkupFill.offered(patchOffered);
            final String[] fill = {eraseFill};
            LinearLayout panel = new LinearLayout(a);
            panel.setOrientation(LinearLayout.VERTICAL);
            int pad = Math.round(20 * getResources().getDisplayMetrics().density);
            panel.setPadding(pad, pad / 2, pad, 0);
            // What the eraser paints (#858): the paper around it, the colours at its edge, or a colour
            RadioGroup choices = new RadioGroup(a);
            int[] names = new int[fills.length];
            for (int i = 0; i < fills.length; i++) names[i] = MarkupFill.PATCH.equals(fills[i]) ? R.string.scan_markup_fill_patch
                    : MarkupFill.EDGE.equals(fills[i]) ? R.string.scan_markup_fill_edge
                    : MarkupFill.COLOUR.equals(fills[i]) ? R.string.scan_markup_fill_colour : R.string.scan_markup_fill_paper;
            LinearLayout swatches = new LinearLayout(a);
            for (int i = 0; i < fills.length; i++) {
                RadioButton choice = new RadioButton(a);
                choice.setId(View.generateViewId());
                choice.setText(names[i]);
                choice.setChecked(fills[i].equals(fill[0]));
                final String value = fills[i];
                choice.setOnCheckedChangeListener((button, on) -> {
                    if (!on) return;
                    fill[0] = value;
                    swatches.setVisibility(MarkupFill.COLOUR.equals(value) ? View.VISIBLE : View.GONE);
                });
                choices.addView(choice);
            }
            panel.addView(choices);
            swatches.setVisibility(MarkupFill.COLOUR.equals(fill[0]) ? View.VISIBLE : View.GONE);
            panel.addView(swatches);
            TextView info = new TextView(a);
            SeekBar size = new SeekBar(a);
            size.setMax(31);
            size.setProgress(brushDp-1);
            Runnable describe = () -> info.setText(a.getString(R.string.scan_eraser_choice,
                    String.format(java.util.Locale.ROOT, "%06X", selection[0] & 0xffffff), size.getProgress()+1));
            for (int value : colors) {
                android.widget.Button swatch = new android.widget.Button(a);
                swatch.setContentDescription(a.getString(R.string.scan_eraser_choose, String.format(java.util.Locale.ROOT, "%06X", value & 0xffffff)));
                swatch.setBackgroundTintList(android.content.res.ColorStateList.valueOf(value));
                swatches.addView(swatch,new LinearLayout.LayoutParams(0,-2,1));
                swatch.setOnClickListener(v -> { selection[0]=value; describe.run(); });
            }
            panel.addView(info); panel.addView(size); describe.run();
            size.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                public void onStartTrackingTouch(SeekBar bar) {}
                public void onStopTrackingTouch(SeekBar bar) {}
                public void onProgressChanged(SeekBar bar,int value,boolean fromUser) { describe.run(); }
            });
            new android.app.AlertDialog.Builder(a).setTitle(getContext().getString(R.string.scan_caption_erase_settings)).setView(panel)
                    .setNegativeButton(getContext().getString(R.string.scan_caption_cancel),null).setPositiveButton(getContext().getString(R.string.scan_caption_apply),(d,b)->{
                        eraseColor=selection[0]; brushDp=size.getProgress()+1; eraseFill=fill[0];
                        a.getSharedPreferences(PREFS,android.content.Context.MODE_PRIVATE).edit()
                                .putString("erase_fill",eraseFill).putInt("erase_colour",eraseColor).putInt("erase_brush_dp",brushDp).apply();
                        if("eraseRect".equals(effect)||"whiteout".equals(effect))eraseTool("eraseRect".equals(effect));
                        applied.run();
                    }).show();
        }
        void rectangle(float endX,float endY) {
            float left = Math.min(anchorX,endX), right = Math.max(anchorX,endX);
            float top = Math.min(anchorY,endY), bottom = Math.max(anchorY,endY);
            active.points.clear();
            float[][] vertices = {{left,top}, {right,top}, {right,bottom}, {left,bottom}};
            for (float[] point : vertices) {
                point[0] = Math.max(0f,Math.min(1f,(point[0]-bounds.left)/bounds.width()));
                point[1] = Math.max(0f,Math.min(1f,(point[1]-bounds.top)/bounds.height()));
                inverse.mapPoints(point);
                active.points.add(point);
            }
        }
        public boolean onTouchEvent(MotionEvent e){
            int type=e.getActionMasked();float x=e.getX(),y=e.getY();
            if(type==MotionEvent.ACTION_DOWN)redoAtDown=new ArrayList<>(redo);
            if(type==MotionEvent.ACTION_POINTER_DOWN&&!gesture)startGesture(e);
            if(gesture)return gestureTouch(e);
            if(offPage){if(type==MotionEvent.ACTION_UP||type==MotionEvent.ACTION_CANCEL)offPage=false;return true;}
            // with Draw with stylus only (the app's setting), a finger moves the page and the stylus draws
            if(type==MotionEvent.ACTION_DOWN&&stylusOnly&&e.getToolType(0)!=MotionEvent.TOOL_TYPE_STYLUS&&placement==null){
                gesture=true;getParent().requestDisallowInterceptTouchEvent(true);return gestureTouch(e);
            }
            if(dropper!=null){
                if(type==MotionEvent.ACTION_DOWN)getParent().requestDisallowInterceptTouchEvent(true);
                float cx=Math.max(bounds.left,Math.min(bounds.right-1,x)),cy=Math.max(bounds.top,Math.min(bounds.bottom-1,y));
                int c=sample(cx,cy);
                if(c!=0){loupeColour=c;loupeX=cx;loupeY=cy;loupe=true;}
                if(type==MotionEvent.ACTION_UP){
                    MarkupColourSheet.Picked picked=dropper;dropper=null;loupe=false;
                    if(loupeColour!=0)picked.colour(loupeColour);
                    performClick();
                } else if(type==MotionEvent.ACTION_CANCEL){dropper=null;loupe=false;}
                invalidate();
                return true;
            }
            // a finger beside the fitted page draws nothing, but keeps the gesture so a second finger can pinch
            if(type==MotionEvent.ACTION_DOWN&&placement==null&&!bounds.contains(x,y)){offPage=true;return true;}
            if("pen".equals(effect)&&placement==null)return penTouch(e);
            if(("text".equals(effect)||"stamp".equals(effect)||"watermark".equals(effect))&&placement==null)return textTouch(e);
            if("shape".equals(effect)&&placement==null)return shapeTouch(e);
            if("remove".equals(effect)&&placement==null)return removeTouch(e);
            if(placing&&type!=MotionEvent.ACTION_DOWN){
                if(type==MotionEvent.ACTION_MOVE)return true;
                placing=false;
                if(type==MotionEvent.ACTION_UP&&placement!=null){placeSignature(x,y);if(changed!=null)changed.run();performClick();}
                return true;
            }
            if(type==MotionEvent.ACTION_DOWN){
                if(!bounds.contains(x,y))return false;
                // placed once the finger lifts, so a pinch to find the line does not drop it
                if(placement!=null){placing=true;return true;}
                anchorX=x; anchorY=y;
                float strokeWidth=width;
                if(effect.equals("whiteout"))strokeWidth=brushDp*getResources().getDisplayMetrics().density/Math.max(1f,Math.min(bounds.width(),bounds.height()));
                active=new Stroke(color,strokeWidth);active.effect=effect;
                if(effect.equals("whiteout")||effect.equals("eraseRect"))active.fill=eraseFill;
                else if(effect.equals("smudge"))active.fill=MarkupFill.BLUR;
                strokes.add(active);redo.clear();getParent().requestDisallowInterceptTouchEvent(true);
            } else if(active==null)return false;
            if(type==MotionEvent.ACTION_CANCEL){strokes.remove(active);active=null;invalidate();return true;}
            if(type==MotionEvent.ACTION_DOWN||type==MotionEvent.ACTION_MOVE||type==MotionEvent.ACTION_UP){
                if ("eraseRect".equals(active.effect)) rectangle(x,y);
                else {
                    for(int i=0;i<e.getHistorySize();i++)record(e.getHistoricalX(i),e.getHistoricalY(i));
                    record(x,y);
                }
                invalidate();
                if(type==MotionEvent.ACTION_UP){boolean engine=engineFill(active);active=null;if(engine)rebake();performClick();}
            }
            return true;
        }
        /** A shape follows the drag from where it began (#862); a tap draws nothing. */
        private boolean shapeTouch(MotionEvent e){
            int type=e.getActionMasked();float x=e.getX(),y=e.getY();
            if(type==MotionEvent.ACTION_DOWN){
                if(!bounds.contains(x,y))return false;
                active=new Stroke(color,0);active.effect="shape";active.style=shape;active.widthPt=penWidthPt;
                active.points.add(source(x,y));active.points.add(source(x,y));active.quarter=quarter(bounds,matrix);
                strokes.add(active);redo.clear();getParent().requestDisallowInterceptTouchEvent(true);
                invalidate();return true;
            }
            if(active==null)return false;
            if(type==MotionEvent.ACTION_CANCEL){strokes.remove(active);active=null;invalidate();return true;}
            active.points.set(1,source(x,y));
            if(type==MotionEvent.ACTION_UP){
                if(shapeParts(bounds,matrix,active).length==0)strokes.remove(active);
                active=null;if(changed!=null)changed.run();performClick();
            }
            invalidate();
            return true;
        }
        /** Remove marks (#864): every mark the drag comes near goes; the drag is one step to undo. */
        private boolean removeTouch(MotionEvent e){
            int type=e.getActionMasked();
            if(type==MotionEvent.ACTION_DOWN){
                if(!bounds.contains(e.getX(),e.getY()))return false;
                removing=new ArrayList<>();removingAt=new ArrayList<>();
                getParent().requestDisallowInterceptTouchEvent(true);
            } else if(removing==null)return false;
            float reach=14*getResources().getDisplayMetrics().density;
            boolean engine=false;
            for(int i=0;i<e.getHistorySize();i++)engine|=removeNear(e.getHistoricalX(i),e.getHistoricalY(i),reach);
            engine|=removeNear(e.getX(),e.getY(),reach);
            // any change to the list's order leaves the baked preview behind (#1009)
            if(!removing.isEmpty()&&(type==MotionEvent.ACTION_UP||type==MotionEvent.ACTION_CANCEL))engine=true;
            if(type==MotionEvent.ACTION_CANCEL){
                for(int k=removing.size()-1;k>=0;k--){Stroke s=removing.get(k);strokes.add(Math.min(removingAt.get(k),strokes.size()),s);}
                removing=null;
            } else if(type==MotionEvent.ACTION_UP){
                if(!removing.isEmpty()){
                    Stroke gone=new Stroke(0,0);gone.effect="none";gone.removed=removing;
                    gone.removedAt=new int[removingAt.size()];for(int k=0;k<gone.removedAt.length;k++)gone.removedAt[k]=removingAt.get(k);
                    strokes.add(gone);redo.clear();
                    if(changed!=null)changed.run();
                }
                removing=null;performClick();
            }
            if(engine)rebake();
            invalidate();
            return true;
        }
        /** Take away every mark within [reach] of (x, y); true when one of them was drawn by the engine. */
        private boolean removeNear(float x,float y,float reach){
            boolean engine=false;
            for(int i=strokes.size()-1;i>=0;i--){
                Stroke s=strokes.get(i);
                if(!touches(s,bounds,matrix,x,y,reach))continue;
                strokes.remove(i);removing.add(s);removingAt.add(i);engine|=engineFill(s);
            }
            return engine;
        }
        void undo(){
            if(strokes.isEmpty())return;
            Stroke s=strokes.remove(strokes.size()-1);
            if(s.replaces!=null)strokes.add(Math.min(s.replacedAt,strokes.size()),s.replaces);
            if(s.removed!=null)putBack(strokes,s);
            redo.add(s);rebake();invalidate();
        }
        void redo(){
            if(redo.isEmpty())return;
            Stroke s=redo.remove(redo.size()-1);
            if(s.replaces!=null)strokes.remove(s.replaces);
            if(s.removed!=null)for(Stroke r:s.removed)strokes.remove(r);
            strokes.add(s);rebake();invalidate();
        }
        /** [next] takes [old]'s place, so one undo brings [old] back where it was. */
        private void replace(Stroke old,Stroke next){
            next.replaces=old;next.replacedAt=Math.max(0,strokes.indexOf(old));
            strokes.remove(old);strokes.add(next);redo.clear();
            // the baked preview holds the old order; a moving box is baked once it is let go (#1009)
            if(next!=moving)rebake();
        }
        /** A move that did not finish: the box goes back where it was, and Redo keeps nothing of it (#1009). */
        private void putBackMoving(){
            if(moving==null)return;
            strokes.remove(moving);
            if(moving.replaces!=null)strokes.add(Math.min(moving.replacedAt,strokes.size()),moving.replaces);
            moving=null;rebake();invalidate();
        }
        private float[] source(float x,float y){
            float[] p={Math.max(0,Math.min(1,(x-bounds.left)/bounds.width())),Math.max(0,Math.min(1,(y-bounds.top)/bounds.height()))};
            inverse.mapPoints(p);return p;
        }
        private Stroke textCopy(Stroke s){
            Stroke c=new Stroke(s.color,0);c.effect=s.effect;c.text=s.text;c.size=s.size;c.angle=s.angle;c.alpha=s.alpha;c.quarter=s.quarter;c.points.add(s.points.get(0).clone());
            return c;
        }
        /** The text box under (x, y), the top one first, with a finger's room around it. */
        private Stroke textAt(float x,float y){
            float slop=12*getResources().getDisplayMetrics().density;Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
            for(int i=strokes.size()-1;i>=0;i--){
                Stroke s=strokes.get(i);
                if(!wordsMark(s))continue;
                if(wordsHit(bounds,matrix,s,paint,x,y,slop))return s;
            }
            return null;
        }
        /** Text (#861): a tap adds a box or opens the one under it; a drag moves it. */
        private boolean textTouch(MotionEvent e){
            int type=e.getActionMasked();float x=e.getX(),y=e.getY();
            if(type==MotionEvent.ACTION_DOWN){
                if(!bounds.contains(x,y))return false;
                grabbed=textAt(x,y);moving=null;moved=false;downX=x;downY=y;
                getParent().requestDisallowInterceptTouchEvent(true);
                return true;
            }
            if(type==MotionEvent.ACTION_MOVE&&grabbed!=null){
                if(!moved&&Math.hypot(x-downX,y-downY)>ViewConfiguration.get(getContext()).getScaledTouchSlop())moved=true;
                if(moved){
                    if(moving==null){
                        // the mark stays under the finger where it was taken, not centred on it
                        float[] centre=new float[2];matrix.mapPoints(centre,grabbed.points.get(0));
                        gripX=bounds.left+centre[0]*bounds.width()-downX;gripY=bounds.top+centre[1]*bounds.height()-downY;
                        moving=textCopy(grabbed);replace(grabbed,moving);
                    }
                    moving.points.set(0,source(x+gripX,y+gripY));invalidate();
                }
            } else if(type==MotionEvent.ACTION_UP){
                Stroke hit=grabbed;boolean wasMoved=moved;
                grabbed=null;moving=null;moved=false;
                if(wasMoved)rebake();
                if(!wasMoved){
                    if(hit!=null&&hit.effect.equals("stamp"))chooseStamp(hit);
                    else if(hit!=null&&watermark(hit))watermarkDialog(hit,null);
                    else if(hit!=null)editText(hit);
                    else if("stamp".equals(effect))placeStamp(x,y);
                    else if("watermark".equals(effect))watermarkDialog(null,source(x,y));
                    else addText(x,y);
                }
                if(changed!=null)changed.run();
                performClick();
            } else if(type==MotionEvent.ACTION_CANCEL){
                if(moving!=null){putBackMoving();redo.clear();redo.addAll(redoAtDown);}
                grabbed=null;moving=null;moved=false;
            }
            return true;
        }
        private void textDialog(String title,String value,int size,boolean removable,TextChosen chosen,Runnable remove){
            Context c=getContext();
            LinearLayout panel=new LinearLayout(c);panel.setOrientation(LinearLayout.VERTICAL);
            int pad=Math.round(20*getResources().getDisplayMetrics().density);panel.setPadding(pad,pad/2,pad,0);
            EditText field=new EditText(c);field.setText(value);field.setSelectAllOnFocus(true);field.setMinLines(1);field.setMaxLines(6);
            field.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE|android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
            panel.addView(field);
            RadioGroup sizes=new RadioGroup(c);sizes.setOrientation(RadioGroup.HORIZONTAL);
            int[] names={R.string.scan_markup_size_small,R.string.scan_markup_size_medium,R.string.scan_markup_size_large};
            final int[] pick={size};
            for(int i=0;i<3;i++){
                RadioButton b=new RadioButton(c);b.setId(View.generateViewId());b.setText(names[i]);b.setChecked(i==size);
                final int which=i;b.setOnCheckedChangeListener((v,on)->{if(on)pick[0]=which;});sizes.addView(b);
            }
            panel.addView(sizes);
            android.app.AlertDialog.Builder dialog=new android.app.AlertDialog.Builder(c).setTitle(title).setView(panel)
                    .setNegativeButton(c.getString(R.string.scan_caption_cancel),null)
                    .setPositiveButton(c.getString(R.string.scan_caption_ok),(d,w)->{
                        String text=field.getText().toString().trim();
                        if(!text.isEmpty())chosen.chosen(text,pick[0]);
                    });
            if(removable)dialog.setNeutralButton(c.getString(R.string.scan_markup_delete_text),(d,w)->remove.run());
            android.app.AlertDialog shown=dialog.show();
            field.requestFocus();
            if(shown.getWindow()!=null)shown.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
        }
        /**
         * Pick a stamp: the viewer's standard ones, today's date, or your own words; with [old], the
         * picked one takes its place (or Delete removes it); without, the next tap places it.
         */
        void chooseStamp(Stroke old){
            Context c=getContext();
            java.util.List<String> labels=new java.util.ArrayList<>(MarkupStamps.labels());
            String date=MarkupStamps.today(c);
            labels.add(date);
            labels.add(c.getString(R.string.scan_markup_stamp_own));
            final int own=labels.size()-1;
            StampChosen done=(words,size)->{
                if(old==null){stampWords=words;stampSize=size;Toast.makeText(c,c.getString(R.string.viewer_hint_stamp),Toast.LENGTH_SHORT).show();return;}
                Stroke next=textCopy(old);next.text=words;if(size!=sizeOf(old.size))next.size=TEXT_SIZES[size];next.color=keptColour(old);
                replace(old,next);invalidate();if(changed!=null)changed.run();
            };
            android.app.AlertDialog.Builder dialog=new android.app.AlertDialog.Builder(c)
                    .setTitle(c.getString(old==null?R.string.toolbar_stamp_choose:R.string.scan_markup_stamp_change))
                    .setItems(labels.toArray(new String[0]),(d,which)->{
                        int size=old==null?stampSize:sizeOf(old.size);
                        if(which==own)textDialog(c.getString(R.string.scan_markup_stamp_own),old==null?"":old.text,size,false,done::chosen,null);
                        else done.chosen(labels.get(which),size);
                    })
                    .setNegativeButton(c.getString(R.string.scan_caption_cancel),null);
            if(old!=null)dialog.setNeutralButton(c.getString(R.string.scan_markup_stamp_delete),(d,w)->{
                Stroke gone=new Stroke(old.color,0);gone.effect="none";
                replace(old,gone);invalidate();if(changed!=null)changed.run();
            });
            dialog.show();
        }
        /** A text box or stamp takes the tool's colour only when its own tool edits it (#1009). */
        private int keptColour(Stroke old){return PageInk.colourAfterEdit(old.effect,old.color,effect,color);}
        private static int sizeOf(float size){int at=1;for(int i=0;i<TEXT_SIZES.length;i++)if(Math.abs(TEXT_SIZES[i]-size)<1e-4f)at=i;return at;}
        private void placeStamp(float x,float y){
            if(stampWords==null){chooseStamp(null);return;}
            Stroke s=new Stroke(color,0);s.effect="stamp";s.text=stampWords;s.size=TEXT_SIZES[stampSize];s.points.add(source(x,y));s.quarter=quarter(bounds,matrix);
            strokes.add(s);redo.clear();invalidate();if(changed!=null)changed.run();
        }
        private void addText(float x,float y){
            float[] at=source(x,y);
            textDialog(getContext().getString(R.string.scan_markup_add_text),"",textSize,false,(text,size)->{
                Stroke s=new Stroke(color,0);s.effect="text";s.text=text;s.size=TEXT_SIZES[size];textSize=size;s.points.add(at);s.quarter=quarter(bounds,matrix);
                strokes.add(s);redo.clear();invalidate();if(changed!=null)changed.run();
            },null);
        }
        /** The Watermark tool chosen (#1043): the page's top watermark opens, or a new one is added at the page's centre. */
        void watermarkTool(){
            for(int i=strokes.size()-1;i>=0;i--)if(watermark(strokes.get(i))&&strokes.get(i).text!=null){watermarkDialog(strokes.get(i),null);return;}
            watermarkDialog(null,source(bounds.centerX(),bounds.centerY()));
        }
        /**
         * Add a watermark at [at] (a source point), or change or remove [old]: its words, how wide
         * across the page, how see-through, and diagonal or level.
         */
        void watermarkDialog(Stroke old,float[] at){
            Context c=getContext();float dp=getResources().getDisplayMetrics().density;
            LinearLayout panel=new LinearLayout(c);panel.setOrientation(LinearLayout.VERTICAL);
            int pad=Math.round(20*dp);panel.setPadding(pad,pad/2,pad,0);
            EditText field=new EditText(c);field.setText(old==null?"":old.text);field.setSelectAllOnFocus(true);field.setMinLines(1);field.setMaxLines(4);
            field.setHint(c.getString(R.string.scan_markup_watermark_hint));
            field.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE|android.text.InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS);
            panel.addView(field);
            RadioGroup sizes=new RadioGroup(c);sizes.setOrientation(RadioGroup.HORIZONTAL);
            int[] names={R.string.scan_markup_size_small,R.string.scan_markup_size_medium,R.string.scan_markup_size_large};
            final int[] pick={old==null?MarkupWatermark.FIT:MarkupWatermark.widthIndex(old.size)};
            for(int i=0;i<3;i++){
                RadioButton b=new RadioButton(c);b.setId(View.generateViewId());b.setText(names[i]);b.setChecked(i==pick[0]);
                final int which=i;b.setOnCheckedChangeListener((v,on)->{if(on)pick[0]=which;});sizes.addView(b);
            }
            panel.addView(sizes);
            TextView seeLabel=new TextView(c);seeLabel.setText(c.getString(R.string.scan_markup_watermark_opacity));seeLabel.setPadding(0,Math.round(8*dp),0,0);
            panel.addView(seeLabel);
            SeekBar opacity=new SeekBar(c);opacity.setMax(9);
            final float[] alpha={old==null?MarkupWatermark.OPACITY:old.alpha};
            opacity.setProgress(Math.max(0,Math.min(9,Math.round(alpha[0]*10)-1)));
            opacity.setContentDescription(c.getString(R.string.scan_markup_watermark_opacity));
            opacity.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
                public void onProgressChanged(SeekBar bar,int value,boolean user){alpha[0]=(value+1)/10f;}
                public void onStartTrackingTouch(SeekBar bar){}
                public void onStopTrackingTouch(SeekBar bar){}
            });
            panel.addView(opacity);
            // the turn, as shown now: diagonal (the engine's 45°) or level
            final float turnNow=old==null?0:old.angle-sourceTurn(bounds,matrix,old);
            CheckBox diagonal=new CheckBox(c);diagonal.setText(c.getString(R.string.scan_markup_watermark_diagonal));
            final boolean wasDiagonal=old==null||MarkupWatermark.diagonal(turnNow);
            diagonal.setChecked(wasDiagonal);
            panel.addView(diagonal);
            android.app.AlertDialog.Builder dialog=new android.app.AlertDialog.Builder(c)
                    .setTitle(c.getString(old==null?R.string.scan_markup_watermark_add:R.string.scan_markup_watermark_edit)).setView(panel)
                    .setNegativeButton(c.getString(R.string.scan_caption_cancel),null)
                    .setPositiveButton(c.getString(R.string.scan_caption_ok),(d,w)->{
                        String text=field.getText().toString().trim();
                        if(text.isEmpty())return;
                        Stroke next;
                        if(old==null){next=new Stroke(color,0);next.effect="watermark";next.points.add(at);}
                        else{next=textCopy(old);next.color=keptColour(old);}
                        next.text=text;next.size=MarkupWatermark.WIDTHS[pick[0]];next.alpha=alpha[0];
                        float turn=diagonal.isChecked()?MarkupWatermark.DIAGONAL:MarkupWatermark.LEVEL;
                        // left as it was: keep the mark's own turn (it may have turned with the page)
                        if(old!=null&&diagonal.isChecked()==wasDiagonal)next.angle=old.angle;
                        else next.angle=turn+sourceTurn(bounds,matrix,next);
                        if(old==null){strokes.add(next);redo.clear();}else replace(old,next);
                        MarkupWatermark.logged(old==null,text.length(),next.size,next.alpha,turn);
                        invalidate();if(changed!=null)changed.run();
                    });
            if(old!=null)dialog.setNeutralButton(c.getString(R.string.scan_markup_watermark_remove),(d,w)->{
                Stroke gone=new Stroke(old.color,0);gone.effect="none";
                replace(old,gone);MarkupWatermark.removed();invalidate();if(changed!=null)changed.run();
            });
            android.app.AlertDialog shown=dialog.show();
            field.requestFocus();
            if(shown.getWindow()!=null)shown.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
        }
        private void editText(Stroke old){
            int size=1;for(int i=0;i<TEXT_SIZES.length;i++)if(Math.abs(TEXT_SIZES[i]-old.size)<1e-4f)size=i;
            textDialog(getContext().getString(R.string.scan_markup_edit_text),old.text,size,true,(text,chosenSize)->{
                Stroke next=textCopy(old);next.text=text;if(chosenSize!=sizeOf(old.size))next.size=TEXT_SIZES[chosenSize];next.color=keptColour(old);
                replace(old,next);invalidate();if(changed!=null)changed.run();
            },()->{
                Stroke gone=new Stroke(old.color,0);gone.effect="none";
                replace(old,gone);invalidate();if(changed!=null)changed.run();
            });
        }
        /** A stroke of the app's pen engine (#856): every sample with its time and pressure goes to the pen model. */
        private boolean penTouch(MotionEvent e){
            int type=e.getActionMasked();
            float[] page=penPage(bounds);float perPt=bounds.width()/page[0];
            if(type==MotionEvent.ACTION_DOWN){
                if(!bounds.contains(e.getX(),e.getY()))return false;
                boolean stylus=e.getToolType(0)==MotionEvent.TOOL_TYPE_STYLUS;
                // the pen's own lean lays the brush's tip (#893), not the viewer's last stroke (#975)
                float[] lean=stylus?MarkupPen.downLean(e,0):new float[]{Float.NaN,Float.NaN};
                live=new MarkupPen.Live(getContext(),penStyle,color,penWidthPt,stylus,perPt/getResources().getDisplayMetrics().density,lean[0],lean[1]);
                redo.clear();getParent().requestDisallowInterceptTouchEvent(true);
            } else if(live==null)return false;
            if(type==MotionEvent.ACTION_CANCEL){live=null;invalidate();return true;}
            for(int i=0;i<e.getHistorySize();i++)
                live.add((e.getHistoricalX(i)-bounds.left)/perPt,(e.getHistoricalY(i)-bounds.top)/perPt,e.getHistoricalEventTime(i),e.getHistoricalPressure(i));
            live.add((e.getX()-bounds.left)/perPt,(e.getY()-bounds.top)/perPt,e.getEventTime(),e.getPressure());
            if(type==MotionEvent.ACTION_UP){
                live.finish();
                float[] xy=live.points();
                if(xy.length>=2){
                    Stroke s=new Stroke(color,0);s.effect="pen";s.style=penStyle;s.widthPt=penWidthPt;s.varies=live.varies();
                    s.scales=live.scales();s.densities=live.densities();s.nib=live.nib();
                    for(int i=0;i+1<xy.length;i+=2){
                        float[] q={xy[i]/page[0],xy[i+1]/page[1]};
                        inverse.mapPoints(q);s.points.add(q);
                    }
                    strokes.add(s);
                }
                live=null;performClick();
            }
            invalidate();
            return true;
        }
        private android.content.SharedPreferences signatures(ScanActivity a){return a.getSharedPreferences("local_signatures",android.content.Context.MODE_PRIVATE);}
        void saveSignature(ScanActivity a){
            if(strokes.size()<=initialCount){Toast.makeText(a,getContext().getString(R.string.scan_caption_draw_a_signature_first),Toast.LENGTH_SHORT).show();return;}
            try {
                List<Stroke> shaped=new ArrayList<>();RectF ext=new RectF();boolean first=true;
                for(Stroke item:strokes.subList(initialCount,strokes.size())){
                    Stroke copy=new Stroke(item.color,item.width);
                    for(float[] p:item.points){float[] q=p.clone();matrix.mapPoints(q);q[0]*=bitmap.getWidth();q[1]*=bitmap.getHeight();
                        if(first){ext.set(q[0],q[1],q[0],q[1]);first=false;}else{ext.left=Math.min(ext.left,q[0]);ext.right=Math.max(ext.right,q[0]);ext.top=Math.min(ext.top,q[1]);ext.bottom=Math.max(ext.bottom,q[1]);}copy.points.add(q);}
                    shaped.add(copy);
                }
                float span=Math.max(1,ext.width());for(Stroke line:shaped)for(float[] q:line.points){q[0]=(q[0]-ext.centerX())/span;q[1]=(q[1]-ext.centerY())/span;}
                String value=encode(shaped);a.input(getContext().getString(R.string.scan_caption_name_signature),getContext().getString(R.string.scan_caption_signature),name->{if(!name.trim().isEmpty())signatures(a).edit().putString(name.trim(),value).apply();});
            }catch(Exception error){a.error(error);}
        }
        void chooseSignature(ScanActivity a){
            String[] names=signatures(a).getAll().keySet().toArray(new String[0]);java.util.Arrays.sort(names);
            if(names.length==0){Toast.makeText(a,getContext().getString(R.string.scan_caption_save_a_signature_first),Toast.LENGTH_SHORT).show();return;}
            new android.app.AlertDialog.Builder(a).setTitle(getContext().getString(R.string.scan_caption_saved_signatures)).setItems(names,(d,i)->
                new android.app.AlertDialog.Builder(a).setTitle(getContext().getString(R.string.scan_caption_signature_size)).setItems(new String[]{getContext().getString(R.string.scan_caption_small),getContext().getString(R.string.scan_caption_medium),getContext().getString(R.string.scan_caption_large)},(dialog,size)->{
                    placement=decode(signatures(a).getString(names[i],"[]"));placeWidth=new float[]{.18f,.28f,.44f}[size];
                    Toast.makeText(a,getContext().getString(R.string.scan_caption_tap_the_page_to_place_your_signature),Toast.LENGTH_SHORT).show();
                }).show()).show();
        }
        void placeSignature(float x,float y){
            // near an edge the whole signature moves in: holding each point back flattened it
            float high=placeWidth*bounds.width()/bounds.height();
            RectF ext=new RectF(0,0,0,0);
            for(Stroke item:placement)for(float[] s:item.points)ext.union(s[0]*placeWidth,s[1]*high);
            float cx=inside((x-bounds.left)/bounds.width(),ext.left,ext.right),cy=inside((y-bounds.top)/bounds.height(),ext.top,ext.bottom);
            for(Stroke item:placement){Stroke copy=new Stroke(item.color,item.width);
                for(float[] s:item.points){float[] p={cx+s[0]*placeWidth,cy+s[1]*high};
                    p[0]=Math.max(0,Math.min(1,p[0]));p[1]=Math.max(0,Math.min(1,p[1]));inverse.mapPoints(p);copy.points.add(p);}strokes.add(copy);}
            placement=null;redo.clear();invalidate();
        }
        void record(float x,float y){
            float[] p={Math.max(0,Math.min(1,(x-bounds.left)/bounds.width())),Math.max(0,Math.min(1,(y-bounds.top)/bounds.height()))};
            inverse.mapPoints(p);
            if(!active.points.isEmpty()){float[] last=active.points.get(active.points.size()-1);if(Math.hypot(last[0]-p[0],last[1]-p[1])<.0008)return;}
            active.points.add(p);
        }
        public boolean performClick(){super.performClick();return true;}
    }
}
