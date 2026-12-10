package io.github.artcraftandroid.pdfcraft.scanner;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;
import org.json.JSONArray;
import org.json.JSONObject;

/** A document-page view for OCR lines whose original placement is available. */
final class OcrPagePreview extends View {
    private final JSONArray lines;
    private final RectF rect = new RectF();
    private final int pageWidth,pageHeight;
    private final Paint ink=new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);

    static OcrPagePreview from(Context context,Store.Page page) {
        if (page.ocr.isEmpty() || page.ocrLayout==null || page.ocrLayout.isEmpty()) return null;
        try {
            JSONObject o=new JSONObject(page.ocrLayout);
            JSONArray lines=o.optJSONArray("lines");
            int w=o.optInt("pageWidth"),h=o.optInt("pageHeight");
            if (w<1 || h<1 || lines==null || lines.length()==0) return null;
            return new OcrPagePreview(context,page.ocr,lines,w,h);
        } catch (org.json.JSONException e) { return null; }
    }
    private OcrPagePreview(Context c,String text,JSONArray lines,int w,int h) {
        super(c); this.lines=lines; pageWidth=w; pageHeight=h;
        setContentDescription(text); setBackgroundColor(Color.WHITE);
        ink.setColor(0xff212121);
    }
    @Override protected void onMeasure(int widthSpec,int heightSpec) {
        int width=MeasureSpec.getSize(widthSpec);
        setMeasuredDimension(width,resolveSize(Math.max(1,Math.round(width*(float)pageHeight/pageWidth)),heightSpec));
    }
    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        for(int i=0;i<lines.length();i++) {
            JSONObject line=lines.optJSONObject(i);
            if(line==null) continue;
            JSONArray box=line.optJSONArray("box");
            String text=line.optString("text").trim();
            if(box==null || box.length()!=4 || text.isEmpty()) continue;
            rect.set((float)box.optDouble(0)*getWidth(),(float)box.optDouble(1)*getHeight(),
                    (float)box.optDouble(2)*getWidth(),(float)box.optDouble(3)*getHeight());
            if(rect.isEmpty()) continue;
            ink.setTextSize(rect.height());
            float measured=ink.measureText(text);
            if(measured>rect.width()) ink.setTextSize(ink.getTextSize()*rect.width()/measured);
            float baseline=rect.centerY()-(ink.ascent()+ink.descent())*.5f;
            canvas.drawText(text,rect.left,baseline,ink);
        }
    }
}
