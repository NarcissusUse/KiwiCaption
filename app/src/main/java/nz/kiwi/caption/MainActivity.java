package nz.kiwi.caption;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.media.*;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.util.Log;
import android.view.WindowManager;

import java.util.Locale;
import java.util.concurrent.*;
import java.util.function.*;

public final class MainActivity extends Activity {
    private final Handler main=new Handler(Looper.getMainLooper());
    private final ExecutorService capture=Executors.newSingleThreadExecutor();
    private final ExecutorService translations=Executors.newSingleThreadExecutor();
    private CaptionUi ui;
    private History history;
    private SpeechEngine speech;
    private Translator translator;
    private volatile boolean listening, destroyed;
    private boolean ready, front, stopping, permissionStart;
    private volatile int segment;
    private int count, previews, lastPreview;
    private volatile int newestDraft;
    private long start;
    private String partial="", preview="", lastRequest="";
    private long previewTime;
    private final Runnable tick=new Runnable() {
        public void run() {
            if(!listening)return;
            long s=(SystemClock.elapsedRealtime()-start)/1000;
            ui.timer(String.format(Locale.ROOT,"%02d:%02d",s/60,s%60));
            main.postDelayed(this,500);
        }
    };

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        ui=new CaptionUi(this,this::toggle,()->history.show());
        history=new History(this,(en,callback)->translate(en,()->false,callback),this::refreshLine);
        history.setOnCurrentDeleted(ui::clear);
        ui.setOnLineClick(history::edit);
        setContentView(ui.root());
        prepare();
    }
    private void prepare(){
        ui.status("正在加载本机模型…",false,false);
        capture.execute(()->{
            try {
                if(speech==null)speech=new SpeechEngine(getApplicationContext());
                if(translator==null)translator=Translator.open(getApplicationContext());
                post(()->{ready=true;ui.status("离线就绪",false,true);});
            } catch(Exception | LinkageError e){
                Log.e("Kiwi","Model initialization",e);
                post(()->ui.status("模型加载失败，点击重试",false,true));
            }
        });
    }
    private void post(Runnable action){main.post(()->{if(!destroyed)action.run();});}
    private void toggle(){
        if(!ready){prepare();return;}
        if(listening){stopListening();return;}
        if(stopping || !front)return;
        if(checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED){
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO},13);return;
        }
        begin();
    }
    @Override public void onRequestPermissionsResult(int code,String[] permissions,int[] grants){
        super.onRequestPermissionsResult(code,permissions,grants);
        if(code!=13)return;
        if(grants.length>0 && grants[0]==PackageManager.PERMISSION_GRANTED){
            if(front)begin();else permissionStart=true;
        } else {
            ui.status("未获得麦克风权限",false,true);
            new AlertDialog.Builder(this).setTitle("需要麦克风权限")
              .setMessage("语音只在本机处理，不保存录音。请允许使用 App 时访问麦克风。")
              .setNegativeButton("取消",null).setPositiveButton("前往设置",(d,w)->
                startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+getPackageName())))).show();
        }
    }
    private void begin(){
        if(listening||stopping||!front)return;
        count=0;segment++; resetDraft();history.begin();ui.clear();
        listening=true;start=SystemClock.elapsedRealtime();tick.run();
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        ui.status("正在聆听",true,true);
        capture.execute(this::record);
    }
    private void record(){
        AudioRecord mic=null;
        String result="已停止";
        try {
            int mono=AudioFormat.CHANNEL_IN_MONO,pcm=AudioFormat.ENCODING_PCM_16BIT;
            int min=AudioRecord.getMinBufferSize(16000,mono,pcm);
            if(min<=0)throw new IllegalStateException("16 kHz audio unavailable");
            mic=new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION,16000,mono,pcm,Math.max(min*4,64000));
            if(mic.getState()!=AudioRecord.STATE_INITIALIZED)throw new IllegalStateException("Mic failed");
            if(listening)mic.startRecording();
            short[] buf=new short[1280];
            String last="";
            while(listening){
                int n=mic.read(buf,0,buf.length,AudioRecord.READ_BLOCKING);
                if(n<=0)throw new IllegalStateException("AudioRecord.read "+n);
                double sum=0;
                for(int i=0;i<n;i++)sum+=(double)buf[i]*buf[i];
                float level=(float)Math.min(1,Math.sqrt(sum/n)/3900);
                post(()->ui.level(level));
                String current=speech.accept(buf,n);
                if(speech.isEndpoint()){
                    String en=speech.finishSegment();
                    if(!en.isEmpty()||!last.isEmpty())post(()->commit(en));
                    last="";
                }else if(!current.equals(last)){
                    last=current;
                    post(()->draft(current));
                }
            }
        }catch(Exception | LinkageError e) {
            Log.e("Kiwi","Microphone or recognizer",e);
            result="录音中断，请检查麦克风后重试";
        }finally{
            if(mic!=null)mic.release();
            try {
                String en=speech.finishSegment();
                if(!en.isEmpty())post(()->commit(en));
            }catch(RuntimeException e){ Log.e("Kiwi","Final segment",e); }
            String message=result;
            post(()->{
                stopListening();
                // Queue a barrier behind all final translations, after their UI tasks were posted.
                translations.execute(()->post(()->{
                    history.end();stopping=false;
                    ui.draft("","");ui.status(message,false,true);
                }));
            });
        }
    }
    private void stopListening(){
        if(!listening)return;
        listening=false; stopping=true;
        main.removeCallbacks(tick);
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        ui.status("正在完成最后一句…",false,false);
    }
    private void resetDraft(){
        partial=preview=lastRequest="";previewTime=0;previews=lastPreview=newestDraft=0;
    }
    void draft(String en){
        partial=en;
        ui.draft(en,preview);
        long now=SystemClock.elapsedRealtime();
        if(en.isEmpty() || now-previewTime<660 || en.equals(lastRequest))return;
        if(en.indexOf(' ')<0 && en.length()<6)return;
        final int token=segment, req=++previews;
        previewTime=now; lastRequest=en;newestDraft=req;
        translate(en,()->segment!=token || !listening,zh->{
            if(segment!=token || req<=lastPreview)return;
            lastPreview=req;preview=zh;ui.draft(partial,preview);
        },req);
    }
    void commit(String raw){
        segment++;
        String en=English.finish(raw);
        String initial=raw.equals(lastRequest)&&lastPreview==previews?preview:"";
        resetDraft();
        if(en.isEmpty()){ui.draft("","");return;}
        int index=count++;
        ui.commit(en,initial.isEmpty()?"正在翻译…":initial);
        history.append(en,initial);
        translate(en,()->false,zh->{
            history.translated(index,en,zh);
            if(history.english(index).isEmpty())ui.update(index,en,zh);
            else refreshLine(index);
        });
    }
    private void refreshLine(int index){
        ui.update(index,history.english(index),history.chinese(index));
    }
    private void translate(String en,BooleanSupplier cancel,Consumer<String> callback){
        translate(en,cancel,callback,0);
    }
    private void translate(String en,BooleanSupplier cancel,Consumer<String> callback,int previewId){
        translations.execute(()->{
            // Skip superseded queued drafts, but let an in-flight draft finish to avoid starvation.
            if(destroyed||cancel.getAsBoolean()||(previewId!=0 && previewId!=newestDraft))return;
            try{
                String zh=translator.translate(en,()->destroyed||cancel.getAsBoolean());
                if(!destroyed&&!cancel.getAsBoolean())
                    post(()->callback.accept(zh.isEmpty()?"未能翻译，点按重试":zh));
            }catch(Exception e){
                Log.e("Kiwi","Translation",e);
                if(!cancel.getAsBoolean())post(()->callback.accept("翻译失败，点按重试"));
            }
        });
    }
    @Override protected void onResume(){
        super.onResume();front=true;
        if(permissionStart){permissionStart=false;toggle();}
    }
    @Override protected void onPause(){
        front=false;stopListening();super.onPause();
    }
    @Override protected void onActivityResult(int code,int result,Intent data){
        super.onActivityResult(code,result,data);history.onActivityResult(code,result,data);
    }
    @Override protected void onDestroy(){
        destroyed=true; listening=false;main.removeCallbacksAndMessages(null);
        capture.execute(()->{
            if(speech!=null)speech.close();
            translations.execute(()->{try{if(translator!=null)translator.close();}catch(Exception ignored){}});
            translations.shutdown();
        });
        capture.shutdown();super.onDestroy();
    }
}
