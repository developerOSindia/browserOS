package in.devos.browser;

import java.io.*;
import java.net.*;
import java.util.*;
import java.util.regex.*;

final class Hls {
    interface Source {
        InputStream open(URI url) throws IOException;
        default void discard(URI url){}
    }
    interface Progress { void update(int n,int total) throws IOException; }
    static final Source HTTPS = url -> {
        HttpURLConnection c = (HttpURLConnection)url.toURL().openConnection();
        c.setInstanceFollowRedirects(false);
        c.setConnectTimeout(12000);
        c.setReadTimeout(20000);
        c.setUseCaches(false);
        if (c.getResponseCode()!=200) {
            c.disconnect();
            throw new IOException();
        }
        return new FilterInputStream(c.getInputStream()) {
            @Override public void close() throws IOException {
                try { super.close(); } finally { c.disconnect(); }
            }
        };
    };

    static final class Variant {
        final String label;
        final URI video;
        final URI audio;
        Variant(String label,URI video,URI audio){this.label=label;this.video=video;this.audio=audio;}
    }
    static String attr(String line,String key) {
        Matcher m=Pattern.compile("(?:[:,])"+key+"=(?:\"([^\"]*)\"|([^,]*))").matcher(line);
        return m.find()?(m.group(1)!=null?m.group(1):m.group(2)):"";
    }
    static boolean same(URI base,URI other){
        return "https".equalsIgnoreCase(other.getScheme()) && base.getAuthority().equalsIgnoreCase(other.getAuthority());
    }

    static Map<String,Variant> qualities(URI base, Source source) throws IOException {
        Map<String,Variant> results = new LinkedHashMap<>();
        Map<String,URI> audio=new HashMap<>();
        Map<String,String> groups=new HashMap<>();
        if (!"https".equalsIgnoreCase(base.getScheme()) || base.getHost()==null || base.getUserInfo()!=null)
            throw new IOException();
        try (BufferedReader in=new BufferedReader(new InputStreamReader(source.open(base),"UTF-8"))) {
            if (!"#EXTM3U".equals(in.readLine())) throw new IOException();
            String label=null,group="";
            int size=0;
            for(String line;(line=in.readLine())!=null;) {
                if ((size+=line.length()+1)>1048576 || results.size()>100) throw new IOException();
                line=line.trim();
                if(line.startsWith("#EXT-X-SESSION-KEY")) return Collections.emptyMap();
                if(line.startsWith("#EXT-X-MEDIA:") && attr(line,"TYPE").equals("AUDIO")){
                    String id=attr(line,"GROUP-ID"),path=attr(line,"URI");
                    URI track=base.resolve(path);
                    if(!path.isEmpty() && same(base,track) && (!audio.containsKey(id)||attr(line,"DEFAULT").equals("YES")))audio.put(id,track);
                }
                if(line.startsWith("#EXT-X-STREAM-INF:")) {
                    group=attr(line,"AUDIO");
                    Matcher height=Pattern.compile("RESOLUTION=\\d+x(\\d+)").matcher(line);
                    Matcher rate=Pattern.compile("[:,]BANDWIDTH=(\\d+)").matcher(line);
                    if(!group.isEmpty() && !attr(line,"CODECS").contains("mp4a.")){
                        label=null;
                        continue;
                    }
                    label=height.find()?height.group(1)+"p":"HLS";
                    if(rate.find()) label+=" · "+Long.parseLong(rate.group(1))/1000+" kbps";
                } else if(label!=null && !line.isEmpty() && !line.startsWith("#")) {
                    URI u=base.resolve(line);
                    if ("https".equalsIgnoreCase(u.getScheme()) && base.getAuthority().equalsIgnoreCase(u.getAuthority()))
                        {results.put(u.toString(),new Variant(label,u,null));groups.put(u.toString(),group); }
                    label=null;
                }
            }
        }
        Iterator<Map.Entry<String,Variant>> it=results.entrySet().iterator();
        while(it.hasNext()){
            Map.Entry<String,Variant> item=it.next();
            String group=groups.get(item.getKey());
            if(group.isEmpty())continue;
            URI track=audio.get(group);
            if(track==null)it.remove();
            else item.setValue(new Variant(item.getValue().label,item.getValue().video,track));
        }
        return results;
    }

    static void save(URI base, Source source, OutputStream out, Progress progress, boolean master) throws IOException {
        if (!"https".equalsIgnoreCase(base.getScheme()) || base.getHost()==null || base.getUserInfo()!=null)
            throw new IOException();
        List<URI> segments = new ArrayList<>();
        URI variant=null;
        long rate=0, next=0;
        boolean end=false, duration=false;
        try (BufferedReader in = new BufferedReader(new InputStreamReader(source.open(base),"UTF-8"))) {
            if (!"#EXTM3U".equals(in.readLine())) throw new IOException();
            int size=0;
            for (String line; (line=in.readLine())!=null;) {
                if ((size+=line.length()+1)>1048576) throw new IOException();
                line=line.trim();
                if (line.isEmpty()) continue;
                if (line.matches("#EXT-X-(KEY|SESSION-KEY|MAP|BYTERANGE|MEDIA:|DISCONTINUITY|GAP|PART|I-FRAMES-ONLY).*"))
                    throw new IOException();
                if (line.startsWith("#EXT-X-STREAM-INF:")) {
                    if (!master) throw new IOException();
                    Matcher m=Pattern.compile("[:,]BANDWIDTH=([0-9]+)").matcher(line);
                    if (!m.find()) throw new IOException();
                    next=Long.parseLong(m.group(1));
                }
                if (line.equals("#EXT-X-ENDLIST")) end=true;
                if (line.startsWith("#EXTINF:")) duration=true;
                if (line.startsWith("#")) continue;
                URI u=base.resolve(line);
                if (!base.getAuthority().equalsIgnoreCase(u.getAuthority()) ||
                    !"https".equalsIgnoreCase(u.getScheme()) || end) throw new IOException();
                if (next>0) {
                    if (next>rate) { variant=u; rate=next; }
                    next=0;
                } else {
                    if (!duration || segments.size()>=4000) throw new IOException();
                    duration=false;
                    segments.add(u);
                }
            }
        }
        if (variant!=null && segments.isEmpty()) {
            save(variant,source,out,progress,false);
            return;
        }
        if (!end || segments.isEmpty() || duration || variant!=null) throw new IOException();
        long total=0;
        int count=0;
        for (URI u:segments) {
            progress.update(count++,segments.size());
            boolean aac=u.getPath().endsWith(".aac");
            byte[] bytes=segment(u,source,aac);
            if((total+=bytes.length)>2147483648L)throw new IOException();
            out.write(bytes);
        }
    }

    static byte[] segment(URI uri,Source source,boolean aac)throws IOException {
        IOException failure=null;
        for(int attempt=0;attempt<3;attempt++){
            if(Thread.currentThread().isInterrupted())throw new InterruptedIOException();
            try(InputStream in=source.open(uri)){
                ByteArrayOutputStream bytes=new ByteArrayOutputStream();
                byte[] buf=new byte[32768];
                for(int n;(n=in.read(buf))!=-1;){
                    if(Thread.currentThread().isInterrupted())throw new InterruptedIOException();
                    if(bytes.size()+n>33554432)throw new IOException();
                    bytes.write(buf,0,n);
                }
                byte[] data=bytes.toByteArray();
                if(aac){
                    int p=0;
                    while(data.length-p>=10 && data[p]=='I' && data[p+1]=='D' && data[p+2]=='3'){
                        int length=0;
                        for(int j=6;j<10;j++)length=(length<<7)|(data[p+j]&127);
                        p+=length+10;
                    }
                    if(p+2>data.length || (data[p]&255)!=255 || (data[p+1]&240)!=240)throw new IOException();
                    return Arrays.copyOfRange(data,p,data.length);
                }
                if(data.length==0 || data.length%188!=0)throw new IOException();
                for(int i=0;i<data.length;i+=188)if(data[i]!=0x47)throw new IOException();
                return data;
            }catch(IOException e){
                if(e instanceof InterruptedIOException && Thread.currentThread().isInterrupted())throw e;
                if(!(e instanceof InterruptedIOException))source.discard(uri);
                failure=e;
            }
        }
        throw failure;
    }
}




