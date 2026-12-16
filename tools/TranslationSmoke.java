package nz.kiwi.caption;
import java.nio.*;import java.io.*;import java.nio.channels.*;
public class TranslationSmoke {
 static ByteBuffer load(String file)throws Exception{
    try(FileInputStream in=new FileInputStream("app/src/main/assets/mt/"+file+".onnx")){
        return in.getChannel().map(FileChannel.MapMode.READ_ONLY,0,in.getChannel().size());
    }
 }
 public static void main(String[] args)throws Exception {
    var tok=new MarianTokenizer(new FileInputStream("app/src/main/assets/mt/tokens.bin"));
    try(var engine=new Translator(tok,load("encoder_model_quantized"),load("decoder_model_merged_quantized"))){
        for(String s:args){long t=System.nanoTime();String zh=engine.translate(s,()->false);
        System.out.println(s+"  "+zh+"  "+(System.nanoTime()-t)/1000000+"ms");
        if(zh.isEmpty())throw new AssertionError(s);}
    }
 }
}
