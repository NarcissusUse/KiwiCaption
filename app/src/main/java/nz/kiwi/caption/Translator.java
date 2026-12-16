package nz.kiwi.caption;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import ai.onnxruntime.*;
import java.io.*;
import java.nio.*;
import java.nio.channels.FileChannel;
import java.util.*;
import java.util.function.BooleanSupplier;

/** Single-worker Marian inference. Cross-attention keys remain owned by the first decoder result. */
final class Translator implements AutoCloseable {
    private final OrtEnvironment env = OrtEnvironment.getEnvironment();
    private final OrtSession encoder, decoder;
    private final MarianTokenizer tokenizer;
    private final float[] scores=new float[65001];
    private final List<String> past = new ArrayList<>();
    private final ByteBuffer source, target;

    static Translator open(Context ctx) throws Exception {
        return new Translator(new MarianTokenizer(ctx), map(ctx,"encoder_model_quantized.onnx"),
                map(ctx,"decoder_model_merged_quantized.onnx"));
    }
    private static ByteBuffer map(Context ctx,String file) throws IOException {
        try (AssetFileDescriptor fd=ctx.getAssets().openFd("mt/"+file);
             FileInputStream in=fd.createInputStream()) {
            return in.getChannel().map(FileChannel.MapMode.READ_ONLY,fd.getStartOffset(),fd.getLength());
        }
    }
    Translator(MarianTokenizer tok,ByteBuffer enc,ByteBuffer dec) throws OrtException {
        tokenizer=tok;
        source=enc; target=dec;
        try (OrtSession.SessionOptions opts=new OrtSession.SessionOptions()) {
            opts.setIntraOpNumThreads(3);
            opts.setInterOpNumThreads(1);
            opts.addConfigEntry("session.intra_op.allow_spinning","0");
            opts.addConfigEntry("session.inter_op.allow_spinning","0");
            encoder=env.createSession(source,opts);
            try { decoder=env.createSession(target,opts); }
            catch (OrtException error) { encoder.close(); throw error; }
        }
        for(String name:decoder.getInputNames())
            if(name.startsWith("past_key_values.")) past.add(name.substring("past_key_values.".length()));
    }
    String translate(String text,BooleanSupplier cancel) throws OrtException {
        if(text.trim().isEmpty() || cancel.getAsBoolean()) return "";
        String phrase=LocalPhrases.find(text);
        if(phrase!=null)return phrase;
        long[] ids=tokenizer.encode(text.trim());
        if(ids.length>510)throw new IllegalArgumentException("句子过长");
        long[] mask=new long[ids.length]; Arrays.fill(mask,1);
        Map<String,OnnxTensor> inputs=new HashMap<>();
        try (OnnxTensor x=OnnxTensor.createTensor(env,new long[][]{ids});
             OnnxTensor a=OnnxTensor.createTensor(env,new long[][]{mask})) {
            inputs.put("input_ids",x);inputs.put("attention_mask",a);
            try (OrtSession.Result encoded=encoder.run(inputs)) {
                return generate((OnnxTensor)encoded.get(0),a,ids.length,cancel);
            }
        }
    }
    private String generate(OnnxTensor hidden, OnnxTensor mask,int size, BooleanSupplier cancel) throws OrtException {
        long[] output=new long[Math.min(192,16+size*3)];
        Map<String,OnnxTensor> in=new HashMap<>();
        in.put("encoder_hidden_states",hidden);
        in.put("encoder_attention_mask",mask);
        OrtSession.Result first=null,prev=null;
        int count=0;
        try (OnnxTensor blank=OnnxTensor.createTensor(env,FloatBuffer.allocate(0),new long[]{1,8,0,64});
             OnnxTensor no=OnnxTensor.createTensor(env,new boolean[]{false});
             OnnxTensor yes=OnnxTensor.createTensor(env,new boolean[]{true})) {
            long id=65000;
            for(;count<output.length;count++) {
                if(cancel.getAsBoolean())return "";
                in.put("use_cache_branch",count==0 ? no : yes);
                for(String name:past) {
                    OrtSession.Result cache=name.contains(".encoder.")?first:prev;
                    in.put("past_key_values."+name,cache==null ? blank :
                            (OnnxTensor)cache.get("present."+name).get());
                }
                try(OnnxTensor token=OnnxTensor.createTensor(env,new long[][]{{id}})) {
                    in.put("input_ids",token);
                    OrtSession.Result result=decoder.run(in);
                    if(first==null) first=result;
                    if(prev!=null && prev!=first) prev.close();
                    prev=result;
                    FloatBuffer logits=((OnnxTensor)result.get("logits").get()).getFloatBuffer();
                    logits.get(scores);
                    int best=0;
                    float max=scores[0];
                    for(int i=1;i<65000;i++){
                        float v=scores[i]; if(v>max){max=v;best=i;}
                    }
                    if(best==0)break;
                    id=best; output[count]=id;
                    // Stop a runaway repeated phrase without penalising ordinary double words.
                    if(count>=5 && loop(output,count+1))break;
                }
            }
            return tokenizer.decode(Arrays.copyOf(output,count)).trim()
                    .replace(',','，').replace('?','？').replace('!','！');
        } finally {
            if(prev!=null && prev!=first)prev.close();
            if(first!=null)first.close();
        }
    }
    private static boolean loop(long[] ids,int n) {
        for(int stride=1;stride<=Math.min(12,n/4);stride++){
            boolean same=true;
            for(int i=1;i<=3*stride;i++) if(ids[n-i]!=ids[n-i-stride]) {same=false;break;}
            if(same)return true;
        }
        return false;
    }
    @Override public void close() throws OrtException {
        try{decoder.close();}finally{encoder.close();}
    }
}
