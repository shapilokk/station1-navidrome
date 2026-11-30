import android.media.AudioManager;
import android.media.MediaPlayer;
import android.os.Handler;
import android.os.SystemClock;
import java.util.*;
import org.json.JSONObject;

/** Queue and MediaPlayer. Every method runs on the main looper thread. */
public final class Player {
    interface Events {
        void started(Item song);
        void listened(Item song);
        /** Endless random mode ran out of songs; the answer arrives through append(). */
        void needMore();
        void failed(String error);
    }
    final Handler handler;
    final StreamProxy proxy;
    final Events events;
    final List<Item> queue=new ArrayList<Item>();
    Set<String> transcode=new HashSet<String>();
    MediaPlayer media;
    int index=-1,errors,generation;
    boolean prepared,wantPlay,repeatOne,endless,scrobbled;
    float duck=1;
    long preparingSince,preparedAt;
    int lastPosition=-1,stalledSeconds;
    String error="";

    Player(Handler handler,StreamProxy proxy,Events events){
        this.handler=handler;this.proxy=proxy;this.events=events;
        handler.postDelayed(tick,5000);
    }
    final Runnable tick=new Runnable(){public void run(){
        try{
            if(media!=null&&!prepared&&wantPlay&&SystemClock.elapsedRealtime()-preparingSince>45000)failed("PrepareTimeout");
            if(media!=null&&prepared&&wantPlay){
                // A track counts as playable once it has really advanced; a frozen position means a dead stream.
                int position=media.getCurrentPosition();
                if(position>5000)errors=0;
                stalledSeconds=position==lastPosition?stalledSeconds+5:0;
                lastPosition=position;
                if(stalledSeconds>=20){failed("Stalled at "+position/1000+" s");handler.postDelayed(this,5000);return;}
            }
            if(media!=null&&prepared&&!scrobbled&&media.isPlaying()){
                int duration=media.getDuration(),position=media.getCurrentPosition();
                if(duration>30000&&position>=Math.min(duration/2,240000)){scrobbled=true;events.listened(current());}
            }
        }catch(Exception ignored){}
        handler.postDelayed(this,5000);
    }};

    Item current(){return index>=0&&index<queue.size()?queue.get(index):null;}
    boolean hasQueue(){return current()!=null;}
    boolean playing(){return media!=null&&wantPlay;}

    void play(List<Item> songs,int start,boolean endless){
        queue.clear();queue.addAll(songs);this.endless=endless;errors=0;repeatOne=false;
        load(Math.max(0,Math.min(start,queue.size()-1)));
    }
    void load(int position){
        release();
        index=position;Item song=current();
        if(song==null){wantPlay=false;return;}
        final int request=++generation;
        prepared=false;wantPlay=true;scrobbled=false;preparingSince=SystemClock.elapsedRealtime();
        try{
            media=new MediaPlayer();
            media.setAudioStreamType(AudioManager.STREAM_MUSIC);
            media.setVolume(duck,duck);
            media.setOnPreparedListener(new MediaPlayer.OnPreparedListener(){public void onPrepared(MediaPlayer mp){
                if(request!=generation)return;
                prepared=true;preparedAt=SystemClock.elapsedRealtime();lastPosition=-1;stalledSeconds=0;
                try{if(wantPlay)mp.start();}catch(RuntimeException failure){failed("start: "+failure);return;}
                events.started(current());
            }});
            media.setOnCompletionListener(new MediaPlayer.OnCompletionListener(){public void onCompletion(MediaPlayer mp){
                if(request!=generation)return;
                if(!scrobbled){scrobbled=true;events.listened(current());}
                if(repeatOne)load(index);else advance();
            }});
            media.setOnErrorListener(new MediaPlayer.OnErrorListener(){public boolean onError(MediaPlayer mp,int what,int extra){
                if(request!=generation)return true;
                // Android 6 MediaPlayer asks for subtitle tracks after prepare; this firmware's player
                // (awplayer) refuses, and the framework reports MEDIA_ERROR_UNSUPPORTED for a playable
                // stream. Ignore exactly that right after prepare; the stall check catches real failures.
                if(what==MediaPlayer.MEDIA_ERROR_UNKNOWN&&extra==MediaPlayer.MEDIA_ERROR_UNSUPPORTED&&prepared
                    &&SystemClock.elapsedRealtime()-preparedAt<3000)return true;
                failed("MediaPlayer "+what+"/"+extra);
                return true;
            }});
            media.setDataSource(proxy.local(song.id,transcode.contains("*")||transcode.contains(song.suffix.toLowerCase(Locale.ROOT))));
            media.prepareAsync();
        }catch(Exception failure){failed(failure.getClass().getSimpleName());}
    }
    void failed(String reason){
        error=reason;release();events.failed(reason);
        if(++errors>=4){wantPlay=false;return;}
        handler.postDelayed(new Runnable(){final int request=generation;public void run(){if(request==generation&&!prepared&&media==null)advance();}},1000);
    }
    void advance(){
        if(index+1<queue.size()){load(index+1);return;}
        release();
        wantPlay=endless;
        if(endless)events.needMore();
    }
    /** More songs for the current queue: continuation of a song or endless random mode. */
    void append(List<Item> songs){
        boolean waiting=media==null&&wantPlay&&index==queue.size()-1;
        queue.addAll(songs);trim();
        if(waiting)load(index+1);
    }
    /** Keep endless random mode bounded: drop played songs from the head. */
    void trim(){while(queue.size()>600&&index>100){queue.remove(0);index--;}}
    void release(){
        generation++;
        if(media!=null){try{media.reset();}catch(Exception ignored){}try{media.release();}catch(Exception ignored){}media=null;}
        prepared=false;
    }

    void pause(){
        wantPlay=false;
        if(media!=null&&prepared&&media.isPlaying())media.pause();
    }
    void resume(){
        if(media==null){if(hasQueue())load(index);return;}
        wantPlay=true;
        if(prepared&&!media.isPlaying())media.start();
    }
    void stop(){release();wantPlay=false;queue.clear();index=-1;}
    void next(){if(hasQueue())advance();}
    void previous(){
        if(!hasQueue())return;
        if(media!=null&&prepared&&media.getCurrentPosition()>5000){media.seekTo(0);resume();}
        else load(Math.max(0,index-1));
    }
    void seek(long seconds,boolean absolute){
        if(media==null||!prepared)return;
        long position=absolute?seconds*1000:media.getCurrentPosition()+seconds*1000;
        int duration=media.getDuration();
        if(duration>0)position=Math.min(position,duration-1000);
        media.seekTo((int)Math.max(0,position));
    }
    void shuffle(){
        if(!hasQueue())return;
        List<Item> rest=new ArrayList<Item>(queue.subList(index+1,queue.size()));
        Collections.shuffle(rest);
        while(queue.size()>index+1)queue.remove(queue.size()-1);
        queue.addAll(rest);
    }
    void setDuck(float volume){
        duck=volume;
        if(media!=null)try{media.setVolume(volume,volume);}catch(Exception ignored){}
    }
    JSONObject status()throws Exception{
        JSONObject result=new JSONObject();
        Item song=current();
        String state=song==null?"idle":!wantPlay?"paused":prepared?"playing":"buffering";
        result.put("state",state).put("index",index).put("queue",queue.size()).put("repeat",repeatOne).put("endless",endless);
        if(song!=null){
            result.put("title",song.name).put("artist",song.artist).put("album",song.album).put("suffix",song.suffix);
            if(media!=null&&prepared)result.put("position",media.getCurrentPosition()/1000).put("duration",media.getDuration()/1000);
        }
        if(error.length()>0)result.put("lastError",error);
        return result;
    }
}
