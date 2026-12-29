package io.github.artcraftandroid.pdfcraft.scanner;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;

/** A4 page writer. Retains each selected JPEG's DCT stream and native pixel dimensions. */
final class PdfScanDocument {
    enum Size {
        ORIGINAL(1f), MEDIUM(.7f), SMALL(.5f), MICRO(.2f);
        final float scale;
        Size(float scale) { this.scale=scale; }
    }
    private final OutputStream output;
    private final long[] offsets;
    private long position;

    /** Told before page [page] of [pages] is read for its text. */
    interface Reading { void page(int page,int pages); }

    private PdfScanDocument(OutputStream out,int pages,int outline,int font) {
        output=out;
        // Catalog, page tree, three objects a page, the outline (#1043), the text's font (#1220),
        // then the document information.
        offsets=new long[4+3*pages+outline+font];
    }
    private void bytes(byte[] data) throws IOException {
        output.write(data); position+=data.length;
    }
    private void text(String value) throws IOException {
        bytes(value.getBytes(StandardCharsets.ISO_8859_1));
    }
    private void begin(int number) throws IOException {
        offsets[number]=position;
        text(number+" 0 obj\n");
    }
    private void object(int number,String content) throws IOException {
        begin(number); text(content+"\nendobj\n");
    }
    private void stream(int number,String dictionary,byte[] data) throws IOException {
        begin(number); text("<< "+dictionary+" /Length "+data.length+" >>\nstream\n");
        bytes(data); text("\nendstream\nendobj\n");
    }
    private void finish() throws IOException {
        long start=position;
        text("xref\n0 "+offsets.length+"\n0000000000 65535 f \n");
        for (int i=1;i<offsets.length;i++) {
            if (offsets[i]>9_999_999_999L) throw new IOException("PDF exceeds the classic xref limit");
            text(String.format(Locale.ROOT,"%010d 00000 n \n",offsets[i]));
        }
        text("trailer\n<< /Size "+offsets.length+" /Root 1 0 R /Info "+(offsets.length-1)+" 0 R >>\nstartxref\n"+start+"\n%%EOF\n");
    }
    private static final class Raster {
        final byte[] jpeg;
        final int width,height;
        Raster(byte[] jpeg,int width,int height) {
            this.jpeg=jpeg; this.width=width; this.height=height;
        }
        static Raster master(Store store,Store.Page page) throws IOException {
            byte[] cached=ProScanPageCache.unmodifiedMaster(store,page);
            if (cached!=null) {
                BitmapFactory.Options header=new BitmapFactory.Options(); header.inJustDecodeBounds=true;
                BitmapFactory.decodeByteArray(cached,0,cached.length,header);
                if (header.outWidth>0 && header.outHeight>0) return new Raster(cached,header.outWidth,header.outHeight);
            }
            // Original ordinary PDF images encode the enhanced pixels directly at quality 75.
            // Reopening the lower-quality editable-page JPEG quantizes the image twice.
            boolean regular = page.filter != 3
                    && !CaptureScenes.preserveSource(page.corners);
            Bitmap image = regular ? Images.renderRegularSave(store,page,page.batchRender)
                                        : Images.render(store,page,Integer.MAX_VALUE);
            try {
                return new Raster(PageQuantization.encode(image,75),image.getWidth(),image.getHeight());
            } finally { image.recycle(); }
        }
        Raster reduce(Size size) throws IOException {
            if (size==Size.ORIGINAL) return this;
            int w=Math.max(1,((int)(width*size.scale)) & ~3),h=Math.max(1,((int)(height*size.scale)) & ~3);
            Bitmap input=BitmapFactory.decodeByteArray(jpeg,0,jpeg.length);
            if (input==null) throw new IOException("Cannot open rendered JPEG for PDF compression");
            try {
                Bitmap reduced=PageJpeg.resize(input,w,h);
                try {
                    byte[] candidate=PageQuantization.encodeStandard(reduced,80);
                    return candidate.length<jpeg.length ? new Raster(candidate,w,h) : this;
                } finally { if (reduced!=input) reduced.recycle(); }
            } finally { input.recycle(); }
        }
    }
    /** The longer side a page is read for its text at, as Extract Text does. */
    private static final int READ_SIDE=2450;

    /**
     * Read [page]'s text from its picture for the text layer (#1220) and keep it with the page. A
     * page that cannot be read is saved without text: the PDF matters more.
     */
    private static void read(Store store,Store.Page page,byte[] jpeg,int number,OfflineOcr reader) {
        long started=android.os.SystemClock.elapsedRealtime();
        Throwable failed=null;
        int lines=0;
        try {
            BitmapFactory.Options options=new BitmapFactory.Options(); options.inJustDecodeBounds=true;
            BitmapFactory.decodeByteArray(jpeg,0,jpeg.length,options);
            int longest=Math.max(options.outWidth,options.outHeight);
            options.inJustDecodeBounds=false; options.inSampleSize=1;
            while (longest/(options.inSampleSize*2)>=READ_SIDE) options.inSampleSize*=2;
            Bitmap picture=BitmapFactory.decodeByteArray(jpeg,0,jpeg.length,options);
            if (picture==null) throw new IOException("Cannot open the page to read it");
            try {
                org.json.JSONObject result=reader.read(picture);
                page.ocr=result.getString("text"); page.ocrLayout=result.toString();
                lines=result.getJSONArray("lines").length();
            } finally { picture.recycle(); }
            store.text(page);
        } catch (Exception | OutOfMemoryError e) { failed=e; }
        ScanTextLayer.read(number,android.os.SystemClock.elapsedRealtime()-started,reader.language,page.ocr.length(),lines,failed);
    }

    static long write(Store store,List<Store.Page> pages,OutputStream out,Size size,Reading reading) throws IOException {
        if (pages.isEmpty()) throw new IOException("Add a page first");
        // Page titles (#1043) become the PDF's bookmarks, after the pages' objects.
        List<String> titles=new java.util.ArrayList<>();
        for (Store.Page p:pages) titles.add(PageTitles.clean(p.title));
        List<String> outline=PageTitles.outline(titles,3+3*pages.size(),i->3+i*3);
        // Pages already read bring their text along; with "Searchable PDFs" on, the others are read now.
        boolean offered=ScanTextLayer.offered(store.context), asked=ScanPreferences.searchablePdf(store.context);
        boolean text=asked || offered && pages.stream().anyMatch(p -> !p.ocr.isEmpty() && !p.ocrLayout.isEmpty());
        int fontAt=3+3*pages.size()+outline.size(), withText=0, readNow=0;
        OfflineOcr reader=null;
        PdfScanDocument pdf=new PdfScanDocument(out,pages.size(),outline.size(),text?ScanTextLayer.FONT_OBJECTS:0);
        try {
        pdf.text("%PDF-1.4\n%\u00e2\u00e3\u00cf\u00d3\n");
        pdf.object(1,"<< /Type /Catalog /Pages 2 0 R"+(outline.isEmpty()?"":" /Outlines "+(3+3*pages.size())+" 0 R")+" >>");
        StringBuilder kids=new StringBuilder();
        for (int i=0;i<pages.size();i++) kids.append(3+i*3).append(" 0 R ");
        pdf.object(2,"<< /Type /Pages /Count "+pages.size()+" /Kids [ "+kids+"] >>");
        long rasterBytes=0;
        for (int i=0;i<pages.size();i++) {
            Store.Page source=pages.get(i);
            Raster master=Raster.master(store,source), page=master.reduce(size);
            // a page read before, blank ones too, has its layout
            if (asked && (source.ocrLayout.isEmpty() || ScanTextLayer.outdated(source.ocrLayout,ScanPreferences.ocrLanguage(store.context)))) {
                if (reading!=null) reading.page(i+1,pages.size());
                if (reader==null) try { reader=new OfflineOcr(store.context); }
                catch (IOException | RuntimeException e) {
                    asked=false; ScanTextLayer.read(i+1,0,ScanPreferences.ocrLanguage(store.context),0,0,e);
                }
                if (reader!=null) { read(store,source,master.jpeg,i+1,reader); readNow++; }
            }
            rasterBytes+=page.jpeg.length;
            int id=3+i*3,w=page.width>page.height?842:595,h=w==842?595:842;
            // Keep the fitted page edge exact. Rounding a scale first can push an edge
            // across a renderer's device-pixel boundary, even below 0.0001 PDF points.
            boolean fitWidth=(float)w/page.width < (float)h/page.height;
            float bw=fitWidth ? w : (float)h*page.width/page.height;
            float bh=fitWidth ? (float)w*page.height/page.width : h;
            String layer=text && !source.ocr.isEmpty()
                    ? ScanTextLayer.content(ScanTextLayer.runs(source.ocrLayout),(w-bw)*.5f,(h-bh)*.5f,bw,bh) : "";
            if (!layer.isEmpty()) withText++;
            pdf.object(id,"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 "+w+" "+h+"] "+
                    "/Resources << /XObject << /PageImage "+(id+2)+" 0 R >>"+(layer.isEmpty()?"":" /Font << /"+ScanTextLayer.FONT+" "+fontAt+" 0 R >>")+" >> /Contents "+(id+1)+" 0 R >>");
            String draw=String.format(Locale.ROOT,"q\n1 0 0 1 %.5f %.5f cm\n%.5f 0 0 %.5f 0 0 cm\n/PageImage Do\nQ\n",
                    (w-bw)*.5f,(h-bh)*.5f,bw,bh);
            byte[] content=(draw+layer).getBytes(StandardCharsets.US_ASCII);
            if (layer.isEmpty()) pdf.stream(id+1,"",content);
            else pdf.stream(id+1,"/Filter /FlateDecode",ScanTextLayer.deflated(content));
            pdf.stream(id+2,"/Type /XObject /Subtype /Image /Width "+page.width+" /Height "+page.height+
                    " /ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /DCTDecode",page.jpeg);
        }
        for (int k=0;k<outline.size();k++) pdf.object(3+3*pages.size()+k,outline.get(k));
        if (text) {
            List<ScanTextLayer.Part> font=ScanTextLayer.font(fontAt,ScanTextLayer.program(store.context));
            for (int k=0;k<font.size();k++) {
                ScanTextLayer.Part part=font.get(k);
                if (part.data==null) pdf.object(fontAt+k,"<< "+part.dictionary+" >>");
                else pdf.stream(fontAt+k,part.dictionary,part.data);
            }
        }
        if (offered) ScanTextLayer.saved(pages.size(),withText,readNow,ScanPreferences.searchablePdf(store.context));
        PageTitles.saved(pages.size(),Math.max(0,outline.size()-1));
        // Names the draft the PDF was made from, so the viewer's Edit as scan reopens it (#877).
        pdf.object(pdf.offsets.length-1,"<< /"+ScanArchive.LINK_KEY+" ("+ScanArchive.link(store.context,pages.get(0).doc)+") >>");
        pdf.finish();
        return rasterBytes;
        } finally { if (reader!=null) reader.close(); }
    }
}
