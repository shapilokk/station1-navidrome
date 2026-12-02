import java.io.*;
import java.net.*;
import java.security.*;
import java.security.cert.*;
import java.util.*;
import javax.net.ssl.*;
import org.json.*;

/** Navidrome via the Subsonic API with token authentication. The password never leaves this process. */
public final class Subsonic {
    static final int MAX_RESPONSE=8*1024*1024;
    final String base,user,password;
    final SSLSocketFactory tls;
    final SecureRandom random=new SecureRandom();

    Subsonic(String base,String user,String password,File directory){
        while(base.endsWith("/"))base=base.substring(0,base.length()-1);
        this.base=base;this.user=user;this.password=password;
        this.tls=base.startsWith("https:")?tls(directory):null;
    }

    /** Android 6 trusts neither ISRG Root X1 nor newer roots: add Quasar's bundle and an optional ca.pem. */
    static SSLSocketFactory tls(File directory){
        try{
            KeyStore store=KeyStore.getInstance(KeyStore.getDefaultType());store.load(null,null);
            int count=0;
            try{
                KeyStore system=KeyStore.getInstance("AndroidCAStore");system.load(null,null);
                for(Enumeration<String> names=system.aliases();names.hasMoreElements();){
                    String name=names.nextElement();store.setCertificateEntry("system-"+(count++),system.getCertificate(name));
                }
            }catch(Exception ignored){}
            for(File file:new File[]{new File("/system/vendor/quasar/ca-certificates.crt"),new File(directory,"ca.pem")})
                for(java.security.cert.Certificate certificate:pem(file))store.setCertificateEntry("extra-"+(count++),certificate);
            TrustManagerFactory factory=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());factory.init(store);
            SSLContext context=SSLContext.getInstance("TLS");context.init(null,factory.getTrustManagers(),null);
            return context.getSocketFactory();
        }catch(Exception failure){return null;}
    }
    static List<java.security.cert.Certificate> pem(File file){
        List<java.security.cert.Certificate> result=new ArrayList<java.security.cert.Certificate>();
        if(!file.isFile())return result;
        try{
            String text=new String(read(new FileInputStream(file)),"US-ASCII");
            CertificateFactory factory=CertificateFactory.getInstance("X.509");
            int from=0;
            while(true){
                int begin=text.indexOf("-----BEGIN CERTIFICATE-----",from);if(begin<0)break;
                int end=text.indexOf("-----END CERTIFICATE-----",begin);if(end<0)break;
                end+="-----END CERTIFICATE-----".length();
                try{result.add(factory.generateCertificate(new ByteArrayInputStream(text.substring(begin,end).getBytes("US-ASCII"))));}catch(Exception skipped){}
                from=end;
            }
        }catch(Exception ignored){}
        return result;
    }
    static byte[] read(InputStream in)throws IOException{
        ByteArrayOutputStream out=new ByteArrayOutputStream();byte[] buffer=new byte[8192];int n;
        try{while((n=in.read(buffer))!=-1){if(out.size()+n>MAX_RESPONSE)throw new IOException("Response too large");out.write(buffer,0,n);}}finally{in.close();}
        return out.toByteArray();
    }

    String auth()throws Exception{
        byte[] salt=new byte[8];random.nextBytes(salt);String s=hex(salt);
        String token=hex(MessageDigest.getInstance("MD5").digest((password+s).getBytes("UTF-8")));
        return "u="+enc(user)+"&t="+token+"&s="+s+"&v=1.16.1&c=station1-navidrome&f=json";
    }
    static String hex(byte[] bytes){StringBuilder out=new StringBuilder();for(byte b:bytes)out.append(String.format("%02x",b&255));return out.toString();}
    static String enc(String value)throws Exception{return URLEncoder.encode(value,"UTF-8").replace("+","%20");}

    String url(String method,String... params)throws Exception{
        StringBuilder url=new StringBuilder(base).append("/rest/").append(method).append(".view?").append(auth());
        for(int i=0;i+1<params.length;i+=2)if(params[i+1]!=null)url.append('&').append(params[i]).append('=').append(enc(params[i+1]));
        return url.toString();
    }
    HttpURLConnection open(String url)throws Exception{
        HttpURLConnection connection=(HttpURLConnection)new URL(url).openConnection(Proxy.NO_PROXY);
        if(connection instanceof HttpsURLConnection&&tls!=null)((HttpsURLConnection)connection).setSSLSocketFactory(tls);
        connection.setConnectTimeout(8000);connection.setReadTimeout(25000);connection.setInstanceFollowRedirects(true);
        connection.setRequestProperty("User-Agent","station1-navidrome");
        return connection;
    }
    JSONObject call(String method,String... params)throws Exception{
        HttpURLConnection connection=open(url(method,params));
        try{
            int code=connection.getResponseCode();
            if(code!=200)throw new IOException("HTTP "+code+" from Navidrome");
            JSONObject response=new JSONObject(new String(read(connection.getInputStream()),"UTF-8")).getJSONObject("subsonic-response");
            if(!"ok".equals(response.optString("status"))){
                JSONObject error=response.optJSONObject("error");
                throw new IOException(error==null?"Navidrome error":"Navidrome: "+error.optString("message")+" ("+error.optInt("code")+")");
            }
            return response;
        }finally{connection.disconnect();}
    }

    static List<JSONObject> list(JSONObject parent,String name){
        List<JSONObject> result=new ArrayList<JSONObject>();
        if(parent==null)return result;
        JSONArray array=parent.optJSONArray(name);
        if(array!=null){for(int i=0;i<array.length();i++){JSONObject o=array.optJSONObject(i);if(o!=null)result.add(o);}}
        else{JSONObject single=parent.optJSONObject(name);if(single!=null)result.add(single);}
        return result;
    }
    static Item song(JSONObject o){
        Item song=Item.song(o.optString("id"),o.optString("title"),o.optString("artist"),o.optString("artistId"),o.optString("album"),o.optString("albumId"),o.optString("suffix"),o.optInt("duration"));
        song.playCount=o.optInt("playCount");song.rating=o.optInt("userRating");song.starred=o.has("starred");
        return song;
    }
    static List<Item> songs(JSONObject parent,String name){
        List<Item> result=new ArrayList<Item>();
        for(JSONObject o:list(parent,name))if(!o.optBoolean("isDir")&&!"video".equals(o.optString("type")))result.add(song(o));
        return result;
    }

    void ping()throws Exception{call("ping");}

    public static final class Results {
        public final List<Item> artists=new ArrayList<Item>(),albums=new ArrayList<Item>(),songs=new ArrayList<Item>();
        void add(Results other){merge(artists,other.artists);merge(albums,other.albums);merge(songs,other.songs);}
        static void merge(List<Item> into,List<Item> from){
            Set<String> ids=new HashSet<String>();for(Item item:into)ids.add(item.id);
            for(Item item:from)if(ids.add(item.id))into.add(item);
        }
    }
    Results search(String query,int artists,int albums,int songs)throws Exception{
        JSONObject found=call("search3","query",query,"artistCount",""+artists,"albumCount",""+albums,"songCount",""+songs).optJSONObject("searchResult3");
        Results results=new Results();
        for(JSONObject o:list(found,"artist"))results.artists.add(Item.artist(o.optString("id"),o.optString("name")));
        for(JSONObject o:list(found,"album"))results.albums.add(Item.album(o.optString("id"),o.optString("name"),o.optString("artist"),o.optString("artistId")));
        results.songs.addAll(songs(found,"song"));
        return results;
    }
    List<Item> artists()throws Exception{
        List<Item> result=new ArrayList<Item>();
        JSONObject index=call("getArtists").optJSONObject("artists");
        for(JSONObject letter:list(index,"index"))for(JSONObject o:list(letter,"artist"))result.add(Item.artist(o.optString("id"),o.optString("name")));
        return result;
    }
    List<Item> albums(int limit)throws Exception{
        List<Item> result=new ArrayList<Item>();
        for(int offset=0;offset<limit;offset+=500){
            List<JSONObject> page=list(call("getAlbumList2","type","alphabeticalByName","size","500","offset",""+offset).optJSONObject("albumList2"),"album");
            for(JSONObject o:page)result.add(Item.album(o.optString("id"),o.optString("name"),o.optString("artist"),o.optString("artistId")));
            if(page.size()<500)break;
        }
        return result;
    }
    List<Item> album(String id)throws Exception{return songs(call("getAlbum","id",id).optJSONObject("album"),"song");}
    /** Albums of an artist, newest last; songs capped to keep the queue bounded. */
    List<Item> artistSongs(String id,int limit)throws Exception{
        List<JSONObject> albums=list(call("getArtist","id",id).optJSONObject("artist"),"album");
        Collections.sort(albums,new Comparator<JSONObject>(){public int compare(JSONObject a,JSONObject b){return a.optInt("year")-b.optInt("year");}});
        List<Item> result=new ArrayList<Item>();
        for(JSONObject album:albums){if(result.size()>=limit)break;result.addAll(album(album.optString("id")));}
        return result.size()>limit?new ArrayList<Item>(result.subList(0,limit)):result;
    }
    List<Item> random(int size)throws Exception{return songs(call("getRandomSongs","size",""+size).optJSONObject("randomSongs"),"song");}
    List<Item> starred()throws Exception{return songs(call("getStarred2").optJSONObject("starred2"),"song");}
    List<Item> playlists()throws Exception{
        List<Item> result=new ArrayList<Item>();
        for(JSONObject o:list(call("getPlaylists").optJSONObject("playlists"),"playlist"))result.add(Item.playlist(o.optString("id"),o.optString("name")));
        return result;
    }
    List<Item> playlist(String id)throws Exception{return songs(call("getPlaylist","id",id).optJSONObject("playlist"),"entry");}
    /** Navidrome answers from its agents (Last.fm by default), matched to local files; empty without them. */
    List<Item> topSongs(String artist,int count)throws Exception{return songs(call("getTopSongs","artist",artist,"count",""+count).optJSONObject("topSongs"),"song");}
    List<Item> genres()throws Exception{
        List<Item> result=new ArrayList<Item>();
        for(JSONObject o:list(call("getGenres").optJSONObject("genres"),"genre"))if(o.optString("value").length()>0)result.add(Item.genre(o.optString("value"),o.optInt("songCount")));
        return result;
    }
    List<Item> genreSongs(String genre,int count)throws Exception{
        return songs(call("getSongsByGenre","genre",genre,"count",""+Math.min(count,500)).optJSONObject("songsByGenre"),"song");
    }
    List<Item> frequentAlbums(int size)throws Exception{
        List<Item> result=new ArrayList<Item>();
        for(JSONObject o:list(call("getAlbumList2","type","frequent","size",""+size).optJSONObject("albumList2"),"album"))
            result.add(Item.album(o.optString("id"),o.optString("name"),o.optString("artist"),o.optString("artistId")));
        return result;
    }
    void star(String id,boolean on)throws Exception{call(on?"star":"unstar","id",id);}
    void scrobble(String id,boolean submission)throws Exception{call("scrobble","id",id,"submission",submission?"true":"false");}
    String streamUrl(String id,String format,int maxBitRate)throws Exception{
        if(format==null||format.length()==0||"raw".equals(format))return url("stream","id",id,"format","raw");
        return url("stream","id",id,"format",format,"maxBitRate",maxBitRate>0?""+maxBitRate:null,"estimateContentLength","true");
    }
}
