import java.io.IOException;
import java.util.*;

/** Desktop checks run by build.py: phrase parsing, fuzzy matching, bounded IPC decoding. No Android calls. */
public final class Check {
    static int checks;
    static void expect(boolean condition,String what){checks++;if(!condition)throw new AssertionError(what);}
    static void request(CommandParser parser,String phrase,String expected){
        CommandParser.Request r=parser.parse(phrase);
        expect(expected==null?r==null:r!=null&&expected.equals(r.toString()),phrase+" → "+r+", expected "+expected);
    }
    static void control(String phrase,String expected){
        CommandParser.Control c=CommandParser.control(phrase);
        expect(expected==null?c==null:c!=null&&expected.equals(c.toString()),phrase+" → "+c+", expected "+expected);
    }
    public static void main(String[] args)throws Exception{
        CommandParser parser=new CommandParser(Arrays.asList("домашней медиатеке"),true);
        request(parser,"Алиса, включи на сервере Кино","auto \"Кино\"");
        request(parser,"включи с сервера альбом Аэробика","album \"Аэробика\"");
        request(parser,"включи на моём сервере Сплин","auto \"Сплин\"");
        request(parser,"поставь с домашнего сервера что-нибудь","random shuffle");
        request(parser,"включи в облаке Кино","auto \"Кино\"");
        request(parser,"включи из облака избранное","starred shuffle");
        request(parser,"включи Наутилус в облачке","auto \"Наутилус\"");
        request(parser,"сыграй Земфиру из моего облака","auto \"Земфиру\"");
        request(parser,"включи в облачном хранилище Аквариум","auto \"Аквариум\"");
        request(parser,"включи Кино на сервере","auto \"Кино\"");
        request(parser,"включи сервер",null);
        request(parser,"включи облако",null);
        request(new CommandParser(Collections.<String>emptyList(),false),"включи на сервере Кино",null);
        request(parser,"Алиса, включи в Навидроме Кино","auto \"Кино\"");
        request(parser,"включи на навидроме кино группа крови","auto \"кино группа крови\"");
        request(parser,"Включи Daft Punk в Navidrome","auto \"Daft Punk\"");
        request(parser,"поставь мне в навидром альбом Звезда по имени Солнце","album \"Звезда по имени Солнце\"");
        request(parser,"включи в навидроме группу Сплин вперемешку","artist \"Сплин\" shuffle");
        request(parser,"сыграй песню Владивосток 2000 на навидроме","song \"Владивосток 2000\"");
        request(parser,"включи в навидроме плейлист для бега","playlist \"для бега\"");
        request(parser,"включи в навидроме избранное","starred shuffle");
        request(parser,"включи в навидроме что-нибудь","random shuffle");
        request(parser,"включи навидром","random shuffle");
        request(parser,"Алиса, навидром.","random shuffle");
        request(parser,"включи на видроме Аукцыон","auto \"Аукцыон\"");
        request(parser,"включи в нави дроме Земфиру","auto \"Земфиру\"");
        request(parser,"включи в домашней медиатеке Наутилус","auto \"Наутилус\"");
        request(parser,"включи песни Кино в навидроме","artist \"Кино\"");
        request(parser,"включи в навидроме исполнителя Eminem,","artist \"Eminem\"");
        request(parser,"включи на сервере — Eminem.","auto \"Eminem\"");
        request(parser,"включи в навидроме мою библиотеку","random shuffle");
        request(parser,"включи в навидроме моё избранное","starred shuffle");
        request(parser,"включи в навидроме плейлист для бега по порядку","playlist \"для бега\" ordered");
        request(parser,"найди в навидроме Eminem","search \"Eminem\"");
        request(parser,"найди на сервере песни Кино","search \"Кино\"");
        request(parser,"поищи в облаке рок","search \"рок\"");
        request(parser,"найди в навидроме музыку в жанре рок","genre \"рок\"");
        request(parser,"включи в навидроме жанр джаз","genre \"джаз\"");
        request(parser,"включи на сервере музыку в стиле хип хоп","genre \"хип хоп\"");
        request(parser,"включи в навидроме топ песен Eminem","top \"Eminem\" ordered");
        request(parser,"включи в навидроме лучшие песни артиста Eminem","top \"Eminem\" ordered");
        request(parser,"включи лучшие песни Eminem на сервере","top \"Eminem\" ordered");
        request(parser,"включи на сервере популярные песни у Кино","top \"Кино\" ordered");
        request(parser,"включи в навидроме топ песен","top ordered");
        request(parser,"включи в навидроме хиты","top ordered");
        request(parser,"найди Eminem",null);
        expect("search \"Eminem\"".equals(String.valueOf(parser.parseActive("найди песни Eminem"))),"active search");
        expect("genre \"рок\"".equals(String.valueOf(parser.parseActive("подбери музыку в жанре рок"))),"active genre");
        expect(parser.parseActive("найди аптеку")==null,"pharmacy stays with Alice");
        request(parser,"Алиса, включи NCS в Spotify",null);
        request(parser,"Алиса, включи в Саундклауде NCS",null);
        request(parser,"Алиса, включи свет",null);
        request(parser,"включи Кино",null);

        control("Алиса, стоп","pause");
        control("поставь на паузу","pause");
        control("продолжи","resume");
        control("следующий трек","next");
        control("Дальше!","next");
        control("Предыдущий трек.","previous");
        control("Вперёд","next");
        control("назад","previous");
        control("трек вперед","next");
        control("песню назад","previous");
        control("переключи вперёд","next");
        control("переключи назад","previous");
        control("на одну песню назад","previous");
        control("ещё вперёд","next");
        control("вперед на один трек","next");
        control("листай назад","previous");
        control("перемотай назад","seek -30");
        control("перемотай вперёд на минуту","seek 60");
        control("перемотай на две минуты назад","seek -120");
        control("перемотай на 30 секунд","seek 30");
        control("перемотай вперёд","seek 30");
        control("отмотай на минуту","seek -60");
        control("перемотай на полминуты назад","seek -30");
        control("перемотай в начало","position");
        control("перемешай","shuffle");
        control("поставь лайк","star");
        control("мне не нравится","unstar");
        control("повторяй этот трек","repeat-on");
        control("выключи навидром","stop");
        control("громкость один",null);
        control("какая погода",null);
        control("перемотай на сорок пять секунд вперед","seek 45");
        control("перемотай на много секунд",null);

        expect(CommandParser.otherMusic("Алиса, включи в спотифай Кино"),"spotify yields");
        expect(CommandParser.otherMusic("включи радио максимум"),"radio yields");
        expect(!CommandParser.otherMusic("включи свет на кухне"),"light keeps playing");
        expect(!CommandParser.otherMusic("включи погромче"),"volume keeps playing");
        expect(!CommandParser.otherMusic("какая погода"),"weather keeps playing");

        expect(Fuzzy.key("депеш мод").equals(Fuzzy.key("Depeche Mode")),"key depeche "+Fuzzy.key("депеш мод")+" "+Fuzzy.key("Depeche Mode"));
        expect(Fuzzy.similarity("дафт панк","Daft Punk")>=0.85,"daft punk "+Fuzzy.similarity("дафт панк","Daft Punk"));
        expect(Fuzzy.similarity("рамштайн","Rammstein")>=0.85,"rammstein "+Fuzzy.similarity("рамштайн","Rammstein"));
        expect(Fuzzy.similarity("рик эстли","Rick Astley")>=0.85,"rick astley "+Fuzzy.similarity("рик эстли","Rick Astley"));
        expect(Fuzzy.similarity("кино","Кино")==1,"exact");
        expect(Fuzzy.similarity("группа крови","Группа крови (Remastered 2019)")==1,"brackets");
        expect(Fuzzy.similarity("кино","Аквариум")<0.5,"different artists");
        expect(Fuzzy.similarity("дафт панк","Deep Purple")<0.7,"daft vs deep "+Fuzzy.similarity("дафт панк","Deep Purple"));

        List<Item> artists=Arrays.asList(Item.artist("a1","Кино"),Item.artist("a2","Daft Punk"),Item.artist("a3","Depeche Mode"),Item.artist("a4","Аквариум"));
        List<Item> albums=Arrays.asList(Item.album("b1","Группа крови","Кино","a1"),Item.album("b2","Discovery","Daft Punk","a2"),Item.album("b3","Violator","Depeche Mode","a3"));
        List<Item> songs=Arrays.asList(
            Item.song("s1","Группа крови","Кино","a1","Группа крови","b1","mp3",286),
            Item.song("s2","Enjoy the Silence","Depeche Mode","a3","Violator","b3","flac",372),
            Item.song("s3","One More Time","Daft Punk","a2","Discovery","b2","flac",320),
            Item.song("s4","Кино","Сплин","a5","Гранатовый альбом","b5","mp3",200));
        Fuzzy.Choice c=Fuzzy.choose("кино",artists,albums,songs);
        expect(c!=null&&"a1".equals(c.item.id),"artist wins tie: "+c);
        c=Fuzzy.choose("дафт панк",artists,albums,songs);
        expect(c!=null&&"a2".equals(c.item.id),"translit artist: "+c);
        c=Fuzzy.choose("кино группа крови",artists,Collections.<Item>emptyList(),songs);
        expect(c!=null&&"s1".equals(c.item.id),"artist + title: "+c);
        c=Fuzzy.choose("виолатор",artists,albums,songs);
        expect(c!=null&&"b3".equals(c.item.id),"album: "+c);
        c=Fuzzy.choose("энджой зе сайленс",artists,albums,songs);
        expect(c!=null&&"s2".equals(c.item.id),"translit song: "+c);
        expect(Fuzzy.choose("земфира",artists,albums,songs)==null,"nothing");
        Fuzzy.Split split=Fuzzy.split("дафт панк ван мор тайм",artists);
        expect(split!=null&&"a2".equals(split.artist.id)&&"ван мор тайм".equals(split.rest),"split head");
        split=Fuzzy.split("группа крови кино",artists);
        expect(split!=null&&"a1".equals(split.artist.id)&&"группа крови".equals(split.rest),"split tail");
        expect(Fuzzy.similarity("ван мор тайм","One More Time")>=0.6,"title translit "+Fuzzy.similarity("ван мор тайм","One More Time"));

        List<Item> genres=Arrays.asList(Item.genre("Rock",10),Item.genre("Jazz",5),Item.genre("Hip-Hop",7),Item.genre("Electronic",3),Item.genre("Pop",9));
        for(String[] g:new String[][]{{"рок","Rock"},{"джаз","Jazz"},{"хип хоп","Hip-Hop"},{"электроника","Electronic"},{"поп","Pop"}}){
            Fuzzy.Choice genre=Fuzzy.best(g[0],genres);
            expect(genre!=null&&g[1].equals(genre.item.name)&&genre.score>=0.9,"genre "+g[0]+" → "+genre);
        }
        Item p1=Item.song("p1","A","X","x","","","mp3",1),p2=Item.song("p2","B","X","x","","","mp3",1),p3=Item.song("p3","C","X","x","","","mp3",1),p4=Item.song("p4","D","X","x","","","mp3",1);
        p1.playCount=2;p2.playCount=9;p3.playCount=2;p3.rating=5;p4.starred=true;
        List<Item> popular=Fuzzy.byPopularity(Arrays.asList(p1,p2,p3,p4));
        expect(popular.get(0)==p2&&popular.get(1)==p3&&popular.get(2)==p1&&popular.get(3)==p4,"popularity order");

        expect(AliceVoice.decode(AliceVoice.number(253,210)).number(253,0)==210,"varint");
        try{AliceVoice.decode(new byte[]{(byte)0x80});throw new AssertionError("truncated varint");}catch(IOException expected){}
        try{AliceVoice.decode(new byte[]{10,8,1});throw new AssertionError("truncated bytes");}catch(IOException expected){}
        byte[] state=AliceVoice.join(AliceVoice.number(1,2),AliceVoice.bytes(2,"включи в навидроме кино".getBytes("UTF-8")));
        AliceVoice.Fields fields=AliceVoice.decode(AliceVoice.join(AliceVoice.bytes(252,state),AliceVoice.number(253,3)));
        expect("включи в навидроме кино".equals(AliceVoice.decode(fields.bytes.get(252)).text(2)),"nested text");
        expect(AliceVoice.duplicate("same","стоп",1000,"same","стоп",500),"duplicate");
        expect(!AliceVoice.duplicate("same","продолжи",1000,"same","стоп",500),"other phrase");
        expect(!AliceVoice.duplicate("same","стоп",4000,"same","стоп",500),"later phrase");
        System.out.println("Navidrome parser, fuzzy matching and bounded IPC decoder: "+checks+" checks OK");
    }
}
