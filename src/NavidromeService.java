import android.media.AudioManager;
import android.media.ToneGenerator;
import android.net.LocalServerSocket;
import android.net.LocalSocket;
import android.os.Handler;
import android.os.Looper;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;

/**
 * Long-running root process: Alice voice → Navidrome search → MediaPlayer.
 * No APK, no Android components, no changes to Alice, metrics, network or audio settings.
 */
public final class NavidromeService implements AliceVoice.Listener, Player.Events {
    static final String SOCKET="station1-navidrome";
    final File directory;
    final Handler main;
    final StreamProxy proxy;
    final Player player;
    final ExecutorService worker=Executors.newSingleThreadExecutor();
    final ExecutorService background=Executors.newSingleThreadExecutor();
    AliceVoice voice;
    volatile Config config;
    volatile CommandParser parser;
    volatile Subsonic subsonic;
    volatile boolean active,queueReady;
    volatile int generation,requests,controls,failures;
    volatile String error="";
    volatile List<Item> artists=Collections.emptyList(),albums=Collections.emptyList(),genres=Collections.emptyList();
    volatile long libraryLoadedAt;
    final LinkedList<String> recent=new LinkedList<String>();

    static final class Config {
        final Map<String,String> values=new LinkedHashMap<String,String>();
        static Config read(File file)throws IOException{
            Config config=new Config();
            if(!file.isFile())return config;
            BufferedReader in=new BufferedReader(new InputStreamReader(new FileInputStream(file),"UTF-8"));
            try{for(String line;(line=in.readLine())!=null;){
                if(line.startsWith("#")||line.indexOf('=')<1)continue;
                config.values.put(line.substring(0,line.indexOf('=')).trim(),line.substring(line.indexOf('=')+1));
            }}finally{in.close();}
            return config;
        }
        String get(String key,String fallback){String value=values.get(key);return value==null||value.trim().length()==0?fallback:value.trim();}
        String raw(String key){String value=values.get(key);return value==null?"":value;}
        List<String> list(String key,String fallback){
            List<String> result=new ArrayList<String>();
            for(String part:get(key,fallback).split(","))if(part.trim().length()>0)result.add(part.trim().toLowerCase(Locale.ROOT));
            return result;
        }
        boolean configured(){return get("URL","").length()>0&&get("USER","").length()>0;}
    }

    NavidromeService(File directory)throws Exception{
        this.directory=directory;
        main=new Handler(Looper.getMainLooper());
        proxy=new StreamProxy();
        player=new Player(main,proxy,this);
        new File(directory,"navidrome-active").delete();
        reload();
    }
    void reload()throws Exception{
        Config next=Config.read(new File(directory,"navidrome.conf"));
        config=next;
        parser=new CommandParser(next.list("ALIASES",""),!"0".equals(next.get("SERVER_WORDS","1")));
        subsonic=next.configured()?new Subsonic(next.get("URL",""),next.get("USER",""),next.raw("PASSWORD"),directory):null;
        proxy.subsonic=subsonic;
        proxy.format=next.get("TRANSCODE_FORMAT","mp3");
        try{proxy.maxBitRate=Integer.parseInt(next.get("TRANSCODE_BITRATE","320"));}catch(NumberFormatException e){proxy.maxBitRate=320;}
        final Set<String> transcode=new HashSet<String>(next.list("TRANSCODE","opus,ape,wv,wma,dsf,dff,mpc,aif,aiff,tta,alac"));
        if("all".equals(next.get("TRANSCODE","")))transcode.add("*");
        main.post(new Runnable(){public void run(){player.transcode=transcode;}});
        libraryLoadedAt=0;
        refreshLibrary();
    }
    float duckVolume(){try{return Math.max(0,Math.min(1,Float.parseFloat(config.get("DUCK","0.3"))));}catch(NumberFormatException e){return 0.3f;}}

    // ---- Alice voice (called on the IPC thread) ----
    public boolean phrase(String text){
        CommandParser.Request request=parser.parse(text);
        if(request==null&&active)request=parser.parseActive(text);
        CommandParser.Control control=request==null&&active&&queueReady?CommandParser.control(text):null;
        String decision=request!=null?"play "+request:control!=null?"control "+control:"native";
        if(request==null&&control==null&&active&&CommandParser.otherMusic(text)){
            // Another music service or Alice's own music: pause and leave Navidrome mode.
            deactivate();
            post(new Runnable(){public void run(){player.pause();}});
            decision="yield";
        }
        remember(text,decision);
        if(request!=null){play(request);return true;}
        if(control!=null){control(control);return true;}
        return false;
    }
    public void listening(final boolean on){
        final float volume=on?duckVolume():1f;
        post(new Runnable(){public void run(){player.setDuck(volume);}});
        // A safety net if the idle state is never reported.
        if(on)main.postDelayed(new Runnable(){public void run(){if(voice==null||!voice.listening)player.setDuck(1f);}},30000);
    }
    void remember(String text,String decision){
        if(!"1".equals(config.get("DEBUG","0")))return;
        synchronized(recent){recent.addFirst(decision+" ← "+text);while(recent.size()>20)recent.removeLast();}
    }
    void activate(){active=true;try{new File(directory,"navidrome-active").createNewFile();}catch(IOException ignored){}}
    void deactivate(){active=false;new File(directory,"navidrome-active").delete();}

    // ---- Commands ----
    void play(final CommandParser.Request request){
        final int request_generation=++generation;
        requests++;
        worker.execute(new Runnable(){public void run(){
            Process others=pauseOthers();
            try{
                if(subsonic==null)throw new IllegalStateException("Navidrome is not configured");
                long started=System.currentTimeMillis();
                final Queue result=resolve(request);
                log("play "+(debug()?request.toString():request.kind)+": "+result.songs.size()+" songs in "+(System.currentTimeMillis()-started)+" ms"
                    +(debug()?", first: "+result.songs.get(0):""));
                if(request_generation!=generation)return;
                waitFor(others);
                activate();
                post(new Runnable(){public void run(){player.play(result.songs,0,result.endless);queueReady=true;}});
                if(result.continuation!=null){
                    final List<Item> more=result.continuation.call();
                    if(request_generation==generation&&!more.isEmpty())post(new Runnable(){public void run(){player.append(more);}});
                }
                error="";
            }catch(Throwable failure){
                waitFor(others);
                failures++;error=message(failure);
                log("play "+request.kind+" failed: "+error);
                beep();
            }
        }});
    }
    void control(final CommandParser.Control control){
        controls++;
        log("control "+control);
        if("pause".equals(control.command)||"stop".equals(control.command))generation++;
        if("stop".equals(control.command))deactivate();
        if("resume".equals(control.command)){
            worker.execute(new Runnable(){public void run(){
                waitFor(pauseOthers());
                post(new Runnable(){public void run(){player.resume();}});
            }});
            return;
        }
        if("star".equals(control.command)||"unstar".equals(control.command)){
            final boolean on="star".equals(control.command);
            post(new Runnable(){public void run(){
                final Item song=player.current();
                if(song==null)return;
                if(!on)player.next();
                worker.execute(new Runnable(){public void run(){try{subsonic.star(song.id,on);}catch(Exception e){failures++;error=message(e);beep();}}});
            }});
            return;
        }
        post(new Runnable(){public void run(){
            String c=control.command;
            if("pause".equals(c))player.pause();
            else if("stop".equals(c)){player.stop();queueReady=false;}
            else if("next".equals(c))player.next();
            else if("previous".equals(c))player.previous();
            else if("position".equals(c))player.seek(0,true);
            else if("seek".equals(c))player.seek(control.seconds,false);
            else if("shuffle".equals(c))player.shuffle();
            else if("repeat-on".equals(c))player.repeatOne=true;
            else if("repeat-off".equals(c))player.repeatOne=false;
        }});
    }
    void post(Runnable task){main.post(task);}
    static String message(Throwable failure){
        Throwable cause=failure;while(cause.getCause()!=null)cause=cause.getCause();
        String text=cause.getMessage();return text==null?cause.getClass().getSimpleName():text.replace('"','\'');
    }
    void beep(){
        main.post(new Runnable(){public void run(){
            try{
                final ToneGenerator tone=new ToneGenerator(AudioManager.STREAM_MUSIC,70);
                tone.startTone(ToneGenerator.TONE_PROP_NACK,400);
                main.postDelayed(new Runnable(){public void run(){tone.release();}},800);
            }catch(Exception ignored){}
        }});
    }
    /**
     * Whatever else is playing through an Android media session pauses before Navidrome plays.
     * No package is assumed: without Spotify TV or NewPipe there is simply nothing to pause.
     */
    Process pauseOthers(){
        if(pauseSessions())return null;
        try{
            // Fallback: the same through MediaSessionManager in a short-lived helper process.
            ProcessBuilder builder=new ProcessBuilder("/system/bin/app_process","/system/bin","NavidromeTool","pause-others").redirectErrorStream(true);
            builder.environment().put("CLASSPATH",new File(directory,"navidrome.jar").getPath());
            return builder.start();
        }catch(Exception failure){return null;}
    }
    /**
     * Android 6 media_session binder, called directly: no second app_process with a full
     * ActivityThread, which costs tens of megabytes on every request. Root passes the
     * MEDIA_CONTENT_CONTROL check. Returns false when this firmware's interface differs.
     */
    static boolean pauseSessions(){
        try{
            Object binder=Class.forName("android.os.ServiceManager").getMethod("getService",String.class).invoke(null,"media_session");
            if(binder==null)return false;
            Class<?> managerType=Class.forName("android.media.session.ISessionManager");
            Object manager=Class.forName("android.media.session.ISessionManager$Stub").getMethod("asInterface",android.os.IBinder.class).invoke(null,binder);
            List<?> sessions=(List<?>)managerType.getMethod("getSessions",android.content.ComponentName.class,int.class).invoke(manager,null,0);
            Class<?> controllerType=Class.forName("android.media.session.ISessionController");
            java.lang.reflect.Method asController=Class.forName("android.media.session.ISessionController$Stub").getMethod("asInterface",android.os.IBinder.class);
            for(Object session:sessions){
                Object controller=asController.invoke(null,session);
                android.media.session.PlaybackState state=(android.media.session.PlaybackState)controllerType.getMethod("getPlaybackState").invoke(controller);
                if(state==null||(state.getState()!=android.media.session.PlaybackState.STATE_PLAYING&&state.getState()!=android.media.session.PlaybackState.STATE_BUFFERING))continue;
                controllerType.getMethod("pause").invoke(controller);
                log("paused "+controllerType.getMethod("getPackageName").invoke(controller));
            }
            return true;
        }catch(Throwable failure){
            log("media_session direct call unavailable ("+message(failure)+"), using helper process");
            return false;
        }
    }
    static void waitFor(Process child){
        if(child==null)return;
        long deadline=System.currentTimeMillis()+8000;
        try{
            while(true){
                try{child.exitValue();return;}
                catch(IllegalThreadStateException running){if(System.currentTimeMillis()>deadline)return;Thread.sleep(50);}
            }
        }catch(InterruptedException ignored){}
        finally{try{child.getInputStream().close();}catch(IOException ignored){}child.destroy();}
    }

    // ---- Library search ----
    static final class Queue {
        List<Item> songs;boolean endless;Callable<List<Item>> continuation;
        Queue(List<Item> songs){this.songs=songs;}
    }
    static final class NotFound extends Exception {NotFound(String what){super("Nothing found: "+what);}}

    void refreshLibrary(){
        if(subsonic==null||System.currentTimeMillis()-libraryLoadedAt<30*60*1000)return;
        libraryLoadedAt=System.currentTimeMillis();
        final Subsonic client=subsonic;
        background.execute(new Runnable(){public void run(){
            try{artists=client.artists();albums=client.albums(20000);}
            catch(Exception failure){libraryLoadedAt=0;error="library: "+message(failure);}
            try{genres=client.genres();}catch(Exception failure){log("genres unavailable: "+message(failure));}
        }});
    }
    /** Navidrome tokenises the search text: punctuation from speech recognition only hurts. */
    static String term(String query){
        String cleaned=query.replaceAll("[^\\p{L}\\p{N}'&]+"," ").trim();
        return cleaned.length()==0?query:cleaned;
    }
    Subsonic.Results candidates(String query)throws Exception{
        query=term(query);
        Subsonic.Results results=subsonic.search(query,10,10,50);
        if(Fuzzy.cyrillic(query)){
            String latin=Fuzzy.translit(query);
            try{results.add(subsonic.search(latin,10,10,50));}catch(Exception ignored){}
        }
        return results;
    }
    Subsonic.Results wordCandidates(String query)throws Exception{
        Subsonic.Results results=new Subsonic.Results();
        Set<String> words=new LinkedHashSet<String>();
        for(String word:Fuzzy.norm(query).split(" "))if(word.length()>=3){words.add(word);if(Fuzzy.cyrillic(word))words.add(Fuzzy.translit(word));}
        int count=0;
        for(String word:words){if(++count>8)break;try{results.add(subsonic.search(word,10,10,30));}catch(Exception ignored){}}
        return results;
    }
    static List<Item> union(List<Item> a,List<Item> b){List<Item> result=new ArrayList<Item>(a);Subsonic.Results.merge(result,b);return result;}

    Queue resolve(CommandParser.Request request)throws Exception{
        refreshLibrary();
        String q=request.query,kind=request.kind;
        if("random".equals(kind)){
            Queue queue=new Queue(subsonic.random(100));queue.endless=true;
            if(queue.songs.isEmpty())throw new NotFound("library is empty");
            return queue;
        }
        if("starred".equals(kind)){
            List<Item> songs=subsonic.starred();
            if(songs.isEmpty())throw new NotFound("no starred songs");
            if(!request.ordered)Collections.shuffle(songs);
            return new Queue(songs);
        }
        if("playlist".equals(kind)){
            // Playlists play shuffled unless «по порядку» was said.
            Fuzzy.Choice playlist=Fuzzy.best(q,subsonic.playlists());
            if(playlist!=null&&playlist.score>=0.6){
                List<Item> songs=subsonic.playlist(playlist.item.id);
                if(!request.ordered)Collections.shuffle(songs);
                if(!songs.isEmpty())return new Queue(songs);
            }
        }
        if("top".equals(kind))return top(q);
        if("genre".equals(kind)){
            Queue genre=genre(q,0.75,request);
            if(genre!=null)return genre;
            kind="search";
        }
        if("search".equals(kind))return search(q,request);
        Subsonic.Results found=candidates(q);
        List<Item> allArtists=union(found.artists,artists),allAlbums=union(found.albums,albums);
        Fuzzy.Choice choice=null;
        if("artist".equals(kind)){choice=Fuzzy.best(q,allArtists);if(choice!=null&&choice.score<0.7)choice=null;}
        else if("album".equals(kind)){choice=Fuzzy.best(q,allAlbums);if(choice!=null&&choice.score<0.7)choice=null;}
        else if("song".equals(kind)){choice=Fuzzy.best(q,found.songs);if(choice!=null&&choice.score<0.62)choice=null;}
        if(choice==null)choice=Fuzzy.choose(q,allArtists,allAlbums,found.songs);
        if("auto".equals(kind)&&(choice==null||choice.score<0.9)){
            // «включи на сервере рок»: a genre name said on its own.
            Fuzzy.Choice genre=Fuzzy.best(q,genres);
            if(genre!=null&&genre.score>=0.9&&(choice==null||genre.score>choice.score)){Queue queue=genre(q,0.9,request);if(queue!=null)return queue;}
        }
        if(choice==null||choice.score<0.85){
            Fuzzy.Choice split=splitSong(q,allArtists);
            if(split!=null&&(choice==null||split.score>choice.score))choice=split;
        }
        List<Item> pool=found.songs;
        if(choice==null){
            Subsonic.Results words=wordCandidates(q);
            pool=union(found.songs,words.songs);
            choice=Fuzzy.choose(q,union(allArtists,words.artists),union(allAlbums,words.albums),pool);
        }
        if(choice==null&&("artist".equals(kind)||"auto".equals(kind))){
            // A track artist without own albums is missing from getArtists: find them through songs.
            for(Item song:pool)if(Fuzzy.similarity(q,song.artist)>=0.85){
                List<Item> songs=songsBy(song.artist,song.artistId);
                if(!songs.isEmpty()){Collections.shuffle(songs);return new Queue(songs);}
            }
        }
        if(choice==null&&!pool.isEmpty())choice=new Fuzzy.Choice(pool.get(0),0);
        if(choice==null)throw new NotFound(q);
        return queue(choice.item,request);
    }
    static final int SELECTION=500;
    /** «найди …»: songs matching by title, artist, album or genre, shuffled into one queue. */
    Queue search(String q,CommandParser.Request request)throws Exception{
        Subsonic.Results found=subsonic.search(term(q),20,20,SELECTION);
        if(Fuzzy.cyrillic(q))try{found.add(subsonic.search(term(Fuzzy.translit(q)),20,20,SELECTION));}catch(Exception ignored){}
        List<Item> songs=new ArrayList<Item>(found.songs);
        int sources=0;
        for(Item artist:union(found.artists,artists)){
            if(songs.size()>=SELECTION)break;
            if(Fuzzy.similarity(q,artist.name)<0.85)continue;
            List<Item> own=subsonic.artistSongs(artist.id,SELECTION);
            Subsonic.Results.merge(songs,own.isEmpty()?songsBy(artist.name,artist.id):own);sources++;
        }
        for(Item album:union(found.albums,albums)){
            if(songs.size()>=SELECTION)break;
            if(Fuzzy.albumScore(q,album)>=0.85){Subsonic.Results.merge(songs,subsonic.album(album.id));sources++;}
        }
        Fuzzy.Choice genre=Fuzzy.best(q,genres);
        if(genre!=null&&genre.score>=0.85&&songs.size()<SELECTION){Subsonic.Results.merge(songs,subsonic.genreSongs(genre.item.name,SELECTION));sources++;}
        if(songs.isEmpty()){
            // Recognition spelled a foreign name in Cyrillic: keep songs that sound like the query.
            for(Item song:wordCandidates(q).songs)
                if(Fuzzy.similarity(q,song.artist)>=0.8||Fuzzy.similarity(q,song.name)>=0.8||Fuzzy.similarity(q,song.album)>=0.8)songs.add(song);
        }
        if(songs.isEmpty())throw new NotFound(q);
        if(!request.ordered)Collections.shuffle(songs);
        log("search: "+songs.size()+" songs, "+sources+" artist/album/genre matches");
        return new Queue(songs.size()>SELECTION?new ArrayList<Item>(songs.subList(0,SELECTION)):songs);
    }
    Queue genre(String q,double threshold,CommandParser.Request request)throws Exception{
        Fuzzy.Choice genre=Fuzzy.best(q,genres);
        if(genre==null||genre.score<threshold)return null;
        List<Item> songs=subsonic.genreSongs(genre.item.name,SELECTION);
        if(songs.isEmpty())return null;
        if(!request.ordered)Collections.shuffle(songs);
        return new Queue(songs);
    }
    /**
     * «топ песен Eminem»: Navidrome's top list (its Last.fm agent, matched to local files) first,
     * then the artist's other songs by local play count, rating and star. Without an artist:
     * songs of the most played albums by play count.
     */
    Queue top(String q)throws Exception{
        List<Item> result=new ArrayList<Item>();
        if(q.length()==0){
            for(Item album:subsonic.frequentAlbums(20))Subsonic.Results.merge(result,subsonic.album(album.id));
            if(result.isEmpty())throw new NotFound("no play statistics yet");
            result=Fuzzy.byPopularity(result);
            log("top: "+result.size()+" songs from the most played albums");
            return new Queue(result.size()>200?new ArrayList<Item>(result.subList(0,200)):result);
        }
        Subsonic.Results found=candidates(q);
        Fuzzy.Choice artist=Fuzzy.best(q,union(found.artists,artists));
        String name=artist!=null&&artist.score>=0.7?artist.item.name:null,id=name==null?"":artist.item.id;
        if(name==null)for(Item song:union(found.songs,wordCandidates(q).songs))if(Fuzzy.similarity(q,song.artist)>=0.85){name=song.artist;break;}
        if(name==null)throw new NotFound(q);
        List<Item> external=Collections.emptyList();
        try{external=subsonic.topSongs(name,50);}catch(Exception failure){log("getTopSongs: "+message(failure));}
        Subsonic.Results.merge(result,external);
        List<Item> own=id.length()>0?subsonic.artistSongs(id,500):Collections.<Item>emptyList();
        if(own.isEmpty())own=songsBy(name,id);
        Subsonic.Results.merge(result,Fuzzy.byPopularity(own));
        if(result.isEmpty())throw new NotFound(q);
        log("top: "+external.size()+" from Navidrome's top list, "+(result.size()-external.size())+" by play count");
        return new Queue(result.size()>200?new ArrayList<Item>(result.subList(0,200)):result);
    }
    /** «Кино группа крови»: artist at one end, song title in the rest. */
    Fuzzy.Choice splitSong(String q,List<Item> allArtists)throws Exception{
        Fuzzy.Split split=Fuzzy.split(q,allArtists);
        if(split==null)return null;
        List<Item> songs=new ArrayList<Item>();
        for(Item song:candidates(split.rest).songs)
            if(song.artistId.equals(split.artist.id)||Fuzzy.similarity(split.artist.name,song.artist)>=0.8)songs.add(song);
        Fuzzy.Choice title=bestTitle(split.rest,songs);
        if(title==null||title.score<0.7)title=bestTitle(split.rest,subsonic.artistSongs(split.artist.id,800));
        if(title==null||title.score<0.6)return null;
        return new Fuzzy.Choice(title.item,(split.score+title.score)/2);
    }
    /** Songs where the artist takes part, including features and tracks on other artists' albums. */
    List<Item> songsBy(String name,String id)throws Exception{
        String key=Fuzzy.norm(name);
        List<Item> result=new ArrayList<Item>();
        for(Item song:subsonic.search(term(name),0,0,500).songs){
            String artist=Fuzzy.norm(song.artist);
            if(song.artistId.equals(id)||(" "+artist+" ").contains(" "+key+" ")||Fuzzy.similarity(name,song.artist)>=0.85)result.add(song);
        }
        return result;
    }
    static Fuzzy.Choice bestTitle(String title,List<Item> songs){
        Item best=null;double score=0;
        for(Item song:songs){double s=Fuzzy.similarity(title,song.name);if(s>score){score=s;best=song;}}
        return best==null?null:new Fuzzy.Choice(best,score);
    }
    Queue queue(final Item item,CommandParser.Request request)throws Exception{
        if("artist".equals(item.kind)){
            List<Item> songs=subsonic.artistSongs(item.id,500);
            if(songs.isEmpty())songs=songsBy(item.name,item.id);
            if(songs.isEmpty())throw new NotFound(item.name);
            if(!request.ordered&&(request.shuffle||!"0".equals(config.get("ARTIST_SHUFFLE","1"))))Collections.shuffle(songs);
            return new Queue(songs);
        }
        if("album".equals(item.kind)){
            List<Item> songs=subsonic.album(item.id);
            if(songs.isEmpty())throw new NotFound(item.name);
            if(request.shuffle)Collections.shuffle(songs);
            return new Queue(songs);
        }
        // A single song starts at once; the artist's other songs follow.
        Queue queue=new Queue(new ArrayList<Item>(Collections.singletonList(item)));
        if(item.artistId.length()>0)queue.continuation=new Callable<List<Item>>(){public List<Item> call(){
            try{
                List<Item> rest=subsonic.artistSongs(item.artistId,200);
                for(Iterator<Item> i=rest.iterator();i.hasNext();)if(i.next().id.equals(item.id))i.remove();
                Collections.shuffle(rest);return rest;
            }catch(Exception failure){return Collections.emptyList();}
        }};
        return queue;
    }

    // ---- Player events (main thread) ----
    public void started(final Item song){
        if(song==null||subsonic==null)return;
        log("playing "+song.suffix+(debug()?": "+song:""));
        background.execute(new Runnable(){public void run(){try{subsonic.scrobble(song.id,false);}catch(Exception ignored){}}});
    }
    public void listened(final Item song){
        if(song==null||subsonic==null)return;
        background.execute(new Runnable(){public void run(){try{subsonic.scrobble(song.id,true);}catch(Exception ignored){}}});
    }
    public void needMore(){
        final int request_generation=generation;
        worker.execute(new Runnable(){public void run(){
            try{
                final List<Item> more=subsonic.random(100);
                if(request_generation==generation)post(new Runnable(){public void run(){player.append(more);}});
            }catch(Exception failure){failures++;error=message(failure);}
        }});
    }
    public void failed(String reason){
        failures++;error=reason;
        Item song=player.current();
        log("player error: "+reason+(song==null?"":" ("+song.suffix+(debug()?", "+song:"")+")")
            +(proxy.error.length()>0?", stream "+proxy.error:""));
    }
    boolean debug(){return "1".equals(config.get("DEBUG","0"));}
    static synchronized void log(String line){
        System.out.println(new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss",Locale.ROOT).format(new Date())+" "+line);
        System.out.flush();
    }

    // ---- Local control socket: root only ----
    void serve()throws Exception{
        LocalServerSocket server=new LocalServerSocket(SOCKET);
        while(true){
            final LocalSocket client=server.accept();
            new Thread(new Runnable(){public void run(){
                try{
                    if(client.getPeerCredentials().getUid()!=0)return;
                    BufferedReader in=new BufferedReader(new InputStreamReader(client.getInputStream(),"UTF-8"));
                    String line=in.readLine();
                    String answer=line==null?"":answer(line);
                    OutputStream out=client.getOutputStream();out.write((answer+"\n").getBytes("UTF-8"));out.flush();
                }catch(Exception ignored){}
                finally{try{client.close();}catch(IOException ignored){}}
            }},"navidrome-control").start();
        }
    }
    String answer(String line)throws Exception{
        int tab=line.indexOf('\t');
        String command=tab<0?line:line.substring(0,tab),argument=tab<0?"":line.substring(tab+1);
        if("status".equals(command))return status().toString(2);
        if("reload".equals(command)){reload();return "Configuration reloaded";}
        if("say".equals(command))return phrase(argument)?"Handled by Navidrome":"Left to Alice";
        if("play".equals(command)){play(CommandParser.request(argument));return "Searching: "+CommandParser.request(argument);}
        if("find".equals(command)){CommandParser.Request r=CommandParser.request(argument,true);play(r);return "Searching: "+r;}
        if("top".equals(command)){CommandParser.Request r=new CommandParser.Request("top",CommandParser.edges(argument),false,true);play(r);return "Searching: "+r;}
        if("resolve".equals(command)){
            if(subsonic==null)return "Navidrome is not configured";
            try{
                Queue queue=resolve(CommandParser.request(argument));
                StringBuilder out=new StringBuilder(CommandParser.request(argument).toString()).append(" →");
                for(int i=0;i<Math.min(10,queue.songs.size());i++)out.append("\n  ").append(queue.songs.get(i));
                if(queue.songs.size()>10)out.append("\n  … ").append(queue.songs.size()).append(" songs");
                if(queue.continuation!=null)out.append("\n  + other songs by the artist");
                return out.toString();
            }catch(Exception failure){return message(failure);}
        }
        CommandParser.Control control="seek".equals(command)?new CommandParser.Control("seek",Long.parseLong(argument.trim())):new CommandParser.Control(command,0);
        if(!Arrays.asList("pause","resume","next","previous","position","seek","shuffle","repeat-on","repeat-off","star","unstar","stop").contains(command))return "Unknown command";
        control(control);
        return "OK";
    }
    JSONObject status()throws Exception{
        final JSONObject[] player_status={null};
        final CountDownLatch done=new CountDownLatch(1);
        post(new Runnable(){public void run(){try{player_status[0]=player.status();}catch(Exception ignored){}done.countDown();}});
        done.await(3,TimeUnit.SECONDS);
        JSONObject result=new JSONObject();
        result.put("server",config.get("URL","not configured")).put("user",config.get("USER",""));
        result.put("active",active).put("player",player_status[0]);
        result.put("voice",new JSONObject().put("connected",voice!=null&&voice.connected).put("recognized",voice==null?0:voice.recognized)
            .put("handled",voice==null?0:voice.handledCount).put("duplicates",voice==null?0:voice.duplicates).put("reconnects",voice==null?0:voice.reconnects)
            .put("error",voice==null?"":voice.error));
        result.put("requests",requests).put("controls",controls).put("failures",failures).put("streamFailures",proxy.failures).put("error",error);
        result.put("library",new JSONObject().put("artists",artists.size()).put("albums",albums.size()).put("genres",genres.size()));
        synchronized(recent){if(!recent.isEmpty())result.put("recent",new JSONArray(recent));}
        return result;
    }

    public static void main(String[] args)throws Exception{
        // Android's default handler logs only to logcat and SIGKILLs the process (exit 137).
        // Keep the stack trace in service.log; a dead main looper needs a restart, other threads do not.
        final Thread mainThread=Thread.currentThread();
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler(){public void uncaughtException(Thread thread,Throwable failure){
            StringWriter trace=new StringWriter();failure.printStackTrace(new PrintWriter(trace));
            log("uncaught exception in thread "+thread.getName()+": "+trace);
            if(thread==mainThread)System.exit(3);
        }});
        Looper.prepareMainLooper();
        // MediaPlayer on Android 6 builds a SubtitleController from ActivityThread.currentApplication()
        // after prepare; in a bare app_process that is null and its helper thread crashes.
        try{
            Class<?> type=Class.forName("android.app.ActivityThread");
            type.getMethod("systemMain").invoke(null);
            if(type.getMethod("currentApplication").invoke(null)==null)log("warning: no application context, MediaPlayer may fail");
        }catch(Throwable failure){log("warning: system context unavailable: "+message(failure));}
        final NavidromeService service=new NavidromeService(new File(args[0]));
        new Thread(service.proxy,"navidrome-proxy").start();
        Thread control=new Thread(new Runnable(){public void run(){
            try{service.serve();}catch(Exception failure){System.err.println("Control socket: "+message(failure));System.exit(2);}
        }},"navidrome-socket");
        control.start();
        try{service.voice=new AliceVoice(service);new Thread(service.voice,"alice-ipc").start();}
        catch(Exception failure){service.error="alice: "+message(failure);}
        String adj="?";
        try{adj=new String(Subsonic.read(new FileInputStream("/proc/self/oom_score_adj")),"US-ASCII").trim();}catch(Exception ignored){}
        log("station1-navidrome started, oom_score_adj="+adj+", heap limit "+(Runtime.getRuntime().maxMemory()>>20)+" MB");
        Looper.loop();
    }
}
