package in.devos.browser;

import java.io.*;
import java.net.URI;
import java.util.*;

public class MediaTest {
    public static void main(String[] args) throws Exception {
        Policy.load(new FileInputStream("common/assets/light.txt"));
        assert Policy.blocked("sub.telemetry.001-studio.com");
        assert !Policy.blocked("nottelemetry.001-studio.com");
        assert !Policy.blocked("interactive-examples.mdn.mozilla.net");
        URI base = URI.create("https://example.org/master.m3u8");
        String master="#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=100\nlow\n#EXT-X-STREAM-INF:BANDWIDTH=200\nhigh";
        String media="#EXTM3U\n#EXTINF:2,\na.ts\n#EXTINF:2,\nb.ts\n#EXT-X-ENDLIST";
        Map<String,byte[]> files=new HashMap<>();
        files.put("/master.m3u8",master.getBytes());
        files.put("/high",media.getBytes());
        byte[] a=new byte[188*200];
        for(int i=0;i<a.length;i+=188) a[i]=0x47;
        files.put("/a.ts",a);
        files.put("/b.ts",a);
        Hls.Source source=u->new ByteArrayInputStream(files.get(u.getPath()));
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        Hls.save(base,source,out,(i,n)->{assert n==2;},true);
        assert out.size()==a.length*2;
        for(String bad:new String[]{media.replace("#EXT-X-ENDLIST",""),
                media.replace("a.ts","https://other.test/a.ts"),
                media.replace("a.ts","http://example.org/a.ts"),
                media.replace("a.ts","#EXT-X-KEY:METHOD=AES-128\na.ts"),
                media.replace("a.ts","#EXT-X-MAP:URI=init\na.ts")}) {
            files.put("/high",bad.getBytes());
            out.reset();
            try {Hls.save(base,source,out,(i,n)->{},true);throw new AssertionError();}
            catch(IOException expected) {assert out.size()==0;}
        }
        files.put("/master.m3u8",("#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=100,RESOLUTION=480x270,CODECS=mp4a.40.2,AUDIO=\"stereo\"\nvideo.m3u8\n"+
            "#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"stereo\",DEFAULT=YES,URI=\"audio.m3u8\"").getBytes());
        Hls.Variant paired=Hls.qualities(base,source).get("https://example.org/video.m3u8");
        assert paired.audio.equals(URI.create("https://example.org/audio.m3u8"));
        java.util.concurrent.atomic.AtomicInteger attempts=new java.util.concurrent.atomic.AtomicInteger();
        assert Arrays.equals(a,Hls.segment(base,u->new ByteArrayInputStream(attempts.getAndIncrement()==0?new byte[]{0}:a),false));
        assert attempts.get()==2;
        System.out.println("Filter and HLS checks passed");
    }
}

