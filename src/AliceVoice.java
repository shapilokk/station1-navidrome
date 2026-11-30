import java.io.*;
import java.net.*;
import java.util.*;
import org.json.JSONObject;

/**
 * Station 1's local Quasar IPC, the same protocol as the Spotify and SoundCloud bridges.
 * Reads the finished recognition from AliceState; no microphone, screen or cloud proxy.
 */
public final class AliceVoice implements Runnable {
    static final int MAX_FRAME=1024*1024;
    interface Listener {
        /** Return true when the phrase belongs to Navidrome: the native answer is then cancelled. */
        boolean phrase(String text);
        void listening(boolean active);
    }
    final int port;
    final Listener listener;
    Socket alice;
    boolean armed,handled;
    volatile boolean listening;
    volatile boolean connected;
    String phrase="",lastRequest="",lastPhrase="";
    long lastHandledAt;
    int state,rest;
    volatile int recognized,handledCount,duplicates,reconnects;
    volatile String error="";

    AliceVoice(Listener listener)throws Exception{
        this.listener=listener;
        JSONObject config=new JSONObject(new String(Subsonic.read(new FileInputStream("/system/vendor/quasar/quasar.cfg")),"UTF-8"));
        port=config.getJSONObject("aliced").getInt("port");
        if(port<1||port>65535)throw new IOException("Invalid local service port");
    }

    static final class Fields {
        final Map<Integer,Long> numbers=new HashMap<Integer,Long>();
        final Map<Integer,byte[]> bytes=new HashMap<Integer,byte[]>();
        String text(int field)throws Exception{return bytes.containsKey(field)?new String(bytes.get(field),"UTF-8"):"";}
        long number(int field,long fallback){Long value=numbers.get(field);return value==null?fallback:value;}
    }
    static long varint(byte[] data,int[] offset)throws IOException{
        long value=0;
        for(int shift=0;shift<64;shift+=7){
            if(offset[0]>=data.length)throw new EOFException();
            int b=data[offset[0]++]&255;
            if(shift==63&&b>1)throw new IOException("Varint overflow");
            value|=(long)(b&127)<<shift;if((b&128)==0)return value;
        }
        throw new IOException("Invalid varint");
    }
    static Fields decode(byte[] data)throws IOException{
        if(data.length>MAX_FRAME)throw new IOException("Frame too large");
        Fields result=new Fields();int[] offset={0};
        while(offset[0]<data.length){
            long key=varint(data,offset);int field=(int)(key>>>3),wire=(int)(key&7);
            if(field<1||field>0x1fffffff)throw new IOException("Invalid field");
            if(wire==0)result.numbers.put(field,varint(data,offset));
            else if(wire==1||wire==5){offset[0]+=wire==1?8:4;if(offset[0]>data.length)throw new EOFException();}
            else if(wire==2){
                long length=varint(data,offset);
                if(length<0||length>data.length-offset[0])throw new EOFException();
                int end=offset[0]+(int)length;result.bytes.put(field,Arrays.copyOfRange(data,offset[0],end));offset[0]=end;
            }else throw new IOException("Unsupported wire type");
        }
        return result;
    }
    static void varint(ByteArrayOutputStream out,long value){while((value&~127L)!=0){out.write((int)value&127|128);value>>>=7;}out.write((int)value);}
    static byte[] number(int field,long value){ByteArrayOutputStream out=new ByteArrayOutputStream();varint(out,(long)field<<3);varint(out,value);return out.toByteArray();}
    static byte[] bytes(int field,byte[] value){ByteArrayOutputStream out=new ByteArrayOutputStream();varint(out,((long)field<<3)|2);varint(out,value.length);out.write(value,0,value.length);return out.toByteArray();}
    static byte[] join(byte[]... parts){ByteArrayOutputStream out=new ByteArrayOutputStream();for(byte[] part:parts)out.write(part,0,part.length);return out.toByteArray();}
    static byte[] envelope(int type,byte[] payload)throws Exception{
        return join(bytes(1,UUID.randomUUID().toString().getBytes("UTF-8")),bytes(252,payload),number(253,type));
    }
    static void send(Socket socket,byte[] payload)throws Exception{
        OutputStream out=socket.getOutputStream();int n=payload.length;
        out.write(new byte[]{(byte)n,(byte)(n>>>8),(byte)(n>>>16),(byte)(n>>>24)});out.write(payload);out.flush();
    }
    static byte[] frame(InputStream in)throws Exception{
        byte[] header=new byte[4];exact(in,header);long n=0;for(int i=0;i<4;i++)n|=(long)(header[i]&255)<<(8*i);
        if(n>MAX_FRAME)throw new IOException("Native frame too large");byte[] payload=new byte[(int)n];exact(in,payload);return payload;
    }
    static void exact(InputStream in,byte[] data)throws Exception{
        int offset=0;while(offset<data.length){int n=in.read(data,offset,data.length-offset);if(n<0)throw new EOFException();offset+=n;}
    }
    void cancelNative()throws Exception{
        // Remoting.AliceCapabilityMethod.CANCEL_DIALOG_AND_CLEAR_QUEUE, only for Navidrome phrases.
        byte[] method=join(bytes(7,"AliceCapability".getBytes("UTF-8")),bytes(8,number(1,6)));
        send(alice,envelope(210,method));
    }
    void event(byte[] data)throws Exception{
        Fields outer=decode(data);if(!outer.bytes.containsKey(252))return;
        Fields body=decode(outer.bytes.get(252));
        if(outer.number(253,0)==210){
            if(!"AliceCapability".equals(body.text(7))||!body.bytes.containsKey(18))return;
            Fields capability=decode(body.bytes.get(18));
            if(capability.number(1,0)!=0||!capability.bytes.containsKey(2))return;
            body=decode(capability.bytes.get(2));
        }else if(outer.number(253,0)!=3)return;
        int next=(int)body.number(1,state);
        if(next==1&&state!=1){armed=true;handled=false;phrase="";if(!listening){rest=state;listening=true;listener.listening(true);}}
        else if(listening&&next==rest&&next!=1){listening=false;listener.listening(false);}
        state=next;
        if(body.bytes.containsKey(2))phrase=body.text(2);
        if(armed&&!handled&&state!=1&&phrase.length()>0){
            handled=true;String request=body.text(7);
            long now=System.nanoTime()/1000000;
            recognized++;
            if(duplicate(request,phrase,now,lastRequest,lastPhrase,lastHandledAt)){duplicates++;return;}
            lastRequest=request;lastPhrase=phrase;lastHandledAt=now;
            if(phrase.length()<=512&&listener.phrase(phrase)){handledCount++;cancelNative();}
        }
    }
    static boolean duplicate(String request,String text,long now,String lastRequest,String lastPhrase,long lastHandledAt){
        // Some firmware reuses a request id across multiple utterances.
        return request.length()>0&&request.equals(lastRequest)&&text.equals(lastPhrase)&&now-lastHandledAt<2000;
    }
    public void run(){
        while(true){
            try{
                Socket socket=new Socket();socket.connect(new InetSocketAddress("127.0.0.1",port),4000);socket.setTcpNoDelay(true);
                alice=socket;connected=true;armed=false;state=0;error="";
                InputStream in=socket.getInputStream();
                while(true)event(frame(in));
            }catch(Exception failure){connected=false;error=failure.getClass().getSimpleName();reconnects++;}
            finally{
                if(listening){listening=false;listener.listening(false);}
                if(alice!=null)try{alice.close();}catch(Exception ignored){}
            }
            try{Thread.sleep(2000);}catch(InterruptedException stop){return;}
        }
    }
}
