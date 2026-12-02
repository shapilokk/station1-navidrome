import java.util.*;

/**
 * Matching of recognised speech against library names. Alice writes foreign names in
 * Cyrillic («дафт панк», «депеш мод»), so names are also compared by a rough
 * transliterated consonant skeleton.
 */
public final class Fuzzy {
    static final Locale RU=new Locale("ru");
    static final String[] CYRILLIC={"а","a","б","b","в","v","г","g","д","d","е","e","ж","zh","з","z","и","i","й","i","к","k","л","l","м","m","н","n","о","o","п","p","р","r","с","s","т","t","у","u","ф","f","х","h","ц","ts","ч","ch","ш","sh","щ","sch","ъ","","ы","y","ь","","э","e","ю","yu","я","ya"};
    static final Map<Character,String> LATIN=new HashMap<Character,String>();
    static{for(int i=0;i<CYRILLIC.length;i+=2)LATIN.put(CYRILLIC[i].charAt(0),CYRILLIC[i+1]);}

    public static String norm(String text){
        if(text==null)return "";
        String t=text.toLowerCase(RU).replace('ё','е').replaceAll("\\([^)]*\\)|\\[[^\\]]*\\]"," ").replace("&"," ");
        StringBuilder out=new StringBuilder();
        for(int i=0;i<t.length();i++){char c=t.charAt(i);out.append(Character.isLetterOrDigit(c)?c:' ');}
        t=out.toString().replaceAll("\\s+"," ").trim();
        if(t.startsWith("the "))t=t.substring(4);
        return t;
    }
    public static boolean cyrillic(String text){
        for(int i=0;i<text.length();i++){char c=text.charAt(i);if(c>='а'&&c<='я'||c=='ё')return true;}
        return false;
    }
    public static String translit(String text){
        StringBuilder out=new StringBuilder();
        String t=text.toLowerCase(RU).replace('ё','е');
        for(int i=0;i<t.length();i++){char c=t.charAt(i);String latin=LATIN.get(c);out.append(latin==null?String.valueOf(c):latin);}
        return out.toString();
    }
    static final String[][] SOUNDS={{"dzh","j"},{"tch","s"},{"sch","s"},{"sh","s"},{"ch","s"},{"zh","s"},{"ph","f"},{"th","t"},{"ck","k"},{"kh","h"},
        {"ts","s"},{"tz","s"},{"x","ks"},{"q","k"},{"c","k"},{"w","v"},{"z","s"}};
    /** Rough pronunciation key: «депеш мод» and "Depeche Mode" both become "dapasmad". */
    public static String key(String text){
        StringBuilder out=new StringBuilder();
        for(String word:translit(norm(text)).split(" ")){
            if(word.length()==0)continue;
            for(String[] sound:SOUNDS)word=word.replace(sound[0],sound[1]);
            word=word.replaceAll("[aeiouy]+","a");
            if(word.length()>2&&word.endsWith("a"))word=word.substring(0,word.length()-1);
            out.append(word);
        }
        StringBuilder collapsed=new StringBuilder();
        for(int i=0;i<out.length();i++)if(i==0||out.charAt(i)!=out.charAt(i-1))collapsed.append(out.charAt(i));
        return collapsed.toString();
    }
    static double ratio(String a,String b){
        if(a.length()==0||b.length()==0)return 0;
        if(a.equals(b))return 1;
        int[] previous=new int[b.length()+1],current=new int[b.length()+1];
        for(int j=0;j<=b.length();j++)previous[j]=j;
        for(int i=1;i<=a.length();i++){
            current[0]=i;
            for(int j=1;j<=b.length();j++)current[j]=Math.min(Math.min(current[j-1]+1,previous[j]+1),previous[j-1]+(a.charAt(i-1)==b.charAt(j-1)?0:1));
            int[] swap=previous;previous=current;current=swap;
        }
        return 1-(double)previous[b.length()]/Math.max(a.length(),b.length());
    }
    public static double similarity(String query,String name){
        String a=norm(query).replace(" ",""),b=norm(name).replace(" ","");
        if(a.length()==0||b.length()==0)return 0;
        double plain=ratio(a,b);
        if(cyrillic(a)||cyrillic(b))plain=Math.max(plain,ratio(translit(a),translit(b)));
        String ka=key(query),kb=key(name);
        double sound=ka.length()>=3&&kb.length()>=3?ratio(ka,kb)*0.95:ka.equals(kb)&&ka.length()>0?0.9:0;
        return Math.max(plain,sound);
    }
    public static double songScore(String query,Item song){
        return Math.max(similarity(query,song.name),
            Math.max(similarity(query,song.artist+" "+song.name),similarity(query,song.name+" "+song.artist))-0.01);
    }
    public static double albumScore(String query,Item album){
        return Math.max(similarity(query,album.name),Math.max(similarity(query,album.artist+" "+album.name),similarity(query,album.name+" "+album.artist))-0.03);
    }

    public static final class Choice {
        public final Item item;public final double score;
        Choice(Item item,double score){this.item=item;this.score=score;}
        public String toString(){return item+" "+String.format(Locale.ROOT,"%.2f",score);}
    }
    static Choice best(String query,List<Item> items){
        Item best=null;double score=0;
        for(Item item:items){
            double s="song".equals(item.kind)?songScore(query,item):"album".equals(item.kind)?albumScore(query,item):similarity(query,item.name);
            if(s>score){score=s;best=item;}
        }
        return best==null?null:new Choice(best,score);
    }
    /** What a bare «включи в навидроме X» means: an artist, an album or a song. */
    public static Choice choose(String query,List<Item> artists,List<Item> albums,List<Item> songs){
        Choice artist=best(query,artists),album=best(query,albums),song=best(query,songs);
        double a=artist==null?0:artist.score,b=album==null?0:album.score,s=song==null?0:song.score;
        if(a>=0.85&&a>=s-0.03&&a>=b-0.03)return artist;
        if(b>=0.85&&b>=s)return album;
        if(s>=0.62)return song;
        if(a>=0.75&&a>=b)return artist;
        if(b>=0.75)return album;
        return null;
    }
    public static final class Split {
        public final Item artist;public final String rest;public final double score;
        Split(Item artist,String rest,double score){this.artist=artist;this.rest=rest;this.score=score;}
    }
    /** «Кино группа крови» / «группа крови кино»: an artist name at either end of the phrase. */
    public static Split split(String query,List<Item> artists){
        String[] words=norm(query).split(" ");
        Split best=null;
        for(int k=1;k<words.length;k++){
            String head=join(words,0,k),tail=join(words,k,words.length);
            for(Item artist:artists){
                double first=similarity(head,artist.name),last=similarity(tail,artist.name);
                if(first>=0.8&&(best==null||first>best.score))best=new Split(artist,tail,first);
                if(last>=0.8&&(best==null||last>best.score))best=new Split(artist,head,last);
            }
        }
        return best;
    }
    /** Most played first, then higher rated, then starred; ties keep their order (stable sort). */
    public static List<Item> byPopularity(List<Item> songs){
        List<Item> sorted=new ArrayList<Item>(songs);
        Collections.sort(sorted,new Comparator<Item>(){public int compare(Item a,Item b){
            if(a.playCount!=b.playCount)return b.playCount-a.playCount;
            if(a.rating!=b.rating)return b.rating-a.rating;
            return (b.starred?1:0)-(a.starred?1:0);
        }});
        return sorted;
    }
    static String join(String[] words,int from,int to){
        StringBuilder out=new StringBuilder();
        for(int i=from;i<to;i++){if(out.length()>0)out.append(' ');out.append(words[i]);}
        return out.toString();
    }
}
