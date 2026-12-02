import android.content.Context;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.net.LocalSocket;
import android.net.LocalSocketAddress;
import android.os.Looper;
import java.io.*;
import java.util.*;

/** Short-lived helper for control.sh and for the service: no persistent Android state. */
public final class NavidromeTool {
    static final File DIR=new File("/data/station1-navidrome");

    static Context context()throws Exception{
        if(Looper.myLooper()==null)Looper.prepareMainLooper();
        Class<?> type=Class.forName("android.app.ActivityThread");
        Object thread=type.getMethod("systemMain").invoke(null);
        return (Context)type.getMethod("getSystemContext").invoke(thread);
    }
    /** Pause every playing media session: Spotify TV, NewPipe and others. Navidrome itself has none. */
    static void pauseOthers()throws Exception{
        MediaSessionManager manager=(MediaSessionManager)context().getSystemService(Context.MEDIA_SESSION_SERVICE);
        for(MediaController controller:manager.getActiveSessions(null)){
            PlaybackState state=controller.getPlaybackState();
            if(state!=null&&(state.getState()==PlaybackState.STATE_PLAYING||state.getState()==PlaybackState.STATE_BUFFERING)){
                controller.getTransportControls().pause();
                System.out.println("Paused "+controller.getPackageName());
            }
        }
    }
    static String send(String command,String argument)throws Exception{
        LocalSocket socket=new LocalSocket();
        try{
            socket.connect(new LocalSocketAddress(NavidromeService.SOCKET));
            socket.setSoTimeout(90000);
            OutputStream out=socket.getOutputStream();
            out.write((command+(argument==null?"":"\t"+argument.replace('\n',' '))+"\n").getBytes("UTF-8"));out.flush();
            return new String(Subsonic.read(socket.getInputStream()),"UTF-8").trim();
        }finally{socket.close();}
    }
    /** URL and user from arguments, password from stdin: it never appears in ps or shell history. */
    static void configure(String url,String user)throws Exception{
        if(!url.matches("https?://[^\\s/?#]+(?:/[^\\s?#]*)?"))throw new IllegalArgumentException("URL must look like http://192.168.1.10:4533 or https://music.example.com");
        if(user.trim().length()==0)throw new IllegalArgumentException("Empty user name");
        BufferedReader in=new BufferedReader(new InputStreamReader(System.in,"UTF-8"));
        String password=in.readLine();
        if(password==null||password.length()==0)throw new IllegalArgumentException("Empty password");
        new Subsonic(url,user,password,DIR).ping();
        NavidromeService.Config config=NavidromeService.Config.read(new File(DIR,"navidrome.conf"));
        config.values.put("URL",url);config.values.put("USER",user);config.values.put("PASSWORD",password);
        save(config);
        System.out.println("Navidrome "+url+" as "+user+": connection OK, saved.");
    }
    static final List<String> SETTINGS=Arrays.asList("ALIASES","SERVER_WORDS","DUCK","TRANSCODE","TRANSCODE_FORMAT","TRANSCODE_BITRATE","ARTIST_SHUFFLE","DEBUG");
    static void set(String key,String value)throws Exception{
        key=key.toUpperCase(Locale.ROOT);
        if(!SETTINGS.contains(key))throw new IllegalArgumentException("Allowed settings: "+SETTINGS);
        if(value.indexOf('\n')>=0)throw new IllegalArgumentException("Single line value expected");
        NavidromeService.Config config=NavidromeService.Config.read(new File(DIR,"navidrome.conf"));
        if(value.length()==0)config.values.remove(key);else config.values.put(key,value);
        save(config);
        System.out.println(key+"="+value);
    }
    static void save(NavidromeService.Config config)throws Exception{
        File file=new File(DIR,"navidrome.conf"),temporary=new File(DIR,"navidrome.conf.new");
        Writer out=new OutputStreamWriter(new FileOutputStream(temporary),"UTF-8");
        try{
            out.write("# station1-navidrome. Keep this file private: it contains the Navidrome password.\n");
            for(Map.Entry<String,String> entry:config.values.entrySet())out.write(entry.getKey()+"="+entry.getValue()+"\n");
        }finally{out.close();}
        temporary.setReadable(false,false);temporary.setReadable(true,true);temporary.setWritable(false,false);temporary.setWritable(true,true);
        if(!temporary.renameTo(file))throw new IOException("Cannot write "+file);
    }
    public static void main(String[] args){
        try{
            if(args.length==0)throw new IllegalArgumentException("No command");
            String command=args[0],argument=join(args,1);
            if("pause-others".equals(command)){pauseOthers();System.exit(0);}
            else if("configure".equals(command)&&args.length==3)configure(args[1],args[2]);
            else if("set".equals(command)&&args.length>=2)set(args[1],join(args,2));
            else if("parse".equals(command)){
                NavidromeService.Config config=NavidromeService.Config.read(new File(DIR,"navidrome.conf"));
                CommandParser parser=new CommandParser(config.list("ALIASES",""),!"0".equals(config.get("SERVER_WORDS","1")));
                CommandParser.Request request=parser.parse(argument),activeOnly=request==null?parser.parseActive(argument):null;
                CommandParser.Control control=CommandParser.control(argument);
                System.out.println(request!=null?"Navidrome request: "+request
                    :activeOnly!=null?"Navidrome request (only while Navidrome is active): "+activeOnly
                    :control!=null?"Control (only while Navidrome is active): "+control
                    :CommandParser.otherMusic(argument)?"Other music request: Navidrome pauses and yields"
                    :"Not for Navidrome: left to Alice");
            }
            else System.out.println(send(command,argument.length()==0?null:argument));
        }catch(Exception failure){
            String message=failure.getMessage()==null?failure.getClass().getSimpleName():failure.getMessage();
            if(failure instanceof IOException&&message.contains("onnection refused"))message="Navidrome bridge is not running: sh /data/station1-navidrome/install.sh enable";
            System.err.println("Navidrome: "+message);
            System.exit(1);
        }
    }
    static String join(String[] args,int from){
        StringBuilder out=new StringBuilder();
        for(int i=from;i<args.length;i++){if(out.length()>0)out.append(' ');out.append(args[i]);}
        return out.toString();
    }
}
