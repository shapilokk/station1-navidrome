import java.io.*;
import java.net.*;
import java.security.SecureRandom;
import java.util.*;

/**
 * Loopback HTTP relay for MediaPlayer. Keeps the Subsonic token out of mediaserver
 * and logcat, and lets HTTPS use the bridge's trust store. Range requests pass through.
 */
public final class StreamProxy implements Runnable {
    final ServerSocket server;
    final String secret;
    volatile Subsonic subsonic;
    volatile String format="mp3";
    volatile int maxBitRate;
    volatile int failures;
    volatile String error="";

    StreamProxy()throws IOException{
        server=new ServerSocket(0,8,InetAddress.getByName("127.0.0.1"));
        byte[] bytes=new byte[16];new SecureRandom().nextBytes(bytes);secret=Subsonic.hex(bytes);
    }
    String local(String id,boolean transcode)throws Exception{
        return "http://127.0.0.1:"+server.getLocalPort()+"/"+secret+"/"+(transcode?"t":"r")+"/"+Subsonic.enc(id);
    }
    public void run(){
        while(true){
            try{
                final Socket client=server.accept();
                Thread worker=new Thread(new Runnable(){public void run(){serve(client);}},"navidrome-stream");
                worker.setDaemon(true);worker.start();
            }catch(Exception failure){try{Thread.sleep(500);}catch(InterruptedException stop){return;}}
        }
    }
    static String line(InputStream in)throws IOException{
        ByteArrayOutputStream out=new ByteArrayOutputStream();int c;
        while((c=in.read())!=-1&&c!='\n'){if(out.size()>8192)throw new IOException("Header too long");if(c!='\r')out.write(c);}
        if(c==-1&&out.size()==0)throw new EOFException();
        return new String(out.toByteArray(),"ISO-8859-1");
    }
    void serve(Socket client){
        HttpURLConnection upstream=null;
        try{
            client.setSoTimeout(30000);
            InputStream in=new BufferedInputStream(client.getInputStream());
            String[] request=line(in).split(" ");
            String range=null;
            for(String header;(header=line(in)).length()>0;)if(header.toLowerCase(Locale.ROOT).startsWith("range:"))range=header.substring(6).trim();
            String[] path=request.length>1?request[1].split("/"):new String[0];
            OutputStream out=new BufferedOutputStream(client.getOutputStream(),65536);
            boolean head=request.length>0&&"HEAD".equals(request[0]);
            if(path.length!=4||!secret.equals(path[1])||!(request[0].equals("GET")||head)||subsonic==null){
                out.write("HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".getBytes("ISO-8859-1"));out.flush();return;
            }
            String id=URLDecoder.decode(path[3],"UTF-8");
            boolean transcode="t".equals(path[2]);
            upstream=subsonic.open(subsonic.streamUrl(id,transcode?format:"raw",maxBitRate));
            upstream.setRequestProperty("Accept-Encoding","identity");
            if(range!=null&&range.matches("bytes=[0-9]*-[0-9]*"))upstream.setRequestProperty("Range",range);
            int code=upstream.getResponseCode();
            String type=upstream.getContentType();
            if(code>=400||type==null||type.startsWith("application/json")||type.startsWith("text/xml")){
                failures++;error="HTTP "+code;
                out.write("HTTP/1.1 502 Bad Gateway\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".getBytes("ISO-8859-1"));out.flush();return;
            }
            StringBuilder headers=new StringBuilder("HTTP/1.1 ").append(code).append(code==206?" Partial Content":" OK").append("\r\n");
            headers.append("Content-Type: ").append(type).append("\r\n");
            for(String name:new String[]{"Content-Length","Content-Range","Accept-Ranges"}){
                String value=upstream.getHeaderField(name);if(value!=null)headers.append(name).append(": ").append(value).append("\r\n");
            }
            headers.append("Connection: close\r\n\r\n");
            out.write(headers.toString().getBytes("ISO-8859-1"));
            if(!head){
                InputStream body=upstream.getInputStream();byte[] buffer=new byte[32768];int n;
                try{while((n=body.read(buffer))!=-1)out.write(buffer,0,n);}finally{body.close();}
            }
            out.flush();
        }catch(Exception closedOrFailed){
            // MediaPlayer drops the connection on every seek; that is not an error.
        }finally{
            if(upstream!=null)upstream.disconnect();
            try{client.close();}catch(IOException ignored){}
        }
    }
}
