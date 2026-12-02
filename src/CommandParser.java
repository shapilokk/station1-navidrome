import java.util.*;
import java.util.regex.*;

/** Explicit Navidrome requests; generic controls are accepted only in Navidrome mode. */
public final class CommandParser {
    static final int FLAGS=Pattern.CASE_INSENSITIVE|Pattern.UNICODE_CASE;
    static final String SERVICE="(?:navi\\s*drome|навидром[а-яё]*|нави\\s+дром[а-яё]*|навидрон[а-яё]*|нави\\s+дрон[а-яё]*)";
    /** Group 1 is the verb: «найди / поищи / подбери / собери» build a shuffled selection of everything that matches. */
    static final String VERB="(включи|включай|поставь|сыграй|играй|запусти|найди|поищи|подбери|собери)";
    static final String SEARCH_VERB="(?:найди|поищи|подбери|собери)";
    static final String TOP="(?:топ(?:\\s+(?:песен|треков|хитов|композиций))?|топовые (?:песни|треки)|лучшие (?:песни|треки|хиты|композиции)|лучшее"
        +"|самые популярные (?:песни|треки)|популярные (?:песни|треки)|самое популярное|хиты)";
    static final String POLITE="(?:\\s+(?:мне|нам|пожалуйста))*";
    /** Words that look like "включи ..." but must not stop the music: smart home, volume, timers. */
    static final Pattern NOT_MUSIC=Pattern.compile(".*(?:свет|ламп|люстр|подсветк|ночник|телевизор|кондиционер|чайник|пылесос|обогрев|увлажнител|розетк|будильник|таймер|напоминани|вентилятор|бойлер|отоплени|громк|громче|тише|звук).*",FLAGS);
    static final Pattern OTHER_MUSIC=Pattern.compile(".*(?:(?:включи|поставь|сыграй|запусти) .+|sound\\s*cloud|саунд\\s*клауд|spotify|спотифа).*",FLAGS);

    public static final class Request {
        public final String kind,query;public final boolean shuffle,ordered;
        Request(String kind,String query,boolean shuffle){this(kind,query,shuffle,false);}
        Request(String kind,String query,boolean shuffle,boolean ordered){this.kind=kind;this.query=query;this.shuffle=shuffle;this.ordered=ordered;}
        public String toString(){return kind+(query.length()>0?" \""+query+"\"":"")+(shuffle?" shuffle":"")+(ordered?" ordered":"");}
    }
    public static final class Control {
        public final String command;public final long seconds;
        Control(String command,long seconds){this.command=command;this.seconds=seconds;}
        public String toString(){return command+("seek".equals(command)?" "+seconds:"");}
    }

    /** «на сервере», «с моего сервера», «в облаке», «из домашнего облака», «в облачном хранилище». */
    static final String SERVER="(?:(?:мо[йеё]м?|моего|сво[йеё]м?|своего|наш[а-яё]*|домашн[а-яё]*|личн[а-яё]*|собственн[а-яё]*)\\s+)?"
        +"(?:сервер[а-яё]*|облач?к[а-яё]*|облачн[а-яё]*\\s+хранилищ[а-яё]*)";

    final Pattern prefix,suffix,bare;
    /** In Navidrome mode «найди песни / музыку / треки …» needs no service word: «найди аптеку» stays with Alice. */
    static final Pattern ACTIVE_SEARCH=Pattern.compile("^"+SEARCH_VERB+POLITE+"\\s+(?:песни|треки|музыку|композиции)\\s+(.{1,180})$",FLAGS);
    public CommandParser(List<String> aliases,boolean serverWords){
        StringBuilder service=new StringBuilder(SERVICE.substring(0,SERVICE.length()-1));
        for(String alias:aliases){alias=clean(alias);if(alias.length()>1)service.append('|').append(Pattern.quote(alias).replace(" ","\\E\\s+\\Q"));}
        service.append(')');
        // ASR often glues the preposition: «на видроме». Server words need a preposition: «включи сервер» is not music.
        String place="(?:(?:в|во|на|из|с|со|через)\\s+"+service+"|на\\s*видром[а-яё]*"
            +(serverWords?"|(?:в|во|на|из|с|со)\\s+"+SERVER:"")+")";
        prefix=Pattern.compile("^"+VERB+POLITE+"\\s+"+place+"(?:[\\s,:—-]+(.{1,180}))?$",FLAGS);
        suffix=Pattern.compile("^"+VERB+POLITE+"\\s+(.{1,180}?)\\s+"+place+"$",FLAGS);
        bare=Pattern.compile("^(?:"+VERB.replace("(включи","(?:включи")+POLITE+"\\s+)?"+service+"$",FLAGS);
    }
    public CommandParser(){this(Collections.<String>emptyList(),true);}

    static String clean(String text){
        if(text==null)return "";
        return text.replace(' ',' ').replace("​","").replaceAll("\\s+"," ").trim()
            .replaceFirst("(?iu)^алиса[\\s,.:!]+","").replaceFirst("[.!?]+$","").trim();
    }
    static String lower(String text){return clean(text).toLowerCase(new Locale("ru")).replace('ё','е');}

    public Request parse(String text){
        text=clean(text);
        if(bare.matcher(text).matches())return new Request("random","",true);
        Matcher m=prefix.matcher(text);
        if(!m.matches())m=suffix.matcher(text);
        if(!m.matches())return null;
        String query=m.group(2)==null?"":m.group(2).trim();
        return request(query,m.group(1).toLowerCase(new Locale("ru")).matches(SEARCH_VERB));
    }
    /** Only while Navidrome plays: «найди песни Eminem» without naming the service. */
    public Request parseActive(String text){
        Matcher m=ACTIVE_SEARCH.matcher(clean(text));
        return m.matches()?request(m.group(1),true):null;
    }
    static String edges(String text){return text.replaceAll("^[\\s,;:—–-]+|[\\s,;:—–.!?-]+$","").trim();}
    static Request request(String query){return request(query,false);}
    static Request request(String query,boolean search){
        boolean shuffle=false,ordered=false;
        // ASR leaves commas and dashes at the edges («Eminem,»); they break Navidrome's search.
        String q=edges(query);
        Matcher mix=Pattern.compile("^(.*?)[\\s,]*(?:вперемешку|в случайном порядке|в перемешку|перемешанн[а-яё]*|рандомно)$",FLAGS).matcher(q);
        if(mix.matches()){q=edges(mix.group(1));shuffle=true;}
        Matcher order=Pattern.compile("^(.*?)[\\s,]*(?:по порядку|подряд|в исходном порядке|без перемешивания)$",FLAGS).matcher(q);
        if(order.matches()){q=edges(order.group(1));ordered=true;shuffle=false;}
        String l=q.toLowerCase(new Locale("ru")).replace('ё','е');
        if(l.length()==0||l.matches("(?:что[ -]?(?:нибудь|то)|случайн[а-я]*(?: (?:музыку|песни|треки))?|музыку|рандом|микс|всю музыку|все|мою музыку|любую музыку|что угодно|(?:всю |мою )?(?:библиотеку|медиатеку|коллекцию))"))
            return new Request("random","",true);
        if(l.matches("(?:(?:мое |мои )?избранн(?:ое|ые(?: песни| треки)?)|любимое|любимые(?: песни| треки)?|мои лайки|лайкнутое|понравившееся|отмеченное)"))
            return new Request("starred","",!ordered,ordered);
        // «топ песен Eminem», «лучшие песни артиста Eminem», «топ песен»: most popular first.
        Matcher top=Pattern.compile("^"+TOP+"(?:\\s+(?:у|от|артиста|исполнителя|группы|певца|певицы))?(?:\\s+(.{1,180}))?$",FLAGS).matcher(q);
        if(top.matches())return new Request("top",top.group(1)==null?"":edges(top.group(1)),false,true);
        String[][] kinds={
            {"genre","(?:жанр|стиль|(?:музыку |песни |треки )?(?:в жанре|в стиле))"},
            {"playlist","(?:плейлист|плей лист|плэйлист|подборку)"},
            {"album","(?:альбом|альбома|пластинку|диск)"},
            {"artist","(?:исполнителя|исполнитель|артиста|артист|группу|группа|группы|певца|певицу|музыканта)"},
            {"song","(?:песню|песня|трек|композицию|сингл)"},
            {"artist","(?:песни|музыку|треки)"}};
        for(String[] kind:kinds){
            Matcher k=Pattern.compile("^"+kind[1]+"\\s+(.{1,180})$",FLAGS).matcher(q);
            if(!k.matches())continue;
            // «найди песни / группу X» means everything about X, not one artist's discography.
            String type=search&&("artist".equals(kind[0])||"song".equals(kind[0]))?"search":kind[0];
            return new Request(type,edges(k.group(1)),shuffle,ordered);
        }
        return new Request(search?"search":"auto",q,shuffle,ordered);
    }

    public static Control control(String text){
        String t=lower(text).replaceAll("[,!?.]","").trim();
        if(t.matches("(?:стоп|хватит|тихо|замолчи|пауза|на паузу|поставь на паузу|останови(?:сь)?(?: музыку| трек| песню| воспроизведение)?|выключи музыку)"))return new Control("pause",0);
        if(t.matches("(?:выключи|закрой|останови) "+SERVICE))return new Control("stop",0);
        if(t.matches("(?:продолжи|продолжай|возобнови|играй|продолжи воспроизведение|продолжи музыку|сними с паузы|включи обратно)"))return new Control("resume",0);
        if(t.matches("(?:следующий|следующая|следующую|дальше|пропусти|другую|другой трек|другую песню|переключи|(?:включи |давай )?следующ(?:ий трек|ую песню|ая песня|ий)|переключи (?:трек|песню))"))return new Control("next",0);
        if(t.matches("(?:предыдущий|предыдущая|предыдущую|назад|верни(?: трек| песню)?|прошлый трек|прошлую песню|(?:включи )?предыдущ(?:ий трек|ую песню|ая песня))"))return new Control("previous",0);
        if(t.matches("(?:сначала|с начала|заново|включи сначала|включи заново|начни сначала|в начало|перемотай в начало|перемотай на начало)"))return new Control("position",0);
        if(t.matches("(?:перемешай|перемешай (?:треки|песни|музыку|очередь)|включи вперемешку|вперемешку|в случайном порядке)"))return new Control("shuffle",0);
        if(t.matches("(?:повторяй|повторяй (?:этот )?(?:трек|песню)|поставь на повтор|включи повтор|повтор трека|зацикли(?: трек| песню)?)"))return new Control("repeat-on",0);
        if(t.matches("(?:выключи повтор|отключи повтор|не повторяй|убери повтор)"))return new Control("repeat-off",0);
        if(t.matches("(?:лайк|поставь лайк|мне нравится|нравится|добавь в избранное|в избранное|сохрани(?: трек| песню)?)"))return new Control("star",0);
        if(t.matches("(?:дизлайк|не нравится|мне не нравится|убери лайк|убери из избранного)"))return new Control("unstar",0);
        // «вперёд», «трек назад», «переключи вперёд», «на одну песню назад»; «перемотай вперёд» stays a seek.
        Matcher step=Pattern.compile("^(?:(?:переключи|листай|пролистай|давай|еще)(?: (?:трек|песню))? |(?:на )?(?:один |одну )?(?:трек|песню) )?(вперед|назад)(?: (?:на )?(?:один |одну )?(?:трек|песню))?$").matcher(t);
        if(step.matches())return new Control("вперед".equals(step.group(1))?"next":"previous",0);
        return seek(t);
    }
    static Control seek(String t){
        Matcher m=Pattern.compile("^(перемотай|промотай|перемотка|отмотай|мотни)(?: (.*))?$",FLAGS).matcher(t);
        if(!m.matches())return null;
        long direction=m.group(1).equals("отмотай")?-1:1,unit=0;
        StringBuilder amount=new StringBuilder();
        for(String word:(m.group(2)==null?"":m.group(2)).split(" ")){
            if(word.length()==0||word.equals("на")||word.equals("к")||word.equals("еще"))continue;
            if(word.equals("вперед"))direction=1;
            else if(word.equals("назад"))direction=-1;
            else if(word.startsWith("секунд"))unit=1;
            else if(word.startsWith("минут"))unit=60;
            else if(word.equals("полминуты")){unit=1;amount.setLength(0);amount.append("30");}
            else{if(amount.length()>0)amount.append(' ');amount.append(word);}
        }
        long value;
        if(amount.length()==0)value=unit==0?30:1;
        else{value=number(amount.toString());if(value<0)return null;}
        if(unit==0)unit=1;
        value*=unit;
        if(value>86400)return null;
        return new Control("seek",direction*value);
    }
    static long number(String value){
        if(value.matches("[0-9]{1,5}"))return Long.parseLong(value);
        String[] names={"ноль","один","два","три","четыре","пять","шесть","семь","восемь","девять","десять","одиннадцать","двенадцать","тринадцать","четырнадцать","пятнадцать","шестнадцать","семнадцать","восемнадцать","девятнадцать","двадцать","тридцать","сорок","пятьдесят","шестьдесят","семьдесят","восемьдесят","девяносто","сто"};
        value=value.replace("одну","один").replace("одна","один").replace("две","два").replace("пару","два");
        long total=0;
        for(String word:value.split(" ")){int i=Arrays.asList(names).indexOf(word);if(i<0)return -1;total+=i<20?i:i<28?(i-18)*10:100;}
        return total;
    }
    /** A different music request («включи в Спотифай …», «включи Кино»): Navidrome yields. */
    public static boolean otherMusic(String text){
        String t=lower(text);
        return OTHER_MUSIC.matcher(t).matches()&&!NOT_MUSIC.matcher(t).matches();
    }
}
