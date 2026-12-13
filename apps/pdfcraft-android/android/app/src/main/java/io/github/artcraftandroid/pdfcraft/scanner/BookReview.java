package io.github.artcraftandroid.pdfcraft.scanner;

import io.github.artcraftandroid.pdfcraft.R;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.graphics.*;
import android.view.*;
import android.widget.*;
import java.io.File;
import java.io.IOException;
import java.util.concurrent.Executor;
import java.util.function.Consumer;

/** Two reviewed book leaves are bounded by three source-space separation lines. */
final class BookReview extends View {
    private static final int ACCENT = 0xff19bc9c;
    private final Bitmap preview;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Matrix display = new Matrix(), inverse = new Matrix();
    // Left top/bottom, binding top/bottom, right top/bottom, in working-image coordinates.
    private final float[] handles = new float[12];
    private BookSpread detected;
    private boolean movedFromPrint;
    private boolean adjusted;
    // The orientation used for the last explicit Auto request. Turning the view
    // alone never moves a guide in the source or changes the order of the leaves.
    private int splitTurns;
    private volatile int request;
    private int turns, dragging = -1;
    private final boolean edgeDrag;
    private float previousX, previousY, startX, startY;
    private Magnifier magnifier;

    private BookReview(Context context, Bitmap image) {
        super(context);
        preview=image;
        edgeDrag=BookScanFacts.options(context).getBookEdgeDrag();
        setContentDescription(getContext().getString(R.string.scan_caption_book_page_boundaries_drag_a_handle_to_adjust));
        reset();
    }

    static void show(Activity host, Bitmap preview, File source, Executor worker,
                     Consumer<String> accept, Runnable discard) {
        Dialog dialog=new Dialog(host,android.R.style.Theme_Material_NoActionBar);
        LinearLayout panel=new LinearLayout(host);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackgroundColor(0xff000000);
        BookReview review=new BookReview(host,preview);
        FrameLayout stage = new FrameLayout(host);
        stage.addView(review,new FrameLayout.LayoutParams(-1,-1));
        TextView back = new TextView(host);
        back.setText("←");
        back.setTextColor(0xffffffff);
        back.setTextSize(24);
        back.setGravity(Gravity.CENTER);
        back.setContentDescription(host.getString(R.string.scan_caption_back));
        back.setOnClickListener(v -> dialog.cancel());
        stage.addView(back,new FrameLayout.LayoutParams(review.dp(48), review.dp(48), Gravity.TOP|Gravity.START));
        panel.addView(stage,new LinearLayout.LayoutParams(-1,0,1));
        LinearLayout footer=new LinearLayout(host);
        footer.setGravity(Gravity.CENTER);
        footer.setBackgroundColor(0xff000000);
        footer.setPadding(review.dp(16),0,review.dp(16),0);
        panel.addView(footer,new LinearLayout.LayoutParams(-1,review.dp(60)));
        review.control(footer,"Left",()->review.rotate(-1));
        review.control(footer,"Right",()->review.rotate(1));
        review.control(footer,"Reset",()->{
            int selected=BookScanFacts.options(host).getBookTurnAuto()?review.turns:0;
            if(selected==0 && (review.splitTurns==0 || review.detected!=null)) review.reset();
            else review.estimate(host,dialog,source,worker,selected);
        });
        review.control(footer,"Done",()->{
            String recipe=review.recipe();
            dialog.dismiss();
            accept.accept(recipe);
        });
        dialog.setContentView(panel);
        dialog.setOnCancelListener(d->discard.run());
        dialog.setOnDismissListener(d->{
            review.request++;
            preview.recycle();
        });
        dialog.show();
        review.estimate(host,dialog,source,worker,0);
    }

    private void estimate(Activity host,Dialog dialog,File source,Executor worker,int basis){
        int ticket=++request;
        setGuides(null,basis);
        worker.execute(()->{
            if(ticket!=request)return;
            Bitmap full=null;
            try {
                full=Images.readPage(source,1200);
                if(basis!=0)full=Images.orientPage(full,basis);
                BookSpread pair=BookSpread.detect(host,full,true);
                if (pair!=null) host.runOnUiThread(()->{
                    if(!dialog.isShowing() || host.isDestroyed())return;
                    if(basis==0)detected=pair;
                    if(request==ticket && !adjusted && dragging<0) setGuides(pair,basis);
                });
            } catch(IOException | RuntimeException | LinkageError | OutOfMemoryError error) {
                android.util.Log.w("PdfCraftScan","Could not estimate book boundaries",error);
            } finally { if(full!=null)full.recycle(); }
        });
    }

    private int dp(float n){ return Math.round(n*getResources().getDisplayMetrics().density); }

    private void control(LinearLayout row,String label,Runnable action){
        LinearLayout button=new LinearLayout(getContext());
        button.setOrientation(LinearLayout.VERTICAL);
        button.setGravity(Gravity.CENTER);
        button.setContentDescription(label.equals("Done")?getContext().getString(R.string.scan_caption_use_both_pages):
                label.equals("Reset")?getContext().getString(R.string.scan_caption_auto):ScanCaption.label(getContext(),label));
        button.setOnClickListener(v -> action.run());
        boolean done=label.equals("Done");
        button.addView(new ToolbarIcon(getContext(),label),new LinearLayout.LayoutParams(dp(done?56:24),dp(done?32:24)));
        if (!done) {
            TextView caption=new TextView(getContext());
            caption.setText(label.equals("Reset")?getContext().getString(R.string.scan_caption_auto):ScanCaption.label(getContext(), label));
            caption.setTextColor(0xffffffff);
            caption.setTextSize(11);
            button.addView(caption);
        }
        row.addView(button,new LinearLayout.LayoutParams(0,-1,1));
    }

    private static final class ToolbarIcon extends View {
        private final String action;
        private final Path shape=new Path();
        private final Paint ink=new Paint(Paint.ANTI_ALIAS_FLAG);
        ToolbarIcon(Context context,String action) {super(context);this.action=action;}

        @Override protected void onDraw(Canvas c) {
            boolean confirm=action.equals("Done");
            c.save();
            c.scale(getWidth()/(confirm?56f:24f),getHeight()/(confirm?32f:24f));
            ink.setColor(0xffffffff);
            ink.setStyle(Paint.Style.STROKE);
            ink.setStrokeWidth(2.2f);
            if (confirm) {
                ink.setColor(0xff00b89b);
                ink.setStyle(Paint.Style.FILL);
                c.drawRoundRect(0,0,56,32,4,4,ink);
                ink.setColor(0xffffffff);
                ink.setStyle(Paint.Style.STROKE);
                shape.rewind();
                shape.moveTo(20,16); shape.lineTo(25,21); shape.lineTo(36,10);
                c.drawPath(shape,ink);
            } else if (action.equals("Reset")) {
                c.drawRect(3,3,21,21,ink);
                c.drawArc(7,6,17,17,180,180,false,ink);
                c.drawLine(7,11.5f,7,18,ink);
                c.drawLine(17,11.5f,17,18,ink);
                ink.setStyle(Paint.Style.FILL);
                for (int x=3;x<=21;x+=18) for (int y=3;y<=21;y+=18) c.drawCircle(x,y,1.6f,ink);
            } else {
                if (action.equals("Right")) c.scale(-1,1,12,12);
                c.drawArc(3,5,21,23,270,275,false,ink);
                ink.setStyle(Paint.Style.FILL);
                shape.rewind();
                shape.moveTo(5,5); shape.lineTo(12,0); shape.lineTo(12,10); shape.close();
                c.drawPath(shape,ink);
            }
            c.restore();
        }
    }

    private void rotate(int delta){
        turns=Math.floorMod(turns+delta,4);
        position();
        invalidate();
    }

    private void reset(){
        if(splitTurns!=0)request++;
        setGuides(detected,0);
    }

    private void setGuides(BookSpread proposal,int basis){
        movedFromPrint=proposal!=null && proposal.movedFromPrint;
        float[][] pair=proposal==null?null:proposal.pages;
        adjusted=false;
        splitTurns=basis;
        for(int side=0;side<3;side++){
            int i=4*side;
            handles[i]=handles[i+2]=side*.5f;
            handles[i+1]=0; handles[i+3]=1;
        }
        if(pair!=null){
            line(0,pair[0],0,6);
            line(1,pair[0],2,4);
            line(2,pair[1],2,4);
        }
        // Undo the thumbnail rotation point by point, retaining display order.
        // The existing drag, draw and full-resolution paths all use source coordinates.
        for(int r=0;r<basis;r++) {
            for(int i=0;i<handles.length;i+=2){
                float x=handles[i];
                handles[i]=handles[i+1];
                handles[i+1]=1f-x;
            }
        }
        invalidate();
    }

    private void line(int side,float[] quad,int top,int bottom){
        System.arraycopy(quad,top,handles,4*side,2);
        System.arraycopy(quad,bottom,handles,4*side+2,2);
    }

    private String recipe(){
        float[] record=new float[]{.5f,.5f,.5f,0,turns,1};
        if(splitTurns==0 && !adjusted && detected==null)return Images.encode(record);
        // Preserve the old format for manual edits and unchanged suggestions.
        boolean acceptedCorrection=movedFromPrint && !adjusted;
        float[] out=java.util.Arrays.copyOf(record,acceptedCorrection?24:splitTurns==0?22:23);
        // Preserve the split orientation for fallback even if the view turns again.
        if(out.length>=23)out[22]=splitTurns;
        if(acceptedCorrection)out[23]=1;
        // The reviewed layout serializes each neighboring pair of separation lines.
        // Both leaves share the reviewed binding even when the automatic estimates differed.
        for(int side=0;side<2;side++){
            int left=4*side;
            int[] offsets={left,left+4,left+6,left+2};
            for(int i=0;i<4;i++) {
                System.arraycopy(handles,offsets[i],out,6+8*side+2*i,2);
            }
        }
        return Images.encode(out);
    }

    private void position(){
        int w=preview.getWidth(),h=preview.getHeight();
        Matrix centered=new Matrix();
        centered.setRotate(90*turns,w*.5f,h*.5f);
        RectF rect=new RectF(0,0,w,h), rotated=new RectF();
        centered.mapRect(rotated,rect);
        Matrix fit=new Matrix();
        fit.setRectToRect(rotated,new RectF(dp(5),0,Math.max(dp(6),getWidth()-dp(5)), Math.max(1,getHeight())),Matrix.ScaleToFit.CENTER);
        display.setConcat(fit,centered);
        display.invert(inverse);
    }

    @Override protected void onSizeChanged(int w,int h,int oldW,int oldH){position();}

    private float[] screenHandles(){
        float[] result=handles.clone();
        for(int i=0;i<result.length;i+=2){
            result[i]*=preview.getWidth();
            result[i+1]*=preview.getHeight();
        }
        display.mapPoints(result);
        return result;
    }

    @Override protected void onDraw(Canvas canvas){
        canvas.drawColor(0xff000000);
        paint.setColor(0xffffffff);
        canvas.drawBitmap(preview,display,paint);
        float[] points=screenHandles();
        paint.setStrokeWidth(dp(2));
        for(int i=0;i<points.length;i+=4){
            paint.setColor(ACCENT);
            canvas.drawLine(points[i],points[i+1],points[i+2],points[i+3],paint);
            for(int j=i;j<=i+2;j+=2){
                paint.setColor(ACCENT);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(dp(1));
                canvas.drawCircle(points[j],points[j+1],dp(8.5f),paint);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(0xd9ffffff);
                canvas.drawCircle(points[j],points[j+1],dp(8),paint);
                paint.setStrokeWidth(dp(2));
            }
        }
    }

    @Override public boolean onTouchEvent(MotionEvent event){
        float x=event.getX(),y=event.getY();
        switch(event.getActionMasked()){
            case MotionEvent.ACTION_DOWN:
                float[] points=screenHandles();
                // Keep the original hit boxes. On a narrow preview more than one can match.
                float nearest=Float.POSITIVE_INFINITY;
                for(int i=0;i<points.length;i+=2){
                    if(x>=points[i]-100 && x<points[i]+100 && y>=points[i+1]-100 && y<points[i+1]+100){
                        float dx=x-points[i], dy=y-points[i+1];
                        float distance=dx*dx+dy*dy;
                        if(distance>=nearest)continue;
                        nearest=distance;
                        dragging=i;
                        if(!edgeDrag)break;
                    }
                }
                if(dragging<0)return false;
                previousX=x;
                previousY=y;
                startX=handles[dragging];
                startY=handles[dragging+1];
                getParent().requestDisallowInterceptTouchEvent(true);
                return true;
            case MotionEvent.ACTION_MOVE:
                if(dragging<0)return false;
                float[] point;
                if(edgeDrag){
                    // Map the displacement from touch-down, not the finger position. The
                    // finger may start beside the handle and slide past the image edge.
                    float[] delta={x-previousX,y-previousY};
                    inverse.mapVectors(delta);
                    float u=Math.max(0f,Math.min(1f,startX+delta[0]/preview.getWidth()));
                    float v=Math.max(0f,Math.min(1f,startY+delta[1]/preview.getHeight()));
                    if(u==handles[dragging] && v==handles[dragging+1])return true;
                    handles[dragging]=u;
                    handles[dragging+1]=v;
                    point=new float[]{u*preview.getWidth(),v*preview.getHeight()};
                    display.mapPoints(point);
                }else{
                    point=new float[]{handles[dragging]*preview.getWidth(),handles[dragging+1]*preview.getHeight()};
                    display.mapPoints(point);
                    point[0]+=x-previousX;
                    point[1]+=y-previousY;
                    previousX=x;
                    previousY=y;
                    float[] touch=point.clone();
                    inverse.mapPoints(touch);
                    if(touch[0]<0 || touch[0]>=preview.getWidth() || touch[1]<0 || touch[1]>=preview.getHeight())return true;
                    handles[dragging]=touch[0]/preview.getWidth();
                    handles[dragging+1]=touch[1]/preview.getHeight();
                }
                adjusted=true;
                if(magnifier==null)magnifier=new Magnifier(this);
                magnifier.show(point[0],point[1]);
                invalidate();
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                dragging=-1;
                if(magnifier!=null)magnifier.dismiss();
                getParent().requestDisallowInterceptTouchEvent(false);
                if(event.getActionMasked()==MotionEvent.ACTION_UP)performClick();
                return true;
            default:return false;
        }
    }

    @Override public boolean performClick(){super.performClick();return true;}

    @Override protected void onDetachedFromWindow(){
        if(magnifier!=null)magnifier.dismiss();
        super.onDetachedFromWindow();
    }
}
