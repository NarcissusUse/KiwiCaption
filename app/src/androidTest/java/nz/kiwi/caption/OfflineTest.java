package nz.kiwi.caption;
import android.app.*;
import android.content.*;
import android.net.ConnectivityManager;
import android.os.*;
import android.util.Log;
import java.nio.*;
import java.io.*;
import java.lang.reflect.Field;
import java.util.concurrent.*;

/**
 * End-to-end check with the network switched off: models from the app's model folder, a PCM
 * recording fed through the real two-pass pipeline and translator. Arguments:
 *   pcm=/path/on/device.pcm   (16 kHz mono s16le; default: test asset voice.pcm)
 *   realtime=true             feed at speaking speed, to measure caption lag
 */
public class OfflineTest extends Instrumentation {
    private Bundle args;
    @Override public void onCreate(Bundle args){super.onCreate(args);this.args=args;start();}
    private static Object field(Object object,String name) throws Exception{
        Field f=object.getClass().getDeclaredField(name);f.setAccessible(true);return f.get(object);
    }
    @Override public void onStart(){
        Bundle report=new Bundle();
        try{
            Context c=getTargetContext();
            ConnectivityManager cm=c.getSystemService(ConnectivityManager.class);
            if(cm.getActiveNetwork()!=null)throw new AssertionError("network is on: switch off Wi-Fi and data first");
            MainActivity activity=(MainActivity)startActivitySync(new Intent(c,MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            long loadStart=SystemClock.elapsedRealtime(),deadline=loadStart+180000;
            while(!((boolean)field(activity,"ready")) && SystemClock.elapsedRealtime()<deadline){
                waitForIdleSync();SystemClock.sleep(200);
            }
            if(!(boolean)field(activity,"ready"))throw new AssertionError("loading failed or models missing");
            report.putLong("loadMillis",SystemClock.elapsedRealtime()-loadStart);
            History h=(History)field(activity,"history");
            Pipeline p=(Pipeline)field(activity,"pipeline");
            runOnMainSync(()->{p.reset();h.begin();});
            boolean realtime="true".equals(args.getString("realtime"));
            String path=args.getString("pcm");
            byte[] data=new byte[2560];short[] block=new short[1280];
            long begin=SystemClock.elapsedRealtime(),samples=0;
            try(InputStream stream=new BufferedInputStream(path!=null?new FileInputStream(path):getContext().getAssets().open("voice.pcm"))){
                int n;
                while((n=stream.read(data))>0){
                    int k=n/2;
                    ByteBuffer.wrap(data,0,k*2).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(block,0,k);
                    activity.feed(block,k);
                    samples+=k;
                    if(realtime){long due=begin+samples*1000/16000-SystemClock.elapsedRealtime();if(due>0)SystemClock.sleep(due);}
                }
            }
            long audioEnd=SystemClock.elapsedRealtime();
            activity.finishFeed();
            waitForIdleSync();   // commits posted by the pipeline queue their translations
            // Barrier behind every translation; then let posted UI updates run.
            ExecutorService t=(ExecutorService)field(activity,"translations");
            t.submit(()->{}).get(300,TimeUnit.SECONDS);
            waitForIdleSync();
            report.putLong("audioMillis",samples*1000/16000);
            report.putLong("feedMillis",audioEnd-begin);
            report.putLong("tailMillis",SystemClock.elapsedRealtime()-audioEnd);
            StringBuilder result=new StringBuilder();
            int[] lines={0};
            runOnMainSync(()->{
                for(int i=0;!h.english(i).isEmpty();i++){result.append(h.english(i)).append(" | ").append(h.chinese(i)).append("\n");lines[0]++;}
                h.end();
            });
            report.putString("transcript",result.toString());
            Log.i("KiwiTest","Transcript\n"+result);
            if(lines[0]==0)throw new AssertionError("empty transcript");
            if(!result.toString().matches("(?s).*?[一-龥].*") || result.toString().contains("重试"))
                throw new AssertionError("no translation");
            finish(Activity.RESULT_OK,report);
        }catch(Throwable e){
            Log.e("KiwiTest","Failure",e);report.putString("failure",e.toString());finish(Activity.RESULT_CANCELED,report);
        }
    }
}
