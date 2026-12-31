package io.github.artcraftandroid.pdfcraft.scanner;

import io.github.artcraftandroid.pdfcraft.AppLanguage;
import io.github.artcraftandroid.pdfcraft.R;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.*;
import android.hardware.camera2.*;
import android.hardware.camera2.params.MeteringRectangle;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.Image;
import android.media.ImageReader;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import android.util.Size;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.nio.ByteBuffer;
import java.util.*;

/** Local, portrait document camera. Batch files belong to this app's cache. */
public final class CameraActivity extends Activity {
    static final String EXTRA_BATCH_PATHS = "pdfcraft.scan.EXTRA_BATCH_PATHS";
    static final int RESULT_IMPORT_FILE = RESULT_FIRST_USER + 1;
    static final String EXTRA_EXTRACT_TEXT = "pdfcraft.scan.EXTRA_EXTRACT_TEXT";
    private static final int WHITE=0xfffafafa, INK=0xff000000, TEAL=0xff00ccbd;
    private final ArrayList<String> pages=new ArrayList<>();
    private final ArrayList<String> reviewedCorners=new ArrayList<>(), bookShapes=new ArrayList<>();
    private int scene=CaptureScenes.SINGLE;
    private String layout="portrait";
    private final BookTurn bookTurn = new BookTurn();
    private int bookGeneration;
    private Object outlineSession = new Object();
    private PartialPage portablePage = new PartialPage();
    private boolean outlinePending;
    private static final int SHUTTER_SAMPLE_MS = 550;
    // the book scene looks every 100 ms: pages lie still for about two seconds between turns
    private static final int BOOK_SAMPLE_MS = 100;
    private long nextBookOutline;
    // Scanner testing's "Book mode: the app's own networks take the photo" (#1113), read when the monitor resets
    private boolean bookNetworks=true;
    // The book sample and its networks run here, not on the UI thread (#1117); one sample at a time.
    private HandlerThread bookThread;
    private Handler bookWorker;
    private boolean bookPending, bookFailureLogged;
    private static final int DOCUMENT_PREVIEW_MS = 160;
    private static final int GUIDE_MAX_AGE_MS = 450;
    private long retryPreviewModelAt, latestPortableFrame;
    private HandlerThread previewModelThread;
    private Handler previewModelWorker;
    private boolean previewModelPending;
    private final Runnable expireGuide = this::expirePortableGuide;
    private long nextShutterSample;
    private int previewSamples, previewFound, previewHeld;
    private long previewWindow;
    private final TrackedPageOutline publicOutline = new TrackedPageOutline();
    private final Handler ui=new Handler(Looper.getMainLooper());
    private FrameLayout stage, recent;
    // Both activities run in the same process. Keep one small preview out of the Binder result.
    private static final android.util.LruCache<Uri, Bitmap> reviewHandoff = new android.util.LruCache<>(1);
    private Bitmap singleReview;
    private boolean singlePreviewPaused;
    private volatile Size captureViewport;

    static Bitmap takeReviewPreview(Uri output) {
        return reviewHandoff.remove(output);
    }
    private TextView recentCount, completeBatch, backBatch, importPhoto, importFile;
    private ImageView recentImage;
    private String latestThumbnail;
    private boolean modifyBatch;
    private LinearLayout modeStrip, scanCapsule;
    private HorizontalScrollView modeScroll;
    private TextView scanMode;
    private ImageView livePage;
    private HandlerThread liveThread;
    private Handler liveWorker;
    private boolean liveFilter, livePending;
    private int liveRevision;
    private long nextLiveAt;
    private int[] replacementLook;
    private boolean showCaptureCard, modelCameraBounds;
    private TextureView preview;
    private float[] captureGuide;
    private Guides guides;
    private TextView status, flash, batchButton, singleButton, cardButton, textButton, finishButton, shutter, hdButton;
    private Uri output;
    private CameraDevice camera;
    private CameraCaptureSession session;
    private CameraCharacteristics info;
    private String cameraId;
    private Surface surface;
    private ImageReader jpeg;
    private CaptureRequest.Builder repeating;
    private Size previewSize, imageSize;
    private List<Size> pictureChoices = Collections.emptyList();
    private static final String CAPTURE_SIZE = "keysetcapturesize";
    private HandlerThread ioThread;
    private Handler io;
    private long generation;
    private boolean resumed, opening, taking, saving, batch, delivered, grid, askedPermission;
    private int illumination;
    private float zoom = 1f;
    private boolean pinching;
    private boolean highQuality=true, idCard, extractText, autoCapture, volumeShutter;
    private final DocumentShutter autoShutter = new DocumentShutter();
    // #1212 live capture: Scanner testing switches, read on resume
    private boolean steadyShot, focusRelease, sharpPreview, outlineOnView, previewLogged;
    // the camera's latest focus and exposure states, written on [io] by the repeating request's results
    private volatile int lastAf=-1, lastAe=-1;
    private volatile long lastResultFrame=-1, triggerFrame=-1;
    private volatile boolean triggerPending;
    private ShotReadiness readiness;
    private long readinessStart, readinessGeneration;
    private boolean focusTriggered;
    private volatile float[] viewMatrix;
    private boolean bookFramePending;
    private final Runnable shotLoop=this::checkShot;
    private final Runnable releaseFocus=this::releaseTappedFocus;
    private final CameraCaptureSession.CaptureCallback stateWatch=new CameraCaptureSession.CaptureCallback(){
        @Override public void onCaptureCompleted(CameraCaptureSession s,CaptureRequest request,TotalCaptureResult result){
            Integer af=result.get(CaptureResult.CONTROL_AF_STATE),ae=result.get(CaptureResult.CONTROL_AE_STATE);
            lastAf=af==null?-1:af;lastAe=ae==null?-1:ae;lastResultFrame=result.getFrameNumber();
        }
    };
    /** A photo is being reviewed (crop or book dialog): the camera may reopen behind it, but takes nothing. */
    private boolean reviewing;
    /** The photo under review and the crop it was offered with, kept through the app being killed; null when none is. */
    private ReviewedShot reviewed;
    /** The camera was taken away while this screen stayed on: it is opened again when the screen is touched or comes back. */
    private boolean cameraLost;
    /** Auto capture takes each page once in a batch ([AutoOnce]). */
    private final AutoOnce autoOnce = new AutoOnce();
    private boolean onceEach;
    private final android.hardware.display.DisplayManager.DisplayListener turned=new android.hardware.display.DisplayManager.DisplayListener(){
        public void onDisplayAdded(int id){}
        public void onDisplayRemoved(int id){}
        // turning straight from one landscape side to the other changes no size
        public void onDisplayChanged(int id){transform();}
    };
    private int dp(float v){return (int)(v*getResources().getDisplayMetrics().density+.5f);}
    private TextView label(String text,int size,int color){
        TextView t=new TextView(this);t.setText(text);t.setTextSize(size);t.setTextColor(color);
        t.setGravity(Gravity.CENTER);t.setIncludeFontPadding(false);return t;
    }
    private TextView action(String title,String description,View.OnClickListener click){
        TextView v=label(title,15,WHITE);v.setContentDescription(description);
        android.util.TypedValue ripple=new android.util.TypedValue();
        getTheme().resolveAttribute(android.R.attr.selectableItemBackground,ripple,true);
        if(ripple.resourceId!=0)v.setBackgroundResource(ripple.resourceId);
        v.setMinimumHeight(dp(48));v.setPadding(dp(9),0,dp(9),0);v.setOnClickListener(click);return v;
    }
    private void weighted(LinearLayout bar,View v){bar.addView(v,new LinearLayout.LayoutParams(0,-1,1));}
    private void row(LinearLayout root,LinearLayout bar,int h){bar.setGravity(Gravity.CENTER);root.addView(bar,new LinearLayout.LayoutParams(-1,dp(h)));}
    /** The language chosen in Settings, on Android 10 to 12 (#1020). */
    @Override
    protected void attachBaseContext(Context base) {
      super.attachBaseContext(base);
      AppLanguage.apply(this, base);
    }

    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        output=getIntent().getParcelableExtra(MediaStore.EXTRA_OUTPUT);
        if(output==null){setResult(RESULT_CANCELED);finish();return;}
        android.content.SharedPreferences prefs=getSharedPreferences("camera_controls",MODE_PRIVATE);
        grid=prefs.getBoolean("grid",false);autoCapture=prefs.getBoolean("auto",false);
        volumeShutter=prefs.getBoolean("volume",true);highQuality=prefs.getBoolean("hd",true);
        illumination=prefs.getInt("flash",0);
        liveFilter=prefs.getBoolean("liveFilter",false);
        showCaptureCard=CameraCaptureDiagnostics.cardEnabled(this);
        modelCameraBounds=CameraCaptureDiagnostics.modelBounds(this);
        replacementLook=getIntent().getIntArrayExtra("replacementLook");
        if(state!=null){
            zoom=state.getFloat("zoom", 1f);
            scene=state.getInt("scene",CaptureScenes.SINGLE);layout=state.getString("cardLayout","portrait");
            ArrayList<String> savedCorners=state.getStringArrayList("reviewedCorners"),savedBooks=state.getStringArrayList("bookShapes");
            if(savedCorners!=null)reviewedCorners.addAll(savedCorners);
            if(savedBooks!=null)bookShapes.addAll(savedBooks);
            ArrayList<String> old=state.getStringArrayList("pages");
            // a photo that is gone takes its trim and book shape with it, or the next page would get them
            if(old!=null)for(int i=0,kept=0;i<old.size();i++){
                if(new File(old.get(i)).isFile()){pages.add(old.get(i));kept++;continue;}
                if(kept<reviewedCorners.size())reviewedCorners.remove(kept);
                if(kept<bookShapes.size())bookShapes.remove(kept);
            }
            reviewed=ReviewedShot.from(state);
            if(reviewed!=null)taking=reviewing=true;
            String recorded=state.getString("batchRecord");
            if(recorded!=null)record=CameraBatch.open(new File(getCacheDir(),"capture"),recorded);
            idCard=state.getBoolean("idCard");extractText=state.getBoolean("extractText");highQuality=state.getBoolean("hd",true);batch=state.getBoolean("batch");grid=state.getBoolean("grid");illumination=state.getInt("flash");
        }
        getSystemService(android.hardware.display.DisplayManager.class).registerDisplayListener(turned,ui);
        ioThread=new HandlerThread("pdfcraft-camera-io");ioThread.start();io=new Handler(ioThread.getLooper());
        getWindow().setStatusBarColor(INK);getWindow().setNavigationBarColor(INK);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);root.setBackgroundColor(INK);
        root.setOnApplyWindowInsetsListener((v,insets)->{
            v.setPadding(insets.getSystemWindowInsetLeft(),insets.getSystemWindowInsetTop(),insets.getSystemWindowInsetRight(),insets.getSystemWindowInsetBottom());
            return insets.consumeSystemWindowInsets();
        });
        LinearLayout top=new LinearLayout(this);row(root,top,48);
        top.addView(icon("close","",CameraActivity.this.getString(R.string.scan_caption_close_camera),v->onBackPressed()),new LinearLayout.LayoutParams(dp(50),-1));
        top.addView(new View(this),new LinearLayout.LayoutParams(0,1,1));
        flash=icon("flash","",CameraActivity.this.getString(R.string.scan_caption_change_flash_mode),v->{illumination=(illumination+1)%3;savePrefs();refreshControls();repeat();});
        top.addView(flash,new LinearLayout.LayoutParams(dp(52),-1));
        top.addView(icon("filter","",getString(R.string.scan_caption_filter),this::filterMenu),
                new LinearLayout.LayoutParams(dp(48),-1));
        hdButton=icon("hd","",CameraActivity.this.getString(R.string.scan_caption_toggle_high_quality_jpeg),v->{highQuality=!highQuality;savePrefs();refreshControls();toast(highQuality?CameraActivity.this.getString(R.string.scan_caption_high_quality_jpeg):CameraActivity.this.getString(R.string.scan_caption_standard_quality_jpeg));});
        top.addView(hdButton,new LinearLayout.LayoutParams(dp(52),-1));
        top.addView(icon("more","",CameraActivity.this.getString(R.string.scan_caption_more_camera_settings),this::settings),new LinearLayout.LayoutParams(dp(46),-1));
        stage=new FrameLayout(this);stage.setBackgroundColor(0xff000000);root.addView(stage,new LinearLayout.LayoutParams(-1,0,1));
        preview=new TextureView(this);stage.addView(preview,new FrameLayout.LayoutParams(-1,-1));guides=new Guides(this);
        stage.addView(guides,new FrameLayout.LayoutParams(-1,-1));
        ScaleGestureDetector scale = new ScaleGestureDetector(this,
            new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                @Override public boolean onScale(ScaleGestureDetector gesture) {
                    setZoom(zoom * gesture.getScaleFactor());
                    return true;
                }
            });
        guides.setOnTouchListener((v, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN) pinching = false;
            if (event.getPointerCount() > 1) pinching = true;
            scale.onTouchEvent(event);
            if (event.getActionMasked() == MotionEvent.ACTION_UP && !pinching)
                focus(event.getX(), event.getY());
            return true;
        });
        status=label(CameraActivity.this.getString(R.string.scan_caption_opening_camera),14,WHITE);status.setPadding(dp(14),0,dp(14),0);status.setBackgroundColor(0xaa131a19);
        FrameLayout.LayoutParams hint=new FrameLayout.LayoutParams(-2,dp(36),Gravity.BOTTOM|Gravity.CENTER_HORIZONTAL);
        stage.addView(status,hint);
        livePage = new ImageView(this);
        livePage.setScaleType(ImageView.ScaleType.FIT_CENTER);
        livePage.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        FrameLayout.LayoutParams tile=new FrameLayout.LayoutParams(dp(84),dp(112),Gravity.TOP|Gravity.END);
        tile.topMargin=dp(10);tile.setMarginEnd(dp(12));stage.addView(livePage,tile);

        scanCapsule=new LinearLayout(this);
        scanCapsule.setBackground(pill(0xe6272727));scanCapsule.setPadding(dp(3),dp(3),dp(3),dp(3));
        singleButton=mode(getString(R.string.scan_caption_single),()->selectMode(CaptureScenes.SINGLE));
        batchButton=mode(getString(R.string.scan_caption_batch),()->selectMode(CaptureScenes.BATCH));
        for(TextView button:new TextView[]{singleButton,batchButton})
            scanCapsule.addView(button,new LinearLayout.LayoutParams(0,-1,1));
        FrameLayout.LayoutParams capsule=new FrameLayout.LayoutParams(dp(172),dp(48),Gravity.BOTTOM|Gravity.CENTER_HORIZONTAL);
        capsule.bottomMargin=dp(6);stage.addView(scanCapsule,capsule);

        modeScroll=new HorizontalScrollView(this);modeScroll.setHorizontalScrollBarEnabled(false);
        root.addView(modeScroll,new LinearLayout.LayoutParams(-1,dp(44)));
        modeStrip=new LinearLayout(this);modeStrip.setGravity(Gravity.CENTER_VERTICAL);modeScroll.addView(modeStrip);
        textButton=mode(getString(R.string.scan_caption_extract_text),()->selectMode(CaptureScenes.TEXT));
        scanMode=mode(getString(R.string.scan_caption_scan),()->{if(!standardScan())selectMode(CaptureScenes.SINGLE);});
        cardButton=mode(getString(R.string.scan_caption_id_cards),()->selectMode(CaptureScenes.CARD));
        textButton.setTag(CaptureScenes.TEXT);scanMode.setTag(CaptureScenes.SINGLE);cardButton.setTag(CaptureScenes.CARD);
        modeStrip.addView(textButton);modeStrip.addView(scanMode);modeStrip.addView(cardButton);
        for(int n=CaptureScenes.BOOK;n<CaptureScenes.NAMES.length;n++){final int type=n;TextView item=mode(ScanCaption.label(this, CaptureScenes.NAMES[n]),()->selectMode(type));item.setTag(type);modeStrip.addView(item);}
        modeScroll.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{
            if(r-l!=or-ol){int pad=(r-l)/2;modeStrip.setPadding(pad,0,pad,0);}
        });
        modeStrip.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->centerMode());

        LinearLayout bottom=new LinearLayout(this);row(root,bottom,78);
        LinearLayout left=new LinearLayout(this),right=new LinearLayout(this);
        weighted(bottom,left);
        finishButton=icon("features",getString(R.string.scan_caption_all_features),getString(R.string.scan_caption_all_scanning_features),v->{if(!pages.isEmpty())complete();else features();});
        weighted(left,finishButton);
        backBatch=action("‹",getString(R.string.scan_caption_back),v->onBackPressed());
        weighted(left,backBatch);
        shutter=icon("shutter","",getString(R.string.scan_caption_take_a_document_photo),v->capture());
        bottom.addView(shutter,new LinearLayout.LayoutParams(dp(74),-1));
        weighted(bottom,right);
        completeBatch=action(getString(R.string.scan_caption_complete),getString(R.string.scan_caption_complete_batch),v->{modifyBatch=false;complete();});
        weighted(right,completeBatch);
        importPhoto=icon("gallery",getString(R.string.scan_caption_import_images),getString(R.string.scan_caption_import_images_from_gallery),v->selectImport(RESULT_FIRST_USER));
        importFile=icon("file",getString(R.string.scan_caption_import_files),getString(R.string.scan_caption_import_a_pdf_document),v->selectImport(RESULT_IMPORT_FILE));
        weighted(right,importPhoto);
        weighted(right,importFile);
        recent=new FrameLayout(this);
        recent.setBackgroundColor(0xdd222222);
        recent.setOnClickListener(v->{
            if (!taking && !saving && !pages.isEmpty()) {
                modifyBatch=true;
                complete();
            }
        });
        recentImage=new ImageView(this);
        recentImage.setScaleType(ImageView.ScaleType.FIT_CENTER);
        recent.addView(recentImage,new FrameLayout.LayoutParams(-1,dp(66)));
        recentCount=label("",13,WHITE);
        recentCount.setBackgroundColor(TEAL);
        recent.addView(recentCount,new FrameLayout.LayoutParams(dp(24),dp(22),Gravity.TOP|Gravity.END));
        recent.addView(label(CameraActivity.this.getString(R.string.scan_caption_modify),13,WHITE),new FrameLayout.LayoutParams(-1,dp(26),Gravity.BOTTOM));
        FrameLayout.LayoutParams recentArea=new FrameLayout.LayoutParams(dp(74),dp(92),Gravity.BOTTOM|Gravity.END);
        recentArea.setMarginEnd(dp(18));
        recentArea.bottomMargin=dp(10);
        stage.addView(recent,recentArea);
        refreshControls();setContentView(root);
        if(reviewed!=null){
            final ReviewedShot waiting=reviewed;final long g=generation;
            LiveCapture.reviewRestored(pages.size());
            io.post(()->reviewShot(waiting.getPhoto(),g,waiting.getCrop()));
        }
        preview.setSurfaceTextureListener(new TextureView.SurfaceTextureListener(){
            public void onSurfaceTextureAvailable(SurfaceTexture t,int w,int h){open();}
            public void onSurfaceTextureSizeChanged(SurfaceTexture t,int w,int h){transform();}
            public boolean onSurfaceTextureDestroyed(SurfaceTexture t){closeCamera();return true;}
            public void onSurfaceTextureUpdated(SurfaceTexture t){}
        });
    }
    private void refreshControls(){
        if(batchButton==null||flash==null||shutter==null)return;
        flash.setContentDescription(illumination==2?CameraActivity.this.getString(R.string.scan_caption_torch_on):illumination==1?CameraActivity.this.getString(R.string.scan_caption_flash_auto):CameraActivity.this.getString(R.string.scan_caption_flash_off));flash.invalidate();
        flash.setEnabled(info!=null&&Boolean.TRUE.equals(info.get(CameraCharacteristics.FLASH_INFO_AVAILABLE)));
        flash.setAlpha(flash.isEnabled()?1f:.45f);
        hdButton.setContentDescription(highQuality?CameraActivity.this.getString(R.string.scan_caption_high_quality_jpeg_on):CameraActivity.this.getString(R.string.scan_caption_high_quality_jpeg_off));hdButton.invalidate();
        boolean hasBatch=scene==CaptureScenes.BATCH && !pages.isEmpty();
        boolean showSwitch=standardScan() && !hasBatch && !getIntent().getBooleanExtra("replacePage",false);
        scanCapsule.setVisibility(showSwitch?View.VISIBLE:View.GONE);
        for(TextView button:new TextView[]{singleButton,batchButton}){
            boolean selected=(button==batchButton)==batch;
            button.setSelected(selected);button.setBackground(selected?pill(0xff555555):null);
        }
        FrameLayout.LayoutParams hint=(FrameLayout.LayoutParams)status.getLayoutParams();
        int margin=dp(showSwitch?59:12);
        if(hint.bottomMargin!=margin){hint.bottomMargin=margin;status.setLayoutParams(hint);}
        for(int i=0;i<modeStrip.getChildCount();i++){
            TextView tab=(TextView)modeStrip.getChildAt(i);
            boolean selected=tab==scanMode?standardScan():(Integer)tab.getTag()==scene;
            tab.setSelected(selected);
            tab.setTextColor(selected?TEAL:WHITE);
            tab.setVisibility(hasBatch&&!selected?View.GONE:View.VISIBLE);
        }
        finishButton.setText(pages.isEmpty()?getString(R.string.scan_caption_all_features):getString(R.string.scan_caption_done_count,pages.size()));finishButton.setContentDescription(finishButton.getText());
        for (View v : new View[]{finishButton,importPhoto,importFile}) v.setVisibility(hasBatch?View.GONE:View.VISIBLE);
        for (View v : new View[]{recent,completeBatch,backBatch}) {
            v.setVisibility(hasBatch?View.VISIBLE:View.GONE);
            v.setEnabled(!taking&&!saving);
        }
        if (hasBatch) {
            recentCount.setText(Integer.toString(pages.size()));
            recent.setContentDescription(CameraActivity.this.getString(R.string.scan_caption_modify_page, pages.size()));
            String last=pages.get(pages.size()-1);
            if (!last.equals(latestThumbnail)) {
                latestThumbnail=last;
                io.post(()->{
                    try {
                        Bitmap thumb=Images.readPage(new File(last),192);
                        ui.post(()->{
                            if (!isDestroyed() && last.equals(latestThumbnail)) recentImage.setImageBitmap(thumb);
                            else thumb.recycle();
                        });
                    } catch (IOException ignored) {}
                });
            }
        }
        finishButton.setEnabled(!taking&&!saving);finishButton.invalidate();
        shutter.setEnabled(session!=null&&!taking&&!saving);shutter.setAlpha(shutter.isEnabled()?1f:.45f);
    }
    private boolean standardScan(){return scene==CaptureScenes.SINGLE||scene==CaptureScenes.BATCH;}
    private android.graphics.drawable.GradientDrawable pill(int color){
        android.graphics.drawable.GradientDrawable shape=new android.graphics.drawable.GradientDrawable();
        shape.setColor(color);shape.setCornerRadius(dp(32));return shape;
    }
    private void centerMode(){
        for(int i=0;i<modeStrip.getChildCount();i++){
            View item=modeStrip.getChildAt(i);
            if(item.isSelected()){modeScroll.scrollTo(item.getLeft()+(item.getWidth()-modeScroll.getWidth())/2,0);return;}
        }
    }
    private TextView mode(String text,Runnable r){TextView v=action(text,CameraActivity.this.getString(R.string.scan_caption_mode_name, text),w->r.run());v.setTextSize(14);return v;}
    private void selectMode(int mode){
        if(taking||saving||getIntent().getBooleanExtra("replacePage",false))return;
        if(!pages.isEmpty()){toast(CameraActivity.this.getString(R.string.scan_caption_tap_done_to_finish_the_current_batch_first));return;}
        scene=mode;idCard=mode==CaptureScenes.CARD;extractText=mode==CaptureScenes.TEXT;
        batch=mode==CaptureScenes.BATCH||idCard||mode==CaptureScenes.BOOK||mode==CaptureScenes.SLIDES||mode==CaptureScenes.BOARD;
        resetBookMonitor();
        if(idCard)new AlertDialog.Builder(this).setTitle(CameraActivity.this.getString(R.string.scan_caption_id_card_layout)).setItems(new String[]{CameraActivity.this.getString(R.string.scan_caption_portrait_sheet),CameraActivity.this.getString(R.string.scan_caption_landscape_sheet)},(d,n)->layout=n==0?"portrait":"landscape").show();
        status.setText(ScanCaption.label(CameraActivity.this, CaptureScenes.NAMES[mode]));
        resetLivePreview();guides.invalidate();refreshControls();centerMode();
        if(idCard)status.setText(CameraActivity.this.getString(R.string.scan_caption_frame_the_front_then_the_back));
        if(mode==CaptureScenes.BOARD)toast(CameraActivity.this.getString(R.string.scan_caption_whiteboard_saves_the_cropped_page_in_its_original_colors_offline));
    }
    private void savePrefs(){
        getSharedPreferences("camera_controls",MODE_PRIVATE).edit().putBoolean("grid",grid).putBoolean("auto",autoCapture)
            .putBoolean("volume",volumeShutter).putBoolean("hd",highQuality).putInt("flash",illumination).apply();
    }
    @Override public boolean onKeyDown(int key,KeyEvent event){
        if(volumeShutter&&(key==KeyEvent.KEYCODE_VOLUME_UP||key==KeyEvent.KEYCODE_VOLUME_DOWN)){
            if(event.getRepeatCount()==0)capture();return true;
        }return super.onKeyDown(key,event);
    }
    @Override public boolean onKeyUp(int key,KeyEvent event){
        if(volumeShutter&&(key==KeyEvent.KEYCODE_VOLUME_UP||key==KeyEvent.KEYCODE_VOLUME_DOWN))return true;
        return super.onKeyUp(key,event);
    }
    private void selectImport(int result){
        if(taking||saving)return;
        if(!pages.isEmpty()){toast(CameraActivity.this.getString(R.string.scan_caption_finish_this_batch_before_importing));return;}
        setResult(result,new Intent().putExtra(CaptureScenes.EXTRA_MODE,scene));finish();
    }
    private void features(){
        new AlertDialog.Builder(this).setTitle(CameraActivity.this.getString(R.string.scan_caption_scan_tools))
            .setItems(new String[]{CameraActivity.this.getString(R.string.scan_caption_single_page),CameraActivity.this.getString(R.string.scan_caption_batch_scan),CameraActivity.this.getString(R.string.scan_caption_id_cards_alt),CameraActivity.this.getString(R.string.scan_caption_extract_text_alt),CameraActivity.this.getString(R.string.scan_caption_book),CameraActivity.this.getString(R.string.scan_caption_whiteboard),CameraActivity.this.getString(R.string.scan_caption_slides),CameraActivity.this.getString(R.string.scan_caption_certificate),CameraActivity.this.getString(R.string.scan_caption_import_images_alt),CameraActivity.this.getString(R.string.scan_caption_import_pdf)},
            (dialog,i)->{if(i<CaptureScenes.NAMES.length)selectMode(i);else selectImport(i==8?RESULT_FIRST_USER:RESULT_IMPORT_FILE);}).show();
    }
    private void settings(View anchor){
        PopupMenu menu=new PopupMenu(this,anchor);
        if (maximumZoom() > 1f) menu.getMenu().add(CameraActivity.this.getString(R.string.scan_caption_zoom)).setOnMenuItemClickListener(item -> {
            showZoom();
            return true;
        });
        menu.getMenu().add(autoCapture?CameraActivity.this.getString(R.string.scan_caption_turn_off_auto_capture):CameraActivity.this.getString(R.string.scan_caption_auto_capture_steady_documents)).setOnMenuItemClickListener(i->{
            autoCapture=!autoCapture;autoOnce.clear();resetBookMonitor();savePrefs();
            toast(autoCapture?CameraActivity.this.getString(R.string.scan_caption_hold_a_detected_page_steady_to_capture):CameraActivity.this.getString(R.string.scan_caption_auto_capture_off));return true;});
        menu.getMenu().add(volumeShutter?CameraActivity.this.getString(R.string.scan_caption_turn_off_volume_shutter):CameraActivity.this.getString(R.string.scan_caption_use_volume_keys_as_shutter)).setOnMenuItemClickListener(i->{volumeShutter=!volumeShutter;savePrefs();return true;});
        if (!pictureChoices.isEmpty() && !frontFacing())
            menu.getMenu().add(CameraActivity.this.getString(R.string.scan_caption_capture_resolution)).setOnMenuItemClickListener(item -> {
                showCaptureResolution();
                return true;
            });
        menu.getMenu().add(grid?CameraActivity.this.getString(R.string.scan_caption_hide_grid):CameraActivity.this.getString(R.string.scan_caption_show_grid)).setOnMenuItemClickListener(i->{grid=!grid;savePrefs();guides.invalidate();return true;});
        menu.getMenu().add(highQuality?CameraActivity.this.getString(R.string.scan_caption_use_standard_jpeg_quality):CameraActivity.this.getString(R.string.scan_caption_use_high_jpeg_quality)).setOnMenuItemClickListener(i->{highQuality=!highQuality;savePrefs();refreshControls();return true;});
        menu.show();
    }
    private TextView icon(String key,String caption,String description,View.OnClickListener listener){
        CameraButton btn=new CameraButton(this,key);btn.setText(caption);btn.setContentDescription(description);
        btn.setFocusable(true);btn.setOnClickListener(listener);return btn;
    }
    private final class CameraButton extends TextView {
        private final String key;
        private final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        CameraButton(Context c,String key){super(c);this.key=key;setTextColor(WHITE);setGravity(Gravity.CENTER);}
        /** The app's line icon (#1089), 22 dp wide around the button's centre; teal while pressed. */
        private final java.util.HashMap<String,LineIcon> icons=new java.util.HashMap<>();
        private void icon(Canvas c,String name,int color){
            int tint=isPressed()?TEAL:color;
            LineIcon d=icons.computeIfAbsent(name+tint,k->{LineIcon made=new LineIcon(name,tint);made.setBounds(-11,-11,11,11);return made;});
            d.draw(c);
        }
        @Override protected void onDraw(Canvas c){
            String caption=getText().toString();String glyph=key.equals("features")&&!pages.isEmpty()?"done":key;
            float center=getWidth()/2f,cy=getHeight()/2f-(caption.isEmpty()?0:dp(9));
            c.save();c.translate(center,cy);float s=getResources().getDisplayMetrics().density;c.scale(s,s);
            p.setColor(isPressed()?TEAL:WHITE);p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(2);p.setStrokeCap(Paint.Cap.ROUND);p.setStrokeJoin(Paint.Join.ROUND);
            switch(glyph){
                case "shutter":
                    p.setStrokeWidth(3);p.setColor(TEAL);c.drawCircle(0,0,29,p);p.setStyle(Paint.Style.FILL);p.setColor(0xfff4f4f4);c.drawCircle(0,0,23,p);break;
                case "close":icon(c,"x",WHITE);break;
                case "flash":icon(c,illumination==0?"zap-off":"zap",illumination==0?WHITE:TEAL);break;
                case "filter":icon(c,"wand-sparkles",WHITE);break;
                case "hd":
                    p.setStyle(Paint.Style.FILL);p.setColor(highQuality?WHITE:0xff818181);c.drawRoundRect(-9,-6,9,6,2,2,p);
                    p.setColor(INK);p.setTextSize(8);p.setTypeface(Typeface.DEFAULT_BOLD);p.setTextAlign(Paint.Align.CENTER);c.drawText("HD",0,3,p);break;
                case "more":icon(c,"ellipsis-vertical",WHITE);break;
                case "features":icon(c,"layout-grid",WHITE);break;
                case "done":icon(c,"check",TEAL);break;
                case "gallery":icon(c,"image",WHITE);break;
                case "file":icon(c,"folder-open",WHITE);break;
            }
            c.restore();if(!caption.isEmpty()){p.setColor(WHITE);p.setTypeface(Typeface.DEFAULT);p.setStyle(Paint.Style.FILL);p.setTextSize(dp(11));p.setTextAlign(Paint.Align.CENTER);c.drawText(caption,center,cy+dp(24),p);}
        }
    }
    private void toast(String s){Toast.makeText(this,s,Toast.LENGTH_SHORT).show();}
    @Override public void onRequestPermissionsResult(int code,String[] permissions,int[] grants){
        super.onRequestPermissionsResult(code,permissions,grants);
        if(code==12){if(grants.length>0&&grants[0]==PackageManager.PERMISSION_GRANTED)open();
            else if(status!=null)status.setText(CameraActivity.this.getString(R.string.scan_caption_camera_permission_is_required_gallery_is_available));}
    }
    @Override protected void onResume(){
        super.onResume();
        framesOffUi=CameraFrames.offUi(this);
        steadyShot=LiveCapture.steadyShot(this);
        focusRelease=LiveCapture.focusRelease(this);
        sharpPreview=LiveCapture.sharpPreview(this);
        outlineOnView=LiveCapture.outlineOnView(this);
        onceEach=LiveCapture.onceEach(this);
        resumed=true;
        if(portableDocumentPreview())ScanRust.previewModelReady(this);
        if(preview!=null&&preview.isAvailable())open();
    }
    @Override protected void onPause(){resumed=false;ui.removeCallbacks(outlineLoop);closeCamera();super.onPause();}
    @Override protected void onSaveInstanceState(Bundle b){super.onSaveInstanceState(b);b.putStringArrayList("pages",new ArrayList<>(pages));b.putBoolean("idCard",idCard);b.putBoolean("extractText",extractText);b.putBoolean("hd",highQuality);b.putBoolean("batch",batch);b.putBoolean("grid",grid);b.putInt("flash",illumination);b.putFloat("zoom",zoom);b.putInt("scene",scene);b.putString("cardLayout",layout);b.putStringArrayList("reviewedCorners",new ArrayList<>(reviewedCorners));b.putStringArrayList("bookShapes",new ArrayList<>(bookShapes));if(record!=null)b.putString("batchRecord",record.getName());if(reviewed!=null)reviewed.save(b);}
    /** In split screen the camera can go to another app and come back with no new onResume. */
    @Override public void onTopResumedActivityChanged(boolean top){
        super.onTopResumedActivityChanged(top);
        if(top&&cameraLost)open();
    }
    @Override protected void onDestroy() {
        getSystemService(android.hardware.display.DisplayManager.class).unregisterDisplayListener(turned);
        if (preview != null) preview.setSurfaceTextureListener(null);
        ui.removeCallbacks(expireGuide);
        publicOutline.close();
        if (guides != null) guides.transition.close();
        autoShutter.close();
        if (bookWorker != null) bookWorker.post(bookTurn::close); else bookTurn.close();
        if (ioThread != null) ioThread.quitSafely();
        if (liveThread != null) liveThread.quitSafely();
        if (previewModelThread != null) previewModelThread.quitSafely();
        if (bookThread != null) bookThread.quitSafely();
        // Swiping the app away also ends here: a recorded batch waits for the next scan (#1221).
        // Closing the camera on purpose has discarded it by now.
        if (isFinishing() && !delivered && !saving && record == null) discard();
        if (record != null) record.close();
        super.onDestroy();
    }
    private void discard(){if(record!=null){record.discarded();record=null;}for(String p:pages)new File(p).delete();pages.clear();reviewedCorners.clear();bookShapes.clear();if(reviewed!=null){reviewed.getPhoto().delete();reviewed=null;}}
    /** The pages taken so far, kept on disk until they are in a scan (#1221); null with the option off or for a single page. */
    private CameraBatch record;
    private void recordBatch(){
        if(record==null){
            if(!batch||getIntent().getBooleanExtra("replacePage",false)||!CameraBatch.offered(this))return;
            record=CameraBatch.open(new File(getCacheDir(),"capture"),null);
        }
        ArrayList<CameraBatch.Page> taken=new ArrayList<>();
        for(int i=0;i<pages.size();i++)taken.add(new CameraBatch.Page(new File(pages.get(i)),reviewedCorners.get(i),bookShapes.get(i)));
        // still being looked at: it is offered back too if the app never comes back to it
        if(reviewed!=null)taken.add(reviewed.page());
        CameraBatch target=record;CameraBatch.Contents contents=new CameraBatch.Contents(scene,layout,extractText,taken);
        io.post(()->target.write(contents));
    }
    @Override public void onBackPressed(){
        if(saving)return;
        if(pages.isEmpty()){super.onBackPressed();return;}
        new AlertDialog.Builder(this).setMessage(CameraActivity.this.getString(R.string.scan_caption_discard_count, pages.size()))
            .setNegativeButton(CameraActivity.this.getString(R.string.scan_caption_keep_scanning),null).setPositiveButton(CameraActivity.this.getString(R.string.scan_caption_discard),(d,w)->{discard();finish();}).show();
    }
    private static long area(Size s){return (long)s.getWidth()*s.getHeight();}
    private static double ratio(Size s){return Math.max(s.getWidth(),s.getHeight())/(double)Math.min(s.getWidth(),s.getHeight());}
    private static Size choosePreview(Size[] sizes,long cap,double wanted){
        if (sizes == null || sizes.length == 0) return null;
        Size best=null;double bestScore=Double.POSITIVE_INFINITY;
        for(Size s:sizes){
            long a=area(s);
            // Favor a matching aspect ratio and a useful resolution; degrade gracefully on small cameras.
            double score=Math.abs(Math.log(ratio(s)/wanted))*5+Math.abs(Math.log(a/(double)cap))*(a>cap?1.8:.3);
            if(score<bestScore){best=s;bestScore=score;}
        }
        return best;
    }
    /** #1212: up to the 1080p area every camera streams beside a full-size JPEG, never over it while a size fits. */
    private static Size sharpPreview(Size[] sizes,double wanted){
        if (sizes == null || sizes.length == 0) return null;
        int[] flat=new int[sizes.length*2];
        for(int i=0;i<sizes.length;i++){flat[i*2]=sizes[i].getWidth();flat[i*2+1]=sizes[i].getHeight();}
        int best=LiveCapture.choosePreview(flat,LiveCapture.SHARP_PREVIEW_AREA,wanted,true);
        return best<0?null:sizes[best];
    }
    private static boolean extendedSize(Size size) {
        return Math.round(area(size) / 1_000_000.0) > 8;
    }

    private boolean frontFacing() {
        return info != null && Objects.equals(info.get(CameraCharacteristics.LENS_FACING),
                CameraCharacteristics.LENS_FACING_FRONT);
    }

    private List<Size> supportedPictures(Size[] available, boolean front) {
        if (available == null || available.length == 0) return Collections.emptyList();
        List<Size> reported = new ArrayList<>(new LinkedHashSet<>(Arrays.asList(available)));
        reported.sort(Comparator.<Size>comparingLong(CameraActivity::area).reversed()
                .thenComparing(Comparator.comparingInt(Size::getWidth).reversed()));
        if (front) return reported;
        List<Size> source = new ArrayList<>(reported);
        if ("BAL-AL60".equals(Build.MODEL)) source.removeIf(size -> {
            int small = Math.min(size.getWidth(), size.getHeight());
            int large = Math.max(size.getWidth(), size.getHeight());
            return small == 2160 && (large == 3840 || large == 4096);
        });
        int ceiling = PageJpeg.highBudget(this);
        List<Size> filtered = new ArrayList<>();
        double low = 1.0, high = 1.78;
        for (int attempt = 0; attempt < 5; attempt++, low = .9, high += .2) {
            filtered.clear();
            boolean standard = false;
            for (Size size : source) {
                double aspect = ratio(size);
                if (aspect > low && aspect < high && size.getWidth() >= 1024 && area(size) < ceiling) {
                    filtered.add(size);
                    if (!extendedSize(size)) standard = true;
                }
            }
            if (standard || filtered.size() == source.size()) break;
        }
        // The adapter can keep its own default on very small or atypical cameras.
        // Camera2 needs an explicit supported output in order to construct an ImageReader.
        return filtered.isEmpty() ? Collections.singletonList(reported.get(reported.size() - 1)) : filtered;
    }

    private float captureAspect() {
        android.util.DisplayMetrics metrics = getResources().getDisplayMetrics();
        WindowInsets insets = getWindow().getDecorView().getRootWindowInsets();
        int top = insets == null ? 0 : insets.getStableInsetTop();
        int usable = metrics.heightPixels - dp(135) - top;
        return usable > 0 && metrics.widthPixels > 0
                ? usable / (metrics.widthPixels * 15f / 16f) : 0f;
    }

    private Size selectPicture() {
        if (pictureChoices.isEmpty()) return null;
        if (frontFacing()) return pictureChoices.get(0);
        android.content.SharedPreferences prefs = getSharedPreferences("camera_controls", MODE_PRIVATE);
        String requested = prefs.getString(CAPTURE_SIZE, null);
        if (requested != null)
            for (Size size : pictureChoices) if (requested.equals(size.toString())) return size;
        boolean high = prefs.getBoolean("high_resolution", false);
        int last = pictureChoices.size() - 1;
        int base = 0;
        while (base < last && area(pictureChoices.get(base)) > 20_000_000L) base++;
        if (area(pictureChoices.get(base)) <= 20_000_000L && !extendedSize(pictureChoices.get(base)))
            base = Math.max(0, base - 1);
        if (!high) {
            int firstStandard = 0;
            while (firstStandard <= last && extendedSize(pictureChoices.get(firstStandard))) firstStandard++;
            if (firstStandard <= last) base = Math.max(base, firstStandard);
        }
        Size best = pictureChoices.get(base);
        float desired = captureAspect();
        if (desired <= 0) return best;
        float bestAspect = best.getWidth() / (float)best.getHeight();
        long floor = high ? 8_000_000L : 5_000_000L;
        for (int i = base; i <= last; i++) {
            Size size = pictureChoices.get(i);
            if (area(size) < floor) break;
            float aspect = size.getWidth() / (float)size.getHeight();
            if (aspect <= desired) return size;
            if (aspect < bestAspect) {
                best = size;
                bestAspect = aspect;
            }
        }
        return best;
    }

    private void showCaptureResolution() {
        if (taking || saving || pictureChoices.isEmpty()) return;
        List<Size> choices = new ArrayList<>(pictureChoices);
        android.content.SharedPreferences prefs = getSharedPreferences("camera_controls", MODE_PRIVATE);
        String saved = prefs.getString(CAPTURE_SIZE, null);
        String[] labels = new String[choices.size() + 2];
        labels[0] = CameraActivity.this.getString(R.string.scan_caption_automatic_standard);
        labels[1] = CameraActivity.this.getString(R.string.scan_caption_automatic_high_resolution);
        int checked = prefs.getBoolean("high_resolution", false) ? 1 : 0;
        for (int i = 0; i < choices.size(); i++) {
            Size size = choices.get(i);
            labels[i + 2] = String.format(Locale.getDefault(), "%d × %d (%.1f MP)",
                    size.getWidth(), size.getHeight(), area(size) / 1_000_000.0);
            if (size.toString().equals(saved)) checked = i + 2;
        }
        new AlertDialog.Builder(this).setTitle(CameraActivity.this.getString(R.string.scan_caption_capture_resolution))
                .setSingleChoiceItems(labels, checked, (dialog, index) -> {
                    dialog.dismiss();
                    android.content.SharedPreferences.Editor edit = prefs.edit();
                    if (index < 2) edit.remove(CAPTURE_SIZE).putBoolean("high_resolution", index == 1);
                    else edit.putString(CAPTURE_SIZE, choices.get(index - 2).toString());
                    edit.apply();
                    if (!Objects.equals(imageSize, selectPicture())) {
                        closeCamera();
                        open();
                    }
                }).setNegativeButton(CameraActivity.this.getString(R.string.scan_caption_cancel), null).show();
    }

    @SuppressWarnings("MissingPermission") private void open(){
        if(!resumed||opening||camera!=null||preview==null||!preview.isAvailable())return;
        if(checkSelfPermission(Manifest.permission.CAMERA)!=PackageManager.PERMISSION_GRANTED){
            if(!askedPermission){askedPermission=true;requestPermissions(new String[]{Manifest.permission.CAMERA},12);}
            else error(CameraActivity.this.getString(R.string.scan_caption_camera_permission_is_required_gallery_is_available));
            return;
        }
        final long g=++generation;
        try{
            CameraManager mgr=(CameraManager)getSystemService(CAMERA_SERVICE);
            String[] ids=mgr.getCameraIdList();if(ids.length==0)throw new IllegalStateException(CameraActivity.this.getString(R.string.scan_caption_no_camera));
            cameraId=ids[0];
            for(String id:ids){CameraCharacteristics c=mgr.getCameraCharacteristics(id);if(Objects.equals(c.get(CameraCharacteristics.LENS_FACING),CameraCharacteristics.LENS_FACING_BACK)){cameraId=id;break;}}
            info=mgr.getCameraCharacteristics(cameraId);
            StreamConfigurationMap map=info.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            if (map == null) throw new IllegalStateException("No camera configuration");
            pictureChoices = supportedPictures(map.getOutputSizes(ImageFormat.JPEG), frontFacing());
            imageSize = selectPicture();
            if (imageSize == null) throw new IllegalStateException("No supported JPEG output");
            Size[] textureSizes=map.getOutputSizes(SurfaceTexture.class);
            previewSize=sharpPreview ? sharpPreview(textureSizes,ratio(imageSize)) : choosePreview(textureSizes,LiveCapture.OLD_PREVIEW_AREA,ratio(imageSize));
            if(previewSize==null)throw new IllegalStateException("No supported preview");
            transform();opening=true;cameraLost=false;
            mgr.openCamera(cameraId,new CameraDevice.StateCallback(){
                public void onOpened(CameraDevice c){if(g!=generation||!resumed){c.close();return;}opening=false;camera=c;configure(g);}
                public void onDisconnected(CameraDevice c){c.close();if(g==generation){closeCamera();cameraLost=true;error(CameraActivity.this.getString(R.string.scan_caption_camera_disconnected_gallery_is_available));}}
                public void onError(CameraDevice c,int e){c.close();if(g==generation){closeCamera();cameraLost=true;error(CameraActivity.this.getString(R.string.scan_caption_camera_unavailable_gallery_is_available));}}
            },ui);
        }catch(Exception e){opening=false;error(CameraActivity.this.getString(R.string.scan_caption_cannot_open_camera_gallery_is_available));}
    }
    private void error(String s){
        if (singlePreviewPaused) {
            singlePreviewPaused = false;
            repeat();
        }
        if(status!=null)status.setText(s);refreshControls();
    }
    private void configure(long g){
        try{
            SurfaceTexture st=preview.getSurfaceTexture();if(st==null||camera==null)return;
            st.setDefaultBufferSize(previewSize.getWidth(),previewSize.getHeight());surface=new Surface(st);
            previewLogged=false;lastAf=lastAe=-1;lastResultFrame=triggerFrame=-1;triggerPending=false;
            jpeg=ImageReader.newInstance(imageSize.getWidth(),imageSize.getHeight(),ImageFormat.JPEG,2);
            jpeg.setOnImageAvailableListener(r->storeImage(r,g),io);
            startPreviewSession(g);
        }catch(Exception e){closeCamera();error(CameraActivity.this.getString(R.string.scan_caption_cannot_start_preview_gallery_is_available));}
    }

    private void startPreviewSession(long g) {
        try {
            List<Surface> outputs=new ArrayList<>(Arrays.asList(surface,jpeg.getSurface()));
            repeating=camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
            repeating.addTarget(surface);
            camera.createCaptureSession(outputs,new CameraCaptureSession.StateCallback(){
                public void onConfigured(CameraCaptureSession s){
                    if(g!=generation||camera==null){s.close();return;}
                    session=s;
                    try { submitRepeating(); } catch (CameraAccessException | RuntimeException e) {
                        session=null;s.close();previewUnavailable(g);return;
                    }
                    refreshControls();status.setText(CameraActivity.this.getString(R.string.scan_caption_align_the_document_inside_the_frame));
                    ui.removeCallbacks(outlineLoop);ui.postDelayed(outlineLoop,500);
                }
                public void onConfigureFailed(CameraCaptureSession s){
                    s.close();previewUnavailable(g);
                }
            },ui);
        } catch (CameraAccessException | RuntimeException e) {
            previewUnavailable(g);
        }
    }

    private void previewUnavailable(long g) {
        if (g!=generation || camera==null) return;
        closeCamera();cameraLost=true;
        error(CameraActivity.this.getString(R.string.scan_caption_preview_unavailable_gallery_is_available));
    }

    private void closeCamera(){
        generation++;singlePreviewPaused=false;resetLivePreview();resetBookMonitor();opening=false;taking=reviewing;
        if(session!=null){session.close();session=null;}if(camera!=null){camera.close();camera=null;}
        if(jpeg!=null){jpeg.close();jpeg=null;}if(surface!=null){surface.release();surface=null;}repeating=null;
        ui.removeCallbacks(outlineLoop);ui.removeCallbacks(shotLoop);ui.removeCallbacks(releaseFocus);readiness=null;focusTriggered=false;bookFramePending=false;refreshControls();
    }
    private int rotation(){return getWindowManager().getDefaultDisplay().getRotation()*90;}
    private int jpegRotation(){
        Integer sensor=info==null?null:info.get(CameraCharacteristics.SENSOR_ORIENTATION);
        boolean front=info!=null&&Objects.equals(info.get(CameraCharacteristics.LENS_FACING),CameraCharacteristics.LENS_FACING_FRONT);
        return ((sensor==null?90:sensor)+(front?rotation():-rotation())+360)%360;
    }
    /**
     * Fills a [w] × [h] view with a [bw] × [bh] camera picture without stretching it. The view shows
     * the picture upright for the device's natural side ([sensor] degrees from the buffer) and
     * stretched over itself; the display has turned [rot] degrees from that side since.
     */
    static Matrix previewMatrix(float w,float h,float bw,float bh,int sensor,int rot){
        float cx=w/2,cy=h/2;
        // a tablet made to be held sideways has its camera at 0 or 180: its picture is wide there
        boolean quarter=sensor%180!=0;
        float pw=quarter?bh:bw,ph=quarter?bw:bh;
        Matrix m=new Matrix();
        if(rot==90||rot==270){
            RectF view=new RectF(0,0,w,h),buf=new RectF(0,0,pw,ph);
            buf.offset(cx-buf.centerX(),cy-buf.centerY());m.setRectToRect(view,buf,Matrix.ScaleToFit.FILL);
            float scale=Math.max(h/pw,w/ph);m.postScale(scale,scale,cx,cy);m.postRotate(rot==90?-90:90,cx,cy);
        }else{
            float desired=pw/ph,actual=w/h;float sx=desired>actual?desired/actual:1,sy=desired<actual?actual/desired:1;
            m.setScale(sx,sy,cx,cy);if(rot==180)m.postRotate(180,cx,cy);
        }
        return m;
    }
    private void transform(){
        if(preview==null||previewSize==null||info==null||preview.getWidth()==0)return;
        Matrix m=previewMatrix(preview.getWidth(),preview.getHeight(),previewSize.getWidth(),previewSize.getHeight(),sensorRotation(),rotation());
        preview.setTransform(m);
        float[] values=new float[9];m.getValues(values);viewMatrix=values;
        if(!previewLogged){previewLogged=true;LiveCapture.previewChosen(previewSize.getWidth(),previewSize.getHeight(),sharpPreview,values[0],values[4],outlineOnView);}
    }
    private boolean hasAf(int mode){
        int[] modes=info==null?null:info.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES);
        if(modes!=null)for(int v:modes)if(v==mode)return true;return false;
    }
    private float maximumZoom() {
        Float maximum = info == null ? null : info.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM);
        return maximum == null ? 1f : Math.max(1f, maximum);
    }

    private Rect zoomRegion() {
        Rect sensor = info == null ? null : info.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE);
        if (sensor == null) return null;
        float ratio = Math.max(1f, Math.min(zoom, maximumZoom()));
        int dx = (sensor.width() - Math.round(sensor.width() / ratio)) / 2;
        int dy = (sensor.height() - Math.round(sensor.height() / ratio)) / 2;
        return new Rect(sensor.left + dx, sensor.top + dy, sensor.right - dx, sensor.bottom - dy);
    }

    private void setZoom(float value) {
        if (session == null || taking || saving) return;
        float next = Math.max(1f, Math.min(maximumZoom(), value));
        if (Math.abs(zoom - next) < .002f) return;
        zoom = next;
        publicOutlineReset();
        outlineSession=new Object();
        portablePage=new PartialPage();
        resetLivePreview();
        if (guides != null) guides.setOutline(null);
        autoShutter.reset(SystemClock.uptimeMillis());
        repeat();
    }

    private void showZoom() {
        float maximum = maximumZoom();
        if (maximum <= 1f) return;
        LinearLayout controls = new LinearLayout(this);
        controls.setOrientation(LinearLayout.VERTICAL);
        controls.setPadding(dp(14), dp(6), dp(14), dp(6));
        TextView value = new TextView(this);
        value.setGravity(Gravity.CENTER);
        value.setText(String.format(Locale.getDefault(), "%.1f×", zoom));
        controls.addView(value);
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        controls.addView(row);
        Button minus = new Button(this), plus = new Button(this);
        minus.setText("−"); minus.setContentDescription(CameraActivity.this.getString(R.string.scan_caption_zoom_out));
        plus.setText("+"); plus.setContentDescription(CameraActivity.this.getString(R.string.scan_caption_zoom_in));
        SeekBar slider = new SeekBar(this);
        slider.setContentDescription(CameraActivity.this.getString(R.string.scan_caption_camera_zoom));
        slider.setMax(100);
        slider.setProgress(Math.round(100 * (zoom - 1f) / (maximum - 1f)));
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar bar, int position, boolean user) {
                setZoom(1f + position * (maximum - 1f) / 100f);
                value.setText(String.format(Locale.getDefault(), "%.1f×", zoom));
            }
            public void onStartTrackingTouch(SeekBar bar) {}
            public void onStopTrackingTouch(SeekBar bar) {}
        });
        minus.setOnClickListener(v -> slider.setProgress(Math.max(0, slider.getProgress() - 10)));
        plus.setOnClickListener(v -> slider.setProgress(Math.min(100, slider.getProgress() + 10)));
        row.addView(minus, new LinearLayout.LayoutParams(dp(48), -2));
        row.addView(slider, new LinearLayout.LayoutParams(0, -2, 1));
        row.addView(plus, new LinearLayout.LayoutParams(dp(48), -2));
        new AlertDialog.Builder(this).setTitle(CameraActivity.this.getString(R.string.scan_caption_zoom)).setView(controls)
            .setPositiveButton(CameraActivity.this.getString(R.string.scan_caption_done), null).show();
    }

    private void setCaptureControls(CaptureRequest.Builder b){
        Rect crop = zoomRegion();
        if (crop != null && maximumZoom() > 1f) b.set(CaptureRequest.SCALER_CROP_REGION, crop);
        // info is null until the first camera open has read it (or when that open failed): no flash then;
        // hasAf, jpegRotation and sensorRotation treat it the same way (#965)
        boolean available=info!=null&&Boolean.TRUE.equals(info.get(CameraCharacteristics.FLASH_INFO_AVAILABLE));
        b.set(CaptureRequest.CONTROL_AE_MODE,available&&illumination==1?CaptureRequest.CONTROL_AE_MODE_ON_AUTO_FLASH:CaptureRequest.CONTROL_AE_MODE_ON);
        if(available)b.set(CaptureRequest.FLASH_MODE,illumination==2?CaptureRequest.FLASH_MODE_TORCH:CaptureRequest.FLASH_MODE_OFF);
        if(steadyShot&&opticalStabilisation())b.set(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE,CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_ON);
    }
    private boolean opticalStabilisation(){
        int[] modes=info==null?null:info.get(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION);
        if(modes!=null)for(int v:modes)if(v==CameraCharacteristics.LENS_OPTICAL_STABILIZATION_MODE_ON)return true;return false;
    }
    private boolean autoFlash(){
        return info!=null&&Boolean.TRUE.equals(info.get(CameraCharacteristics.FLASH_INFO_AVAILABLE))&&illumination==1;
    }
    private CameraCaptureSession.CaptureCallback results(){return steadyShot?stateWatch:null;}
    private void submitRepeating() throws CameraAccessException {
        setCaptureControls(repeating);
        if(hasAf(CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE))
            repeating.set(CaptureRequest.CONTROL_AF_MODE,CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
        repeating.set(CaptureRequest.CONTROL_AF_TRIGGER,CaptureRequest.CONTROL_AF_TRIGGER_IDLE);
        session.setRepeatingRequest(repeating.build(),results(),io);
    }
    private void repeat(){
        if(repeating==null||session==null)return;
        try { submitRepeating(); }
        catch (CameraAccessException | RuntimeException e) {error(CameraActivity.this.getString(R.string.scan_caption_camera_controls_unavailable));}
    }
    private void focus(float x,float y){
        if(cameraLost&&camera==null){open();return;}
        if(session==null||repeating==null||taking)return;
        guides.focusX=x;guides.focusY=y;guides.focusUntil=SystemClock.uptimeMillis()+900;guides.invalidate();
        try{
            Rect a=zoomRegion();if(a==null)return;
            float[] point={x,y};Matrix inverse=new Matrix();
            if(preview.getTransform(new Matrix()).invert(inverse))inverse.mapPoints(point);
            float nx=Math.max(0,Math.min(1,point[0]/guides.getWidth()));
            float ny=Math.max(0,Math.min(1,point[1]/guides.getHeight()));
            if(Objects.equals(info.get(CameraCharacteristics.LENS_FACING),CameraCharacteristics.LENS_FACING_FRONT))nx=1-nx;
            float ax=nx,ay=ny;
            switch(sensorRotation()){case 90:ax=ny;ay=1-nx;break;case 180:ax=1-nx;ay=1-ny;break;case 270:ax=1-ny;ay=nx;break;}
            int rad=Math.max(10,Math.min(a.width(),a.height())/16);
            int px=Math.max(a.left+rad,Math.min(a.right-rad,a.left+Math.round(ax*a.width())));
            int py=Math.max(a.top+rad,Math.min(a.bottom-rad,a.top+Math.round(ay*a.height())));
            MeteringRectangle[] box={new MeteringRectangle(new Rect(px-rad,py-rad,px+rad,py+rad),MeteringRectangle.METERING_WEIGHT_MAX)};
            Integer maxAf=info.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AF),maxAe=info.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AE);
            if(maxAf!=null&&maxAf>0)repeating.set(CaptureRequest.CONTROL_AF_REGIONS,box);
            if(maxAe!=null&&maxAe>0)repeating.set(CaptureRequest.CONTROL_AE_REGIONS,box);
            if(hasAf(CaptureRequest.CONTROL_AF_MODE_AUTO)){
                repeating.set(CaptureRequest.CONTROL_AF_MODE,CaptureRequest.CONTROL_AF_MODE_AUTO);
                repeating.set(CaptureRequest.CONTROL_AF_TRIGGER,CaptureRequest.CONTROL_AF_TRIGGER_START);
                session.capture(repeating.build(),null,ui);
            }
            repeating.set(CaptureRequest.CONTROL_AF_TRIGGER,CaptureRequest.CONTROL_AF_TRIGGER_IDLE);
            session.setRepeatingRequest(repeating.build(),results(),io);
            if(focusRelease){ui.removeCallbacks(releaseFocus);ui.postDelayed(releaseFocus,LiveCapture.FOCUS_HOLD_MS);}
        }catch(Exception ignored){}
    }
    /** #1212: a tapped focus and metering spot go back to continuous autofocus over the whole view. */
    private void releaseTappedFocus(){
        if(session==null||repeating==null)return;
        if(taking){ui.postDelayed(releaseFocus,1000);return;}
        try{
            repeating.set(CaptureRequest.CONTROL_AF_REGIONS,null);
            repeating.set(CaptureRequest.CONTROL_AE_REGIONS,null);
            if(hasAf(CaptureRequest.CONTROL_AF_MODE_AUTO)){
                repeating.set(CaptureRequest.CONTROL_AF_TRIGGER,CaptureRequest.CONTROL_AF_TRIGGER_CANCEL);
                session.capture(repeating.build(),null,io);
            }
            submitRepeating();
            LiveCapture.focusReleased();
        }catch(CameraAccessException|RuntimeException ignored){}
    }
    private void capture(){
        if(reviewing||camera==null||session==null||taking||saving)return;
        try{
            if (scene==CaptureScenes.BOOK) {
                bookTurn.shutterReleased();
                nextShutterSample=0;
        publicOutlineReset();
        previewSamples=previewFound=previewHeld=0;
        retryPreviewModelAt=0;
        bookGeneration++;
            }
            captureGuide = guides.shown == null ? null : guides.shown.clone();
            captureViewport = new Size(Math.max(1, stage.getWidth()), Math.max(1, stage.getHeight()));
            taking=true;autoOnce.taken();
            autoShutter.reset(SystemClock.uptimeMillis());
            refreshControls();status.setText(CameraActivity.this.getString(R.string.scan_caption_capturing));
            if(steadyShot&&repeating!=null&&!singlePreviewPaused){
                // #1212: wait for focus (and Flash Auto's metering) before the still
                readinessStart=SystemClock.uptimeMillis();readinessGeneration=generation;
                readiness=new ShotReadiness(hasAf(CaptureRequest.CONTROL_AF_MODE_AUTO)||hasAf(CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE),autoFlash(),readinessStart);
                ui.removeCallbacks(shotLoop);ui.post(shotLoop);
                return;
            }
            shootStill();
        }catch(Exception e){shotLost();error(CameraActivity.this.getString(R.string.scan_caption_capture_failed_try_again));}
    }

    /** No photo came of the shot, or it was turned down: the page in view may be taken again. */
    private void shotLost(){
        taking=reviewing=false;
        autoOnce.clear();
        // Book counts the spread as photographed from the shutter on
        if(scene==CaptureScenes.BOOK)resetBookMonitor();
    }

    private void checkShot(){
        ShotReadiness r=readiness;
        if(r==null)return;
        if(!taking||session==null||camera==null||readinessGeneration!=generation){readiness=null;return;}
        long now=SystemClock.uptimeMillis();
        int af=lastAf,ae=lastAe;
        boolean fresh=!triggerPending&&lastResultFrame>triggerFrame;
        switch(r.next(af<0?null:af,ae<0?null:ae,fresh,now)){
            case FOCUS:
                if(trigger(CaptureRequest.CONTROL_AF_TRIGGER,CaptureRequest.CONTROL_AF_TRIGGER_START,CaptureRequest.CONTROL_AF_TRIGGER_IDLE))focusTriggered=true;
                break;
            case EXPOSE:
                trigger(CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER,CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER_START,CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER_IDLE);
                break;
            case SHOOT:
                readiness=null;
                LiveCapture.shotReady(r,now-readinessStart,opticalStabilisation());
                try{shootStill();}
                catch(Exception e){shotLost();error(CameraActivity.this.getString(R.string.scan_caption_capture_failed_try_again));}
                return;
            default: break;
        }
        ui.postDelayed(shotLoop,30);
    }

    /** Sends [key]=[start] once on the preview, then leaves the preview at [idle]. True when sent. */
    private <T> boolean trigger(CaptureRequest.Key<T> key,T start,T idle){
        if(repeating==null||session==null)return false;
        triggerPending=true;
        try{
            repeating.set(key,start);
            session.capture(repeating.build(),new CameraCaptureSession.CaptureCallback(){
                @Override public void onCaptureCompleted(CameraCaptureSession s,CaptureRequest request,TotalCaptureResult result){
                    triggerFrame=result.getFrameNumber();triggerPending=false;
                }
                @Override public void onCaptureFailed(CameraCaptureSession s,CaptureRequest request,CaptureFailure failure){triggerPending=false;}
            },io);
            return true;
        }catch(CameraAccessException|RuntimeException unavailable){
            triggerPending=false;
            return false;
        }finally{repeating.set(key,idle);}
    }

    /** After a shot whose focus was locked for it, the preview's continuous focus is let go again. */
    private void unlockFocus(){
        if(!focusTriggered)return;
        focusTriggered=false;
        if(repeating==null||session==null)return;
        try{
            repeating.set(CaptureRequest.CONTROL_AF_TRIGGER,CaptureRequest.CONTROL_AF_TRIGGER_CANCEL);
            session.capture(repeating.build(),null,io);
        }catch(CameraAccessException|RuntimeException ignored){
        }finally{repeating.set(CaptureRequest.CONTROL_AF_TRIGGER,CaptureRequest.CONTROL_AF_TRIGGER_IDLE);}
    }

    private void shootStill() throws CameraAccessException {
            final long g=generation;
            CaptureRequest.Builder b=camera.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE);b.addTarget(jpeg.getSurface());
            setCaptureControls(b);b.set(CaptureRequest.JPEG_ORIENTATION,jpegRotation());b.set(CaptureRequest.JPEG_QUALITY,(byte)(highQuality?95:80));
            Integer previewFocus=steadyShot&&repeating!=null?repeating.get(CaptureRequest.CONTROL_AF_MODE):null;
            // #1212: a tapped focus (AUTO) or a lock made for this shot is kept, not searched again
            if(previewFocus!=null)b.set(CaptureRequest.CONTROL_AF_MODE,previewFocus);
            else if(hasAf(CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE))b.set(CaptureRequest.CONTROL_AF_MODE,CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
            session.capture(b.build(),new CameraCaptureSession.CaptureCallback(){
                @Override public void onCaptureCompleted(CameraCaptureSession s,CaptureRequest request,TotalCaptureResult result){
                    if(g==generation)unlockFocus();
                }
                @Override public void onCaptureFailed(CameraCaptureSession s,CaptureRequest request,CaptureFailure failure){
                    if(g==generation){unlockFocus();shotLost();error(CameraActivity.this.getString(R.string.scan_caption_capture_failed_try_again));}
                }
            },ui);
            if (scene == CaptureScenes.SINGLE) holdShutterFrame();
    }

    private void holdShutterFrame() {
        // TextureView keeps the last camera buffer and its display transform while the
        // session is open. The still request has already been accepted by Camera2.
        try {
            session.stopRepeating();
            singlePreviewPaused = true;
        } catch (CameraAccessException | IllegalStateException unavailable) {
            // The full-resolution viewfinder can keep running until the JPEG arrives.
        }
    }

    private File captureDir()throws IOException{
        File dir=new File(getCacheDir(),"capture");if(!dir.isDirectory()&&!dir.mkdirs())throw new ScanNotice(CameraActivity.this.getString(R.string.scan_caption_cannot_create_capture_directory));return dir;
    }
    private void storeImage(ImageReader reader,long g){
        File saved=null;
        try(Image image=reader.acquireNextImage()){
            if(image==null)return;
            saved=File.createTempFile("page-",".jpg",captureDir());
            try(FileOutputStream out=new FileOutputStream(saved)){
                ByteBuffer buf=image.getPlanes()[0].getBuffer();while(buf.hasRemaining())out.getChannel().write(buf);
            }
        }catch(Exception | OutOfMemoryError e){shotFailed(saved,g);return;}
        reviewShot(saved,g,"");
    }
    private void shotFailed(File saved,long g){
        // one shown again after the app was killed stays, and is offered back with the batch
        if(saved!=null&&(reviewed==null||!saved.equals(reviewed.getPhoto())))saved.delete();
        ui.post(()->{if(g==generation||reviewing){reviewed=null;shotLost();error(CameraActivity.this.getString(R.string.scan_caption_could_not_save_photo_try_again));}});
    }
    /** Shows [f] for review, or takes it as it is. [offered]: the crop it was offered with before the app was killed, or "". */
    private void reviewShot(File f,long g,String offered){
        try{
            boolean review=batch&&(idCard||scene==CaptureScenes.BOOK||ScanPreferences.reviewEach(this));
            boolean scan=standardScan();
            Bitmap sample=null;
            if(review || scan){
                try{sample=Images.readPage(f,900);}
                catch(IOException|OutOfMemoryError failure){
                    if(review)throw failure;
                    android.util.Log.w("PdfCraftScan","Captured JPEG preview unavailable",failure);
                }
            }
            final Bitmap display=sample;
            boolean borders=ScanPreferences.autoBorders(this);
            final String selected=!offered.isEmpty() ? offered : display!=null && scene!=CaptureScenes.BOOK && borders ? guessCrop(f,display,scan) : Store.FULL;
            final float[] hint=Images.corners(selected);
            final String unreviewed=batch&&!borders ? Store.FULL : "";
            if(scan && !review && showCaptureCard) {
                renderCaptureCard(g,f,display,selected);
                return;
            }
            final Bitmap quickReview;
            if (scene == CaptureScenes.SINGLE && display != null) {
                Bitmap rectified = null;
                try { rectified = renderDisplayCrop(f, display, hint); }
                catch (RuntimeException | OutOfMemoryError ignored) { /* The saved JPEG is authoritative. */ }
                quickReview = rectified;
            } else quickReview = null;
            ui.post(()->{
                if(!keepShot(g)){
                    // a photo under review goes with the screen that is made again
                    if(reviewed==null)f.delete();if(display!=null)display.recycle();return;
                }
                if (quickReview != null) singleReview = quickReview;
                Runnable discard=()->{f.delete();reviewed=null;shotLost();if(record!=null)recordBatch();refreshControls();};
                // a shot that came in after the app was left has no [taking] any more: nothing else is taken while it is reviewed
                if(review||scene==CaptureScenes.BOOK){taking=reviewing=true;reviewed=new ReviewedShot(f,selected);recordBatch();}
                if(scene==CaptureScenes.BOOK)CaptureScenes.bookDialog(this,display,f,command -> io.post(command),shape->acceptCapture(f,"",shape),discard);
                else if(review)CaptureScenes.cropDialog(this,display,hint,q->{
                    String confirmed=CaptureScenes.editedCrop(selected,q);
                    reviewed=new ReviewedShot(f,confirmed);
                    if(!scan || !showCaptureCard){acceptCapture(f,confirmed,"");return;}
                    // The crop dialog owns its bitmap and releases it on dismissal.
                    io.post(()->{
                        Bitmap confirmedSample=null;
                        try{confirmedSample=Images.readPage(f,900);}catch(IOException|OutOfMemoryError ignored){}
                        renderCaptureCard(g,f,confirmedSample,confirmed);
                    });
                },discard);
                else {if(display!=null)display.recycle();acceptCapture(f,scan?selected:unreviewed,"");}
            });
        }catch(Exception | OutOfMemoryError e){shotFailed(f,g);}
    }
    /**
     * A photo already on disk belongs to the scan even when the camera closed under it: locking the
     * phone or leaving the app right after the shutter used to delete it. Only a closed screen drops it.
     */
    private boolean keepShot(long g){
        boolean keep=LiveCapture.keepShot(isFinishing(),isDestroyed());
        if(g!=generation)LiveCapture.lateShot(keep);
        return keep;
    }
    /** The photo is on disk: failing to find its edges keeps it whole, marked for a check, as an import does. */
    private String guessCrop(File file,Bitmap display,boolean scan){
        try{return Images.guessCrop(this,file,display,scan&&modelCameraBounds);}
        catch(RuntimeException|LinkageError|OutOfMemoryError failure){
            ScanKeep.wholePhoto(pages.size()+1,failure);
            return scan?ScanFlowFacts.flagFrame(Store.FULL):Store.FULL;
        }
    }
    /** Size the display crop separately from the detector and from the saved JPEG. */
    private Bitmap renderDisplayCrop(File file, Bitmap sample, float[] corners) {
        Size view = captureViewport;
        int sw = sample.getWidth(), sh = sample.getHeight();
        int[] points = new int[8];
        for (int i = 0; i < points.length; i++) {
            points[i] = Math.round(corners[i] * ((i & 1) == 0 ? sw : sh));
        }
        int[] crop = ClassicRectifier.targetSize(ClassicRectifier.canonical(points));
        CapturePreviewSize size = CapturePreviewSize.fit(sw, sh, crop[0], crop[1],
                view == null ? sw : view.getWidth(), view == null ? sh : view.getHeight());
        Bitmap detail = sample;
        try {
            if (size.sourceLongEdge > Math.max(sw, sh)) {
                try {
                    detail = Images.readPage(file, size.sourceLongEdge);
                } catch (IOException | OutOfMemoryError unavailable) {
                    // The detector sample is still available in memory.
                }
            }
            Bitmap result = ClassicRectifier.render(detail, corners, size.cropLongEdge);
            android.util.Log.d("PdfCraftScan", "capture_display crop=" + result.getWidth() + "x"
                    + result.getHeight() + " input=" + detail.getWidth() + "x" + detail.getHeight()
                    + " viewport=" + view);
            return result;
        } finally {
            if (detail != sample) detail.recycle();
        }
    }

    /** Runs on camera I/O. A missing preview must never discard a successfully written JPEG. */
    private void renderCaptureCard(long g,File file,Bitmap sample,String selected){
        Bitmap crop=null,filtered=null;
        try{
            if(sample!=null){
                crop=renderDisplayCrop(file, sample, Images.corners(selected));
                int[] look=captureLook();
                if(look[0]!=0 || look[1]!=0 || look[2]!=0 || look[3]!=100 || ProScanOptions.removeFingers(look[0], look[4])){
                    filtered=crop.copy(Bitmap.Config.ARGB_8888,true);
                    Bitmap enhanced = batch ? ScanFilters.apply(filtered, look[0], look[1], look[2], look[3], null, look[4])
                            : ScanFilters.captureCard(filtered, look[0], look[1], look[2], look[3], look[4]);
                    if(enhanced!=filtered)filtered.recycle();
                    filtered=enhanced;
                }
            }
        }catch(RuntimeException|LinkageError|OutOfMemoryError error){
            if(filtered!=null)filtered.recycle();filtered=null;
            android.util.Log.w("PdfCraftScan","Capture preview unavailable",error);
        }finally{if(sample!=null)sample.recycle();}
        final Bitmap base=crop,look=filtered;
        ui.post(()->{
            if(!keepShot(g)){
                if(base!=null)base.recycle();if(look!=null)look.recycle();if(reviewed==null)file.delete();return;
            }
            if(base==null){acceptCapture(file,selected,"");return;}
            if (!batch) singleReview = look != null ? look : base;
            boolean standardScanMode = standardScan();
            View thumbnailTarget = scene == CaptureScenes.BATCH ? recentImage : null;
            CapturedPageOverlay card=new CapturedPageOverlay(this,base,look,captureGuide,batch,
                    standardScanMode,thumbnailTarget);
            stage.addView(card,new FrameLayout.LayoutParams(-1,-1));
            if(batch){
                latestThumbnail=file.getAbsolutePath();
                recentImage.setImageBitmap(look!=null?look:base);
                acceptCapture(file,selected,"");
            }
            ui.postDelayed(()->{
                stage.removeView(card);
                if(!batch){
                    if(LiveCapture.keepShot(isFinishing(),isDestroyed()))acceptCapture(file,selected,"");
                    else file.delete();
                }
                // The renderer and the batch tray may still reference these bitmaps.
            },CapturedPageOverlay.DURATION+24);
        });
    }
    private void acceptCapture(File file,String crop,String book) {
        if(standardScan())CameraCaptureDiagnostics.captured(this,showCaptureCard,liveFilter,captureLook()[0],crop,batch,modelCameraBounds);
        autoShutter.reset(SystemClock.uptimeMillis());
        taking=reviewing=false;reviewed=null;pages.add(file.getAbsolutePath());reviewedCorners.add(crop);bookShapes.add(book);recordBatch();refreshControls();
        if(idCard&&pages.size()==2){complete();return;}
        if(batch)status.setText(CameraActivity.this.getString(R.string.scan_caption_captured_count, pages.size()));else complete();
    }
    private void complete(){
        if(saving||taking||pages.isEmpty())return;
        saving=true;refreshControls();status.setText(CameraActivity.this.getString(R.string.scan_caption_saving_pages));
        ArrayList<String> files=new ArrayList<>(pages);Uri destination=output;
        io.post(()->{
            try(InputStream in=new FileInputStream(files.get(0));OutputStream out=getContentResolver().openOutputStream(destination,"w")){
                if(out==null)throw new ScanNotice(CameraActivity.this.getString(R.string.scan_caption_cannot_open_destination));
                byte[] buf=new byte[65536];int n;while((n=in.read(buf))!=-1)out.write(buf,0,n);
            }catch(Exception e){ui.post(()->{saving=false;error(CameraActivity.this.getString(R.string.scan_caption_could_not_save_to_the_document_tap_done_to_retry));});return;}
            ui.post(()->{
                if(isDestroyed())return;
                // with a record, the importer clears the photos once they are in the scan
                String first=files.remove(0);if(record==null)new File(first).delete();
                Intent result=new Intent();result.putStringArrayListExtra(EXTRA_BATCH_PATHS,files);result.putExtra(EXTRA_EXTRACT_TEXT,extractText);result.putExtra(CaptureScenes.EXTRA_MODE,scene);result.putExtra("cardLayout",layout);result.putStringArrayListExtra(CaptureScenes.EXTRA_CORNERS,new ArrayList<>(reviewedCorners));result.putStringArrayListExtra(CaptureScenes.EXTRA_BOOK,new ArrayList<>(bookShapes));
                result.putExtra("modifyBatch",modifyBatch);
                if(record!=null)result.putExtra(CameraBatch.EXTRA_RECORD,record.getName());
                if (scene == CaptureScenes.SINGLE && singleReview != null && TransferProvider.AUTH.equals(destination.getAuthority()))
                    reviewHandoff.put(destination, singleReview);
                delivered=true;saving=false;setResult(RESULT_OK,result);finish();
            });
        });
    }
    private final Runnable outlineLoop=new Runnable(){
        public void run(){
            if(session==null||!resumed)return;
            if(!taking&&!saving&&preview.isAvailable()){
                try {
                    if (scene!=CaptureScenes.BOOK) {
                        scheduleOutline();
                    }
                    else if (framesOffUiNow()) {
                        scheduleBookFrame();
                    }
                    else {
                        int w = preview.getWidth(), h = preview.getHeight();
                        float scale = 224f / Math.max(1, Math.max(w,h));
                        Bitmap frame=preview.getBitmap(Math.max(1,Math.round(w*scale)), Math.max(1,Math.round(h*scale)));
                        if (frame!=null) try {
                            long now=SystemClock.uptimeMillis();
                            if (now>=nextBookOutline) {
                                nextBookOutline=now+SHUTTER_SAMPLE_MS;
                                handleOutline(PageCorners.detect(frame),preview.getWidth(),preview.getHeight());
                            }
                            monitorBook(frame,now);
                        } finally { frame.recycle(); }
                    }
                } catch (RuntimeException ignored) {}
            }
            long delay=scene==CaptureScenes.BOOK ? BOOK_SAMPLE_MS : SHUTTER_SAMPLE_MS;
            if (portableDocumentPreview()) {
                delay=DOCUMENT_PREVIEW_MS;
                if (outlinePending) {
                    long elapsed=SystemClock.uptimeMillis()-latestPortableFrame;
                    delay=Math.max(DOCUMENT_PREVIEW_MS/4,DOCUMENT_PREVIEW_MS-elapsed);
                }
            }
            ui.postDelayed(this,delay);
        }
    };

    private boolean portableDocumentPreview() {
        return modelCameraBounds && standardScan();
    }

    private void showOutline(float[] quad) {
        guides.setOutline(quad);
        updateLivePreview(quad);
        guides.invalidate();
        if (idCard) status.setText(pages.isEmpty()?CameraActivity.this.getString(R.string.scan_caption_frame_the_front_of_the_id):CameraActivity.this.getString(R.string.scan_caption_capture_the_back_or_tap_done));
        else if (quad!=null) status.setText(CameraActivity.this.getString(R.string.scan_caption_document_detected));
        else status.setText(pages.isEmpty()?CameraActivity.this.getString(R.string.scan_caption_align_the_document_inside_the_frame):CameraActivity.this.getString(R.string.scan_caption_align_number, pages.size()+1));
    }

    private int[] captureLook(){
        if (replacementLook != null && replacementLook.length >= 5) return replacementLook;
        if (replacementLook != null && replacementLook.length == 4)
            return new int[]{replacementLook[0], replacementLook[1], replacementLook[2], replacementLook[3], ProScanOptions.DEFAULT};
        return new int[]{ScanPreferences.enhanceMode(this), 0, 0, 100, ProScanOptions.DEFAULT};
    }
    private void filterMenu(View anchor){
        if(taking||saving)return;
        PopupMenu menu=new PopupMenu(this,anchor);
        menu.getMenu().add(R.string.scan_caption_live_filter).setEnabled(standardScan()).setCheckable(true).setChecked(liveFilter)
            .setOnMenuItemClickListener(item->{
                liveFilter=!liveFilter;
                getSharedPreferences("camera_controls",MODE_PRIVATE).edit().putBoolean("liveFilter",liveFilter).apply();
                resetLivePreview();updateLivePreview(guides.quad);return true;
            });
        MenuItem preset=menu.getMenu().add(ScanCaption.label(this,ScanFilters.NAMES[captureLook()[0]]));
        preset.setEnabled(replacementLook==null && pages.isEmpty() && standardScan());
        preset.setOnMenuItemClickListener(item->{ScanPreferences.chooseEnhanceMode(this,()->{
            resetLivePreview();updateLivePreview(guides.quad);
        });return true;});
        menu.show();
    }
    private void resetLivePreview(){
        liveRevision++;
        if(livePage!=null)livePage.setImageDrawable(null);
        nextLiveAt=0;
    }
    private void updateLivePreview(float[] quad){
        if(!liveFilter || !standardScan() || quad==null){
            if(livePending || livePage.getDrawable()!=null)resetLivePreview();
            return;
        }
        long now=SystemClock.uptimeMillis();
        if(!resumed||taking||saving||livePending||now<nextLiveAt||!preview.isAvailable())return;
        int w=preview.getWidth(),h=preview.getHeight();
        if(w<2||h<2)return;
        if(liveThread==null){liveThread=new HandlerThread("pdfcraft-live-filter",android.os.Process.THREAD_PRIORITY_BACKGROUND);
            liveThread.start();liveWorker=new Handler(liveThread.getLooper());}
        int revision=liveRevision;
        int[] look=captureLook();
        float[] at=quad.clone();
        if(framesOffUiNow()){
            // #1212: the frame is copied on [io], then filtered on the live filter's own thread
            livePending=true;nextLiveAt=now+800;
            if(!onFrame(360,frame->{
                if(!liveWorker.post(()->renderLivePage(frame,at,look,revision))){frame.recycle();ui.post(()->livePending=false);}
            },()->ui.post(()->livePending=false)))livePending=false;
            return;
        }
        float scale=360f/Math.max(w,h);
        Bitmap frame;
        try{frame=preview.getBitmap(Math.max(1,Math.round(w*scale)),Math.max(1,Math.round(h*scale)));}
        catch(RuntimeException|OutOfMemoryError unavailable){return;}
        if(frame==null)return;
        livePending=true;nextLiveAt=now+800;
        liveWorker.post(()->renderLivePage(frame,at,look,revision));
    }

    /** On the live filter's thread: the page cut from [frame] at [at], with its look. */
    private void renderLivePage(Bitmap frame,float[] at,int[] look,int revision){
        {
            Bitmap tile=null;
            try{tile=ClassicRectifier.render(frame,at,256);Bitmap enhanced=ScanFilters.apply(tile,look[0],look[1],look[2],look[3],null,look[4]);
                if(enhanced!=tile)tile.recycle();tile=enhanced;
            }catch(RuntimeException|LinkageError|OutOfMemoryError e){
                if(tile!=null)tile.recycle();tile=null;
                android.util.Log.w("PdfCraftScan","Live filter unavailable",e);
            }finally{frame.recycle();}
            Bitmap result=tile;
            ui.post(()->{livePending=false;
                if(revision==liveRevision && resumed && !taking && !saving && sameLivePage(at,guides.quad) && !isDestroyed())
                    livePage.setImageBitmap(result);
                else if(result!=null)result.recycle();
            });
        }
    }

    private static boolean sameLivePage(float[] captured,float[] current){
        if(current==null)return false;
        for(int i=0;i<8;i++)if(Math.abs(captured[i]-current[i])>.08f)return false;
        return true;
    }

    private int sensorRotation() {
        Integer sensor=info==null?null:info.get(CameraCharacteristics.SENSOR_ORIENTATION);
        return sensor==null?90:sensor;
    }

    private boolean activeOutlineSession(Object tracker,long cameraGeneration) {
        return tracker==outlineSession && cameraGeneration==generation && resumed && !taking && !saving
                && scene!=CaptureScenes.BOOK && session!=null;
    }

    /** #1207: failed frame copies in a row, on [io]; at [CameraFrames.MAX_FAILURES] the TextureView copy is used again. */
    private volatile int frameCopyFailures;
    private boolean framesOffUi;
    private volatile int frameCopyError;
    private boolean framesLogged;

    /**
     * Runs [work] on [io] with a preview frame of at most [maxSide] pixels, the size the view shows
     * it at, scaled. With the testing option on, the frame is copied from the camera's output on
     * [io] (#1207); otherwise, or after repeated failures, the TextureView is copied here on the UI
     * thread, as before. [none] runs on [io] when the copy fails. False when nothing was asked for.
     */
    private boolean onFrame(int maxSide, java.util.function.Consumer<Bitmap> work, Runnable none) {
        int w=preview.getWidth(), h=preview.getHeight();
        if (w<2 || h<2) return false;
        float scale=Math.min(1f,(float)maxSide/Math.max(w,h));
        int fw=Math.max(1,Math.round(w*scale)), fh=Math.max(1,Math.round(h*scale));
        Surface target=surface;
        boolean offUi=framesOffUi && target!=null && frameCopyFailures<CameraFrames.MAX_FAILURES;
        if (!framesLogged) {
            framesLogged=true;
            CameraFrames.route(offUi,frameCopyFailures,frameCopyError);
        }
        if (offUi) {
            return io.post(() -> CameraFrames.copy(target,fw,fh,io,(frame,result) -> {
                if (frame==null) {
                    frameCopyError=result;
                    if (++frameCopyFailures>=CameraFrames.MAX_FAILURES) CameraFrames.route(false,frameCopyFailures,result);
                    none.run();
                } else {
                    frameCopyFailures=0;
                    work.accept(frame);
                }
                return kotlin.Unit.INSTANCE;
            }));
        }
        Bitmap frame=preview.getBitmap(fw,fh);
        if (frame==null) return false;
        if (!io.post(() -> work.accept(frame))) {
            frame.recycle();
            return false;
        }
        return true;
    }

    private void scheduleOutline() {
        if (outlinePending || previewSize==null) return;
        if (portableDocumentPreview()) {
            schedulePortableOutline();
            return;
        }
        int logicalW=preview.getWidth(), logicalH=preview.getHeight();
        Object tracker=outlineSession;
        long cameraGeneration=generation;
        outlinePending=true;
        if (!onFrame(960, texture -> {
            float[] detected=null;
            byte[] view=null;
            try {
                if (autoCapture) view=BookTurn.sample(texture);
                detected=PageCorners.preview(this,texture,false);
            } catch (RuntimeException | LinkageError | OutOfMemoryError error) {
                android.util.Log.w("PdfCraftScan","Could not track the live border",error);
            } finally { texture.recycle(); }
            final float[] quad=detected;
            final byte[] seen=view;
            ui.post(() -> {
                outlinePending=false;
                if (!activeOutlineSession(tracker,cameraGeneration)) return;
                seenByAuto(seen,quad!=null);
                handleOutline(quad,logicalW,logicalH);
            });
        }, () -> ui.post(() -> outlinePending=false))) {
            outlinePending=false;
        }
    }

    private void schedulePortableOutline() {
        long frameTime=SystemClock.uptimeMillis();
        int w=preview.getWidth(), h=preview.getHeight();
        long cameraGeneration=generation;
        Object tracker=outlineSession;
        PartialPage page=portablePage;
        outlinePending=true;
        // The largest public preview inference input is 350 pixels. Downsample once at readback.
        if (!onFrame(350, frame -> {
            long readAt=SystemClock.uptimeMillis();
            long startedAt=SystemClock.uptimeMillis(), featureAt=startedAt;
            boolean blank=false;
            PageCorners.PreviewEstimate estimate=null;
            float[] observed=null;
            boolean verified=false;
            byte[] view=null;
            try {
                if (autoCapture) view=BookTurn.sample(frame);
                blank=PageCorners.featureless(frame);
                featureAt=SystemClock.uptimeMillis();
                if (!blank) estimate=PageCorners.estimate(this,frame,true);
                observed=page.observe(frame,estimate==null ? null : estimate.corners);
                verified=page.getCaptureEvidence();
            } catch (RuntimeException | LinkageError | OutOfMemoryError error) {
                android.util.Log.w("PdfCraftScan","Could not estimate the current paper border",error);
            }
            final boolean empty=blank;
            final float[] corners=observed;
            final boolean captureEvidence=verified;
            final byte[] seen=view;
            final PageCorners.PreviewEstimate result=estimate;
            final long featureDone=featureAt, finishedAt=SystemClock.uptimeMillis();
            ui.post(()->{
                long deliveredAt=SystemClock.uptimeMillis();
                if (android.util.Log.isLoggable("PdfCraftOutline",android.util.Log.DEBUG)) {
                    android.util.Log.d("PdfCraftOutline","quick "+frameTime+" "+(readAt-frameTime)+" "+(startedAt-readAt)
                            +" "+(featureDone-startedAt)+" "+(finishedAt-featureDone)+" "+(deliveredAt-finishedAt)
                            +" "+(deliveredAt-frameTime)+" "+empty+" "+(result!=null && result.corners!=null));
                }
                outlinePending=false;
                boolean handedOff=false;
                try {
                    if (!activeOutlineSession(tracker,cameraGeneration) || !portableDocumentPreview()
                            || SystemClock.uptimeMillis()-frameTime>=GUIDE_MAX_AGE_MS) return;
                    if (empty) publicOutlineReset();
                    seenByAuto(seen,corners!=null);
                    publishPortableOutline(corners,w,h,frameTime,captureEvidence);
                    if (result!=null && result.needsModel && (corners==null || captureEvidence)
                            && !previewModelPending && frameTime>=retryPreviewModelAt
                            && ScanRust.previewModelReady(this)) {
                        handedOff=refinePortableOutline(frame,w,h,frameTime,tracker,cameraGeneration);
                    }
                } finally {
                    if (!handedOff) frame.recycle();
                }
            });
        }, () -> ui.post(() -> outlinePending=false))) {
            outlinePending=false;
            return;
        }
        latestPortableFrame=frameTime;
    }

    private boolean refinePortableOutline(Bitmap frame,int w,int h,long frameTime,Object tracker,long cameraGeneration) {
        if (previewModelThread==null) {
            previewModelThread=new HandlerThread("pdfcraft-preview-model",android.os.Process.THREAD_PRIORITY_BACKGROUND);
            previewModelThread.start();
            previewModelWorker=new Handler(previewModelThread.getLooper());
        }
        previewModelPending=true;
        boolean queued=previewModelWorker.post(()->{
            long startedAt=SystemClock.uptimeMillis();
            float[] detected=null;
            try {
                detected=ScanRust.modelCorners(this,frame,true);
                if (detected!=null && PageCorners.rejectAperture(frame,detected)) detected=null;
            } catch (RuntimeException | LinkageError | OutOfMemoryError error) {
                android.util.Log.w("PdfCraftScan","Could not refine the live border",error);
            } finally { frame.recycle(); }
            final float[] quad=detected;
            final long finishedAt=SystemClock.uptimeMillis();
            ui.post(()->{
                if (android.util.Log.isLoggable("PdfCraftOutline",android.util.Log.DEBUG)) {
                    android.util.Log.d("PdfCraftOutline","model "+frameTime+" "+(startedAt-frameTime)
                            +" "+(finishedAt-startedAt)+" "+(SystemClock.uptimeMillis()-finishedAt)
                            +" "+(latestPortableFrame!=frameTime)+" "+(quad!=null));
                }
                previewModelPending=false;
                if (!activeOutlineSession(tracker,cameraGeneration) || !portableDocumentPreview()) return;
                long now=SystemClock.uptimeMillis();
                if (latestPortableFrame!=frameTime || now-frameTime>=GUIDE_MAX_AGE_MS) {
                    // Repeatedly running an inference that always misses the next
                    // observation competes with the current frame on slower hardware.
                    retryPreviewModelAt=now+1500;
                    return;
                }
                retryPreviewModelAt=now+SHUTTER_SAMPLE_MS;
                if (quad!=null) publishPortableOutline(quad,w,h,frameTime,true);
            });
        });
        if (!queued) previewModelPending=false;
        return queued;
    }

    private void publishPortableOutline(float[] quad,int w,int h,long frameTime,boolean captureEvidence) {
        handleOutline(quad,w,h,captureEvidence);
        if (quad!=null && publicOutline.accepted(quad)) {
            ui.removeCallbacks(expireGuide);
            ui.postAtTime(expireGuide,frameTime+GUIDE_MAX_AGE_MS);
        }
    }

    private void expirePortableGuide() {
        publicOutlineReset();
        if(resumed && !taking && !saving && session!=null && portableDocumentPreview()){
            handleOutline(null,preview.getWidth(),preview.getHeight());
        }
    }

    private void publicOutlineReset() {
        ui.removeCallbacks(expireGuide);
        publicOutline.reset();
    }

    private void resetBookMonitor() {
        autoShutter.reset(SystemClock.uptimeMillis());
        nextShutterSample=0;
        publicOutlineReset();
        previewSamples=previewFound=previewHeld=0;
        retryPreviewModelAt=0;
        bookGeneration++;
        if (guides != null) guides.setOutline(null);
        outlineSession=new Object();
        portablePage=new PartialPage();
        nextBookOutline=0;
        bookFailureLogged=false;
        bookNetworks=BookReadyOption.on(this);
        bookTurn.setNetworks(bookNetworks);
        bookTurn.reset();
    }

    /** #1207/#1212: true while preview frames are copied on [io] rather than on the UI thread. */
    private boolean framesOffUiNow() {
        return framesOffUi && surface!=null && frameCopyFailures<CameraFrames.MAX_FAILURES;
    }

    /** Book mode's 224 px frame, its corners and its 16 x 16 sample, read on [io] instead of the UI thread. */
    private void scheduleBookFrame() {
        if (bookFramePending) return;
        long now=SystemClock.uptimeMillis();
        boolean outline=now>=nextBookOutline;
        boolean sample=autoCapture && !bookPending;
        if (!outline && !sample) return;
        if (outline) nextBookOutline=now+SHUTTER_SAMPLE_MS;
        Object tracker=outlineSession;
        long cameraGeneration=generation;
        int w=preview.getWidth(), h=preview.getHeight();
        bookFramePending=true;
        if (!onFrame(224, frame -> {
            float[] found=null;
            byte[] values=null;
            try {
                if (outline) found=PageCorners.detect(frame);
                if (sample) values=BookTurn.sample(frame);
            } catch (RuntimeException | LinkageError | OutOfMemoryError error) {
                android.util.Log.w("PdfCraftScan","Could not read the book frame",error);
            } finally { frame.recycle(); }
            final float[] quad=found;
            final byte[] seen=values;
            ui.post(() -> {
                bookFramePending=false;
                if (scene!=CaptureScenes.BOOK || tracker!=outlineSession || cameraGeneration!=generation
                        || !resumed || taking || saving || session==null) return;
                if (outline) handleOutline(quad,w,h);
                if (seen!=null) monitorBookSample(seen,now);
            });
        }, () -> ui.post(() -> bookFramePending=false))) bookFramePending=false;
    }

    private void monitorBook(Bitmap image, long now) {
        if(!autoCapture||taking||saving||bookPending)return;
        monitorBookSample(BookTurn.sample(image),now);
    }

    private void monitorBookSample(byte[] values, long now) {
        if(!autoCapture||taking||saving||bookPending)return;
        if (bookThread==null) {
            bookThread=new HandlerThread("pdfcraft-book-shutter",android.os.Process.THREAD_PRIORITY_BACKGROUND);
            bookThread.start();
            bookWorker=new Handler(bookThread.getLooper());
        }
        Object tracker=outlineSession;
        long cameraGeneration=generation;
        boolean option=bookNetworks;
        bookPending=true;
        if (!bookWorker.post(()->{
            long startedAt=SystemClock.uptimeMillis();
            boolean fire=false, asked=false, failed=false;
            float chance=-1f;
            try {
                fire=bookTurn.observe(values,now);
                asked=bookTurn.networksAsked();
                failed=bookTurn.networksFailed();
                chance=bookTurn.chance();
            } catch (Throwable error) {
                // any failure (an OutOfMemoryError in the model run too) must still clear bookPending below
                android.util.Log.w("PdfCraftScan","Book shutter sample failed",error);
                fire=false;
            }
            long ms=SystemClock.uptimeMillis()-startedAt;
            final boolean shoot=fire, networks=asked, broken=failed;
            final float smoothed=chance;
            ui.post(()->{
                bookPending=false;
                if (broken && !bookFailureLogged) {
                    bookFailureLogged=true;
                    BookReadyOption.failed();
                }
                if (!shoot || scene!=CaptureScenes.BOOK || !autoCapture || taking || saving
                        || tracker!=outlineSession || cameraGeneration!=generation || !resumed || session==null) return;
                BookReadyOption.fired(option, networks, smoothed, ms);
                capture();
            });
        })) bookPending=false;
    }
    /** What Auto sees: once the page it took has gone or changed, the wait for a still page starts afresh. */
    private void seenByAuto(byte[] view,boolean page){
        if(!batch||!onceEach||!autoCapture)return;
        if(autoOnce.saw(view,page,SystemClock.uptimeMillis()))autoShutter.reset(SystemClock.uptimeMillis());
    }
    private void handleOutline(float[] q,int frameWidth,int frameHeight){
        handleOutline(q,frameWidth,frameHeight,true);
    }
    private void handleOutline(float[] q,int frameWidth,int frameHeight,boolean captureEvidence){
        io.github.artcraftandroid.pdfcraft.core.ScanShutterPhase state=null;
        long now=SystemClock.uptimeMillis();
        boolean fast=portableDocumentPreview();
        float[] visual=fast ? publicOutline.observe(q,frameWidth,frameHeight,now) : q;
        if(fast){
            if(previewSamples==0)previewWindow=now;
            previewSamples++;
            if(q!=null)previewFound++;
            if(visual!=q)previewHeld++;
            if(previewSamples==30){
                CameraCaptureDiagnostics.tracking(previewSamples,previewFound,previewHeld,now-previewWindow);
                previewSamples=previewFound=previewHeld=0;
            }
        }
        if(!captureEvidence || (fast && visual!=q))q=null; // A held guide is never shutter evidence.
        // The outline can follow every fresh frame. Preserve the shutter's evidence window in time.
        if(scene!=CaptureScenes.BOOK&&session!=null&&!taking&&!saving&&(!fast||q==null||now>=nextShutterSample)){
            int w=Math.max(1,frameWidth),h=Math.max(1,frameHeight);
            state=autoShutter.update(q,w,h,dp(7),dp(10),now);
            nextShutterSample=q==null ? 0 : now+SHUTTER_SAMPLE_MS;
            if(q!=null&&!fast)q=autoShutter.retainedCorners();
        }
        showOutline(fast ? visual : q);
        // Keep the outline steady in manual mode without arming the automatic shutter.
        if(!autoCapture || state==null)return;
        switch (state) {
            case CLOSER: status.setText(CameraActivity.this.getString(R.string.scan_caption_move_closer_to_the_page)); break;
            case NOT_FOUND: status.setText(CameraActivity.this.getString(R.string.scan_caption_align_the_document_inside_the_frame)); break;
            case HOLD: status.setText(CameraActivity.this.getString(R.string.scan_caption_hold_steady)); break;
            case CAPTURE:
                if (q == null) break;
                if (batch && onceEach && !autoOnce.ready()) status.setText(CameraActivity.this.getString(R.string.scan_caption_captured_count, pages.size()));
                else capture();
                break;
            default: break;
        }
    }
    private final class Guides extends View{
        private final Path outline = new Path();
        private final OutlineTransition transition = new OutlineTransition();
        private final boolean checkMixedCorners = OverlapCrop.enabled(CameraActivity.this);
        private final float[] painted = new float[8];
        /**
         * [next] is in shares of the frame copy; [quad] keeps it so for the live filter and the
         * shutter. [shown] is where the view shows it: with #1212's switch, through the preview's
         * crop (the frame copy is the whole camera picture, the view a part of it).
         */
        void setOutline(float[] next) {
            long now = SystemClock.uptimeMillis();
            if (quad != null && java.util.Arrays.equals(quad, next)) return;
            float[] view = outlineOnView ? LiveCapture.onView(next, viewMatrix, getWidth(), getHeight()) : next;
            if (shown != null) transition.draw(shown, painted, now);
            boolean fast=portableDocumentPreview();
            transition.update((fast || checkMixedCorners) && shown != null ? painted : null, view, getWidth(), getHeight(), now, fast);
            quad = next;
            shown = view;
        }
        final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);float[] quad, shown;float focusX,focusY;long focusUntil;
        Guides(Context c){super(c);setContentDescription(CameraActivity.this.getString(R.string.scan_caption_document_framing_and_tap_to_focus_area));}
        @Override protected void onDraw(Canvas c){
            float w=getWidth(),h=getHeight();p.setStyle(Paint.Style.STROKE);
            if(grid){p.setColor(0x55ffffff);p.setStrokeWidth(dp(1));for(int i=1;i<3;i++){c.drawLine(w*i/3,0,w*i/3,h,p);c.drawLine(0,h*i/3,w,h*i/3,p);}}
            if(idCard){
                float rw=w*.86f,rh=rw/1.586f,cy=h*.5f;p.setColor(TEAL);p.setStrokeWidth(dp(2));
                c.drawRoundRect((w-rw)/2,cy-rh/2,(w+rw)/2,cy+rh/2,dp(5),dp(5),p);
            } else if(shown!=null){
                if (transition.draw(shown, painted, SystemClock.uptimeMillis())) postInvalidateOnAnimation();
                outline.rewind();
                outline.moveTo(painted[0]*w,painted[1]*h);
                for(int i=1;i<4;i++) outline.lineTo(painted[i*2]*w,painted[i*2+1]*h);
                outline.close();
                p.setStyle(Paint.Style.FILL);p.setColor(0x2250dfc3);c.drawPath(outline,p);p.setStyle(Paint.Style.STROKE);p.setColor(TEAL);p.setStrokeWidth(dp(2));c.drawPath(outline,p);
            }else{
                p.setColor(0xccffffff);p.setStrokeWidth(dp(2));float x=w*.12f,y=h*.15f,z=dp(19);
                for(int a=-1;a<=1;a+=2)for(int b=-1;b<=1;b+=2){
                    float xx=a<0?x:w-x,yy=b<0?y:h-y;c.drawLine(xx,yy,xx-a*z,yy,p);c.drawLine(xx,yy,xx,yy-b*z,p);}
            }
            if(SystemClock.uptimeMillis()<focusUntil){p.setColor(0xffffd870);p.setStrokeWidth(dp(2));float s=dp(24);c.drawRect(focusX-s,focusY-s,focusX+s,focusY+s,p);postInvalidateDelayed(950);}
        }
    }
}
