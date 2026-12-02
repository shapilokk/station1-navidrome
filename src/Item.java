/** A Subsonic artist, album, song or playlist. Only the fields the bridge uses. */
public final class Item {
    public final String kind,id,name,artist,artistId,album,albumId,suffix;
    public final int duration;
    /** Popularity on this server, for «топ песен» when Navidrome has no external top list. */
    public int playCount,rating;public boolean starred;
    public Item(String kind,String id,String name,String artist,String artistId,String album,String albumId,String suffix,int duration){
        this.kind=kind;this.id=id;this.name=name==null?"":name;this.artist=artist==null?"":artist;this.artistId=artistId==null?"":artistId;
        this.album=album==null?"":album;this.albumId=albumId==null?"":albumId;this.suffix=suffix==null?"":suffix;this.duration=duration;
    }
    static Item artist(String id,String name){return new Item("artist",id,name,name,id,null,null,null,0);}
    static Item album(String id,String name,String artist,String artistId){return new Item("album",id,name,artist,artistId,name,id,null,0);}
    static Item song(String id,String title,String artist,String artistId,String album,String albumId,String suffix,int duration){
        return new Item("song",id,title,artist,artistId,album,albumId,suffix,duration);
    }
    static Item playlist(String id,String name){return new Item("playlist",id,name,null,null,null,null,null,0);}
    static Item genre(String name,int songs){Item genre=new Item("genre",name,name,null,null,null,null,null,0);genre.playCount=songs;return genre;}
    public String toString(){
        if("song".equals(kind))return artist+" — "+name;
        if("album".equals(kind))return artist+" — "+name+" (album)";
        return name+" ("+kind+")";
    }
}
