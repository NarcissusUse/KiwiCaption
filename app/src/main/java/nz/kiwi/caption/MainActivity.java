package nz.kiwi.caption;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.media.*;
import android.net.ConnectivityManager;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.util.Log;
import android.view.WindowManager;

import java.io.IOException;
import java.util.Locale;
import java.util.concurrent.*;
import java.util.function.*;

public final class MainActivity extends Activity {
    private final Handler main=new Handler(Looper.getMainLooper());
    private final ExecutorService capture=Executors.newSingleThreadExecutor();
    private final ExecutorService translations=Executors.newSingleThreadExecutor();
    private final ExecutorService downloads=Executors.newSingleThreadExecutor();
    private CaptionUi ui;
    private History history;
    private ModelStore store;
    private SpeechEngine speech;
    private Refiner refiner;
    private java.io.File refinerDir;
    private Pipeline pipeline;
    private LlmTranslator translator;
    private DraftPreview preview;
    private volatile boolean listening, destroyed, cancelDownload;
    private boolean ready, loading, downloading, front, stopping, permissionStart;
    private int count;
    private long start, nextThermalCheck;
    private boolean warm;
    private String partial="", lastEnglish=null;
    private String heard="";   // capture thread: last streaming draft
    private final Runnable tick=new Runnable() {
        public void run() {
            if(!listening)return;
            long now=SystemClock.elapsedRealtime();
            long s=(now-start)/1000;
            if (Build.VERSION.SDK_INT >= 29 && now >= nextThermalCheck) {
                nextThermalCheck=now+10_000;
                PowerManager power=getSystemService(PowerManager.class);
                int heat=power.getCurrentThermalStatus();
                boolean pause=heat>=PowerManager.THERMAL_STATUS_SEVERE
                        || (warm && heat>=PowerManager.THERMAL_STATUS_MODERATE);
                if (pause!=warm) {
                    warm=pause;
                    preview.suspend(warm);
                    ui.status(warm?"温度较高，暂缓中文预览":"正在聆听", true, true);
                }
            }
            ui.timer(String.format(Locale.ROOT,"%02d:%02d",s/60,s%60));
            main.postDelayed(this,500);
        }
    };

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        store=ModelStore.preferred(this);
        ui=new CaptionUi(this,this::toggle,()->history.show(),this::chooseModel);
        ui.model(store.version());
        history=new History(this,(en,callback)->translate(en,null,zh->{},callback),this::refreshLine);
        history.setOnCurrentDeleted(ui::clear);
        ui.setOnLineClick(history::edit);
        setContentView(ui.root());
        prepare();
    }

    // ---- models ----------------------------------------------------------------------------

    private void chooseModel(){
        if(listening || stopping || downloading || loading || permissionStart){
            android.widget.Toast.makeText(this,"请先停止聆听或等待当前操作完成",android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        ModelStore other=new ModelStore(this,!store.v3);
        String action=other.allReady()?"切换到 ":"下载并切换到 ";
        String size=other.allReady()?"（已下载）":"（"+gb(other.missingBytes())+"）";
        new AlertDialog.Builder(this).setTitle("英语复核模型 · Parakeet "+store.version())
            .setMessage("v2 专用于英语，v3 支持多种欧洲语言。两者都使用新西兰地名词表。字幕仍为英语和简体中文。\n\n切换会保留已下载的模型，实时识别和翻译模型共用。")
            .setNegativeButton("取消",null)
            .setPositiveButton(action+other.version()+size,(d,w)->{
                if(other.allReady())activate(other);
                else confirmDownload(other);
            }).show();
    }

    private void activate(ModelStore next){
        if(next!=store){
            ready=false;
            store=next;
            ui.model(store.version());
        }
        prepare();
    }

    private void prepare(){
        if(ready||loading||downloading)return;
        if(!store.allReady()){offerDownload(null);return;}
        loading=true;
        ui.setup("正在加载本机模型…","加载中","mic","正在加载模型","识别和翻译模型约 2 GB，需要十几秒",false);
        capture.execute(()->{
            try {
                if(speech==null)speech=new SpeechEngine(store.file("stream"));
                if(refiner!=null && !refinerDir.equals(store.refinerDir())){
                    if(pipeline!=null){pipeline.close();pipeline=null;}
                    refiner.close();refiner=null;
                }
                if(refiner==null){
                    refinerDir=store.refinerDir();
                    refiner=new Refiner(refinerDir,2);
                }
                if(pipeline==null)pipeline=new Pipeline(refiner,new VoiceGate(getAssets()),
                        en->post(()->commit(en)),()->post(()->draft(partial)));
                if(translator==null)translator=new LlmTranslator(store.file(ModelStore.MT_FILE),4);
                post(()->{
                    if(preview==null)preview=new DraftPreview(main,translations,translator,ui::draft);
                    store.remember(this);
                    loading=false;ready=true;ui.status("离线就绪",false,true);
                });
            } catch(Exception | LinkageError e){
                Log.e("Kiwi","Model initialization",e);
                post(()->{loading=false;ui.setup("模型加载失败，点击重试","重新加载","mic","模型加载失败",String.valueOf(e.getMessage()),true);});
            }
        });
    }
    private void offerDownload(String problem){
        long missing=store.missingBytes();
        String size=gb(missing);
        ui.setup(problem!=null?problem:"需要下载模型","下载模型（"+size+"）","down","首次使用需下载模型",
                "共约 "+gb(store.totalBytes())+"，建议连接 Wi-Fi，可随时暂停和续传。\n下载完成后，识别和翻译全程在手机上离线运行，不上传录音和文字。",true);
    }
    private void confirmDownload(ModelStore target){
        ConnectivityManager cm=getSystemService(ConnectivityManager.class);
        boolean metered=cm!=null && cm.isActiveNetworkMetered();
        new AlertDialog.Builder(this).setTitle("下载离线模型")
            .setMessage("需要下载约 "+gb(target.missingBytes())+"，跳过已就绪的文件。\n\n"
                +"完整配置包含实时识别 137 MB、Parakeet "+target.version()+(target.v3?" 672 MB":" 661 MB")+" 和英译中翻译 1.35 GB。\n\n"
                +(metered?"当前是计费网络（如移动数据），建议改用 Wi-Fi。\n\n":"")
                +"文件来自 Hugging Face（失败时改用镜像），每个文件都会核对 SHA-256。")
            .setNegativeButton("取消",null).setPositiveButton(metered?"仍然下载":"开始下载",(d,w)->startDownload(target)).show();
    }
    private void startDownload(ModelStore target){
        if(downloading)return;
        downloading=true;cancelDownload=false;
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        ui.setup("正在连接…","暂停下载","stop","正在下载模型","请保持 App 在前台，可以随时暂停。",true);
        downloads.execute(()->{
            String problem=null;
            try{
                long[] shown={-1};
                target.download((done,total,file)->{
                    int pct=(int)(done*100/Math.max(1,total));
                    if(pct==shown[0])return;
                    shown[0]=pct;
                    String label=String.format(Locale.ROOT,"正在下载 %d%% · %s / %s",pct,gb(done),gb(total));
                    post(()->{if(downloading)ui.setup(label,"暂停下载","stop","正在下载模型","请保持 App 在前台，可以随时暂停。",true);});
                },()->cancelDownload||destroyed);
            }catch(InterruptedException e){
                problem="下载已暂停";
            }catch(IOException e){
                Log.e("Kiwi","Download",e);
                problem="下载失败，请检查网络后重试";
            }
            String result=problem;
            post(()->{
                downloading=false;
                getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                if(result==null && target.allReady())activate(target);
                else if(ready)ui.status(result+"，继续使用 "+store.version(),false,true);
                else offerDownload(result);
            });
        });
    }
    private static String gb(long bytes){
        return bytes>=1e9?String.format(Locale.ROOT,"%.2f GB",bytes/1e9):String.format(Locale.ROOT,"%.0f MB",bytes/1e6);
    }

    // ---- listening -------------------------------------------------------------------------

    private void post(Runnable action){main.post(()->{if(!destroyed)action.run();});}
    private void toggle(){
        if(downloading){cancelDownload=true;ui.setup("正在暂停…","暂停中","stop","正在下载模型","",false);return;}
        if(!ready){ if(store.allReady())prepare(); else confirmDownload(store); return; }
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
        if(listening||stopping||!front||!ready||downloading)return;
        count=0;partial="";lastEnglish=null;
        preview.start();pipeline.reset();history.begin();ui.clear();
        listening=true;start=SystemClock.elapsedRealtime();nextThermalCheck=0;warm=false;
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        ui.status("正在聆听",true,true);tick.run();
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
            while(listening){
                int n=mic.read(buf,0,buf.length,AudioRecord.READ_BLOCKING);
                if(n<=0)throw new IllegalStateException("AudioRecord.read "+n);
                double sum=0;
                for(int i=0;i<n;i++)sum+=(double)buf[i]*buf[i];
                float level=(float)Math.min(1,Math.sqrt(sum/n)/3900);
                post(()->ui.level(level));
                feed(buf,n);
            }
        }catch(Exception | LinkageError e) {
            Log.e("Kiwi","Microphone or recognizer",e);
            result="录音中断，请检查麦克风后重试";
        }finally{
            if(mic!=null)mic.release();
            try { finishFeed(); }
            catch(Exception e){ Log.e("Kiwi","Final segment",e); }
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
    /** Capture thread (and the instrumentation test): one block of 16 kHz PCM. */
    void feed(short[] buf,int n){
        pipeline.accept(buf,n);
        String current=speech.accept(buf,n);
        if(speech.isEndpoint()){
            pipeline.pause(speech.finishSegment());
            heard="";
            post(()->draft(""));
        }else if(!current.equals(heard)){
            heard=current;
            post(()->draft(current));
        }
    }
    /** Capture thread: flush the last words and wait until they are committed. */
    void finishFeed() throws Exception {
        heard="";
        post(()->preview.stop());
        pipeline.finish(speech.finishSegment()).get(120,TimeUnit.SECONDS);
    }
    private void stopListening(){
        if(!listening)return;
        listening=false; stopping=true;
        preview.stop();
        main.removeCallbacks(tick);
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        ui.status("正在完成最后一句…",false,false);
    }
    void draft(String en){
        partial=en;
        String held=pipeline.pending();
        String shown=held.isEmpty()?en:en.isEmpty()?held:held+" "+en;
        preview.show(Glossary.withMacrons(shown.trim()));
    }
    void commit(String raw){
        String en=Glossary.withMacrons(raw.trim());
        if(en.isEmpty())return;
        int index=count++;
        preview.clear();
        ui.commit(en,"…");
        history.append(en,"");
        String previous=lastEnglish;
        lastEnglish=en;
        translate(en,previous,zh->ui.update(index,en,zh),zh->{
            history.translated(index,en,zh);
            if(history.english(index).isEmpty())ui.update(index,en,zh);
            else refreshLine(index);
        });
        draft(partial);
    }
    private void refreshLine(int index){
        ui.update(index,history.english(index),history.chinese(index));
    }
    private void translate(String en,String previous,Consumer<String> partialZh,Consumer<String> callback){
        // A history edit may arrive while models are still loading. Let History offer a retry.
        if(preview==null || destroyed){callback.accept("");return;}
        preview.submitTranslation(()->{
            if(destroyed)return;
            try{
                long[] last={0};
                String zh=translator.translate(en,previous,text->{
                    long now=SystemClock.uptimeMillis();
                    if(now-last[0]<120 || text.isEmpty())return;
                    last[0]=now;
                    post(()->partialZh.accept(text));
                },()->destroyed);
                if(!destroyed)post(()->callback.accept(zh.isEmpty()?"未能翻译，点按重试":zh));
            }catch(Exception e){
                Log.e("Kiwi","Translation",e);
                post(()->callback.accept("翻译失败，点按重试"));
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
        destroyed=true; listening=false; cancelDownload=true; main.removeCallbacksAndMessages(null);
        if(preview!=null)preview.stop();
        if(translator!=null)translator.cancel();
        capture.execute(()->{
            if(speech!=null)speech.close();
            if(pipeline!=null)pipeline.close();
            if(refiner!=null)refiner.close();
            translations.execute(()->{if(translator!=null)translator.close();});
            translations.shutdown();
        });
        capture.shutdown();downloads.shutdown();super.onDestroy();
    }
}
