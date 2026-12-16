package nz.kiwi.caption;
import android.app.*;
import android.content.*;
import android.os.*;
import android.util.Log;
import java.nio.*;
import java.io.*;
import java.lang.reflect.Field;
import java.util.*;

public class OfflineTest extends Instrumentation {
    @Override public void onCreate(Bundle args){super.onCreate(args);start();}
    private static Object field(Object object,String name) throws Exception{
        Field f=object.getClass().getDeclaredField(name);f.setAccessible(true);return f.get(object);
    }
    @Override public void onStart(){
        Bundle report=new Bundle();
        try{
            Context c=getTargetContext();
            if(c.checkSelfPermission("android.permission.INTERNET")==0)throw new AssertionError("network permission");
            MainActivity activity=(MainActivity)startActivitySync(new Intent(c,MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            long deadline=SystemClock.elapsedRealtime()+30000;
            while(!((boolean)field(activity,"ready")) && SystemClock.elapsedRealtime()<deadline){
                waitForIdleSync();SystemClock.sleep(100);
            }
            if(!(boolean)field(activity,"ready"))throw new AssertionError("loading failed");
            History h=(History)field(activity,"history");
            runOnMainSync(h::begin);
            SpeechEngine recognizer=(SpeechEngine)field(activity,"speech");
            List<String> lines=new ArrayList<>();
            byte[] data=new byte[2560];short[] block=new short[1280];
            long total=0;String last="";
            try(InputStream stream=new BufferedInputStream(getContext().getAssets().open("voice.pcm"))){
                int n;
                while((n=stream.read(data))>0){
                    ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(block,0,n/2);
                    long t=SystemClock.elapsedRealtime();
                    String text=recognizer.accept(block,n/2);
                    total+=SystemClock.elapsedRealtime()-t;
                    if(!text.equals(last)){runOnMainSync(()->activity.draft(text));last=text;}
                    if(recognizer.isEndpoint()){
                        String en=recognizer.finishSegment();
                        if(!en.isEmpty()){lines.add(en);runOnMainSync(()->activity.commit(en));}
                        last="";
                    }
                }
            }
            String tail=recognizer.finishSegment();
            if(!tail.isEmpty()){lines.add(tail);runOnMainSync(()->activity.commit(tail));}
            if(lines.isEmpty())throw new AssertionError("empty transcript");
            report.putLong("asrMillis",total);
            ((java.util.concurrent.ExecutorService)field(activity,"translations")).submit(()->{}).get(40,java.util.concurrent.TimeUnit.SECONDS);
            waitForIdleSync();
            StringBuilder result=new StringBuilder();
            runOnMainSync(()->{
                for(int i=0;i<lines.size();i++)result.append(h.english(i)).append(" | ").append(h.chinese(i)).append("\n");
                h.end();
            });
            report.putString("transcript",result.toString());
            Log.i("KiwiTest","Transcript "+result);
            if(!result.toString().matches("(?s).*?[一-龥].*") || result.toString().contains("重试"))
                throw new AssertionError("no translation");
            SystemClock.sleep(4000);
            finish(Activity.RESULT_OK,report);
        }catch(Throwable t){
            Log.e("KiwiTest","Failure",t);report.putString("failure",t.toString());finish(Activity.RESULT_CANCELED,report);
        }
    }
}
