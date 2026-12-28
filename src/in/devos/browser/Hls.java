package in.devos.browser;

import in.devos.browser.privacy.PrivacyEngine;
import java.io.*;
import java.net.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.regex.*;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLSocketFactory;

final class Hls {
    private static final int CONNECT_TIMEOUT_MS = 12_000;
    private static final int READ_TIMEOUT_MS = 20_000;
    private static final int STREAM_BUFFER_BYTES = 65_536;
    private static final long MAX_SEGMENT_BYTES = 33_554_432L;
    private static final long MAX_TOTAL_BYTES = 2_147_483_648L;

    interface Source {
        InputStream open(URI url) throws IOException;
        default void discard(URI url){}
    }
    interface Progress { void update(int n,int total) throws IOException; }

    static final Source HTTPS = url -> {
        if (url == null || !"https".equalsIgnoreCase(url.getScheme()) || url.getRawUserInfo() != null) {
            throw new IOException("HTTPS URL required");
        }
        String host = url.getHost();
        if (host == null || host.isEmpty() || PrivacyEngine.isPrivateOrLocalHost(host)) {
            throw new IOException("Blocked non-public HLS host");
        }
        URL targetUrl = url.toURL();
        if (!host.equalsIgnoreCase(targetUrl.getHost())) {
            throw new IOException("HLS host validation mismatch");
        }
        InetAddress[] resolved = InetAddress.getAllByName(host);
        if (resolved == null || resolved.length == 0) {
            throw new IOException("Unable to resolve HLS host");
        }
        for (InetAddress addr : resolved) {
            if (addr.isAnyLocalAddress() || addr.isLoopbackAddress() || addr.isLinkLocalAddress()
                    || addr.isSiteLocalAddress() || addr.isMulticastAddress()
                    || PrivacyEngine.isPrivateOrLocalHost(addr.getHostAddress())) {
                throw new IOException("HLS host resolves to non-public address");
            }
        }
        InetAddress pinned = resolved[0];
        HttpsURLConnection c = (HttpsURLConnection) targetUrl.openConnection(Proxy.NO_PROXY);
        SSLSocketFactory baseFactory = HttpsURLConnection.getDefaultSSLSocketFactory();
        c.setSSLSocketFactory(new PinnedHlsSocketFactory(baseFactory, host, pinned));
        c.setInstanceFollowRedirects(false);
        c.setConnectTimeout(CONNECT_TIMEOUT_MS);
        c.setReadTimeout(READ_TIMEOUT_MS);
        c.setUseCaches(false);
        if (c.getResponseCode() != 200) {
            c.disconnect();
            throw new IOException("HLS HTTP " + c.getResponseCode());
        }
        return new FilterInputStream(c.getInputStream()) {
            @Override public void close() throws IOException {
                try { super.close(); } finally { c.disconnect(); }
            }
        };
    };

    private static final class PinnedHlsSocketFactory extends SSLSocketFactory {
        private final SSLSocketFactory delegate;
        private final String expectedHost;
        private final InetAddress pinnedAddress;

        PinnedHlsSocketFactory(SSLSocketFactory delegate, String expectedHost, InetAddress pinnedAddress) {
            this.delegate = delegate;
            this.expectedHost = expectedHost;
            this.pinnedAddress = pinnedAddress;
        }

        @Override public String[] getDefaultCipherSuites() { return delegate.getDefaultCipherSuites(); }
        @Override public String[] getSupportedCipherSuites() { return delegate.getSupportedCipherSuites(); }

        @Override
        public Socket createSocket(Socket s, String host, int port, boolean autoClose) throws IOException {
            if (!expectedHost.equalsIgnoreCase(host)) throw new IOException("Unexpected HLS host: " + host);
            return delegate.createSocket(s, expectedHost, port, autoClose);
        }

        @Override
        public Socket createSocket(String host, int port) throws IOException {
            if (!expectedHost.equalsIgnoreCase(host)) throw new IOException("Unexpected HLS host: " + host);
            Socket raw = new Socket();
            raw.connect(new InetSocketAddress(pinnedAddress, port), CONNECT_TIMEOUT_MS);
            return delegate.createSocket(raw, expectedHost, port, true);
        }

        @Override
        public Socket createSocket(String host, int port, InetAddress localHost, int localPort) throws IOException {
            if (!expectedHost.equalsIgnoreCase(host)) throw new IOException("Unexpected HLS host: " + host);
            Socket raw = new Socket();
            raw.bind(new InetSocketAddress(localHost, localPort));
            raw.connect(new InetSocketAddress(pinnedAddress, port), CONNECT_TIMEOUT_MS);
            return delegate.createSocket(raw, expectedHost, port, true);
        }

        @Override
        public Socket createSocket(InetAddress address, int port) throws IOException {
            Socket raw = new Socket();
            raw.connect(new InetSocketAddress(pinnedAddress, port), CONNECT_TIMEOUT_MS);
            return delegate.createSocket(raw, expectedHost, port, true);
        }

        @Override
        public Socket createSocket(InetAddress address, int port, InetAddress localAddress, int localPort) throws IOException {
            Socket raw = new Socket();
            raw.bind(new InetSocketAddress(localAddress, localPort));
            raw.connect(new InetSocketAddress(pinnedAddress, port), CONNECT_TIMEOUT_MS);
            return delegate.createSocket(raw, expectedHost, port, true);
        }
    }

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
        long total = 0;
        int count = 0;
        for (URI u : segments) {
            progress.update(count++, segments.size());
            String path = u.getPath();
            boolean aac = path != null && path.endsWith(".aac");
            long written = streamSegment(u, source, out, aac);
            if ((total += written) > MAX_TOTAL_BYTES) throw new IOException("HLS output exceeds 2 GB limit");
        }
    }

    static byte[] segment(URI uri, Source source, boolean aac) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        streamSegment(uri, source, out, aac);
        return out.toByteArray();
    }

    static long streamSegment(URI uri, Source source, OutputStream out, boolean aac) throws IOException {
        IOException failure = null;
        for (int attempt = 0; attempt < 3; attempt++) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
            Path tempFile = Files.createTempFile("hls-seg-", ".part");
            try {
                byte[] buf = new byte[STREAM_BUFFER_BYTES];
                long downloaded = 0;
                try (InputStream in = source.open(uri);
                     OutputStream tmpOut = Files.newOutputStream(tempFile)) {
                    for (int n; (n = in.read(buf)) != -1;) {
                        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
                        if (downloaded + n > MAX_SEGMENT_BYTES) throw new IOException("HLS segment exceeds 32 MB limit");
                        if (!aac) {
                            int idx = (int) ((188L - (downloaded % 188L)) % 188L);
                            while (idx < n) {
                                if (buf[idx] != 0x47) throw new IOException("Invalid TS sync byte");
                                idx += 188;
                            }
                        }
                        tmpOut.write(buf, 0, n);
                        downloaded += n;
                    }
                }
                if (!aac && (downloaded == 0 || downloaded % 188L != 0)) {
                    throw new IOException("Invalid TS segment length");
                }
                long written = 0;
                try (InputStream tmpIn = Files.newInputStream(tempFile)) {
                    if (aac) {
                        byte[] head = new byte[10];
                        int headLen;
                        while (true) {
                            headLen = readUpTo(tmpIn, head, 10);
                            if (headLen == 10 && head[0] == 'I' && head[1] == 'D' && head[2] == '3') {
                                int id3Len = ((head[6] & 0x7F) << 21)
                                    | ((head[7] & 0x7F) << 14)
                                    | ((head[8] & 0x7F) << 7)
                                    | (head[9] & 0x7F);
                                skipExact(tmpIn, id3Len);
                            } else {
                                break;
                            }
                        }
                        if (headLen < 2 || (head[0] & 0xFF) != 0xFF || (head[1] & 0xF0) != 0xF0) {
                            throw new IOException("Invalid ADTS header");
                        }
                        out.write(head, 0, headLen);
                        written += headLen;
                    }
                    for (int n; (n = tmpIn.read(buf)) != -1;) {
                        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
                        out.write(buf, 0, n);
                        written += n;
                    }
                }
                return written;
            } catch (IOException e) {
                if (e instanceof InterruptedIOException && Thread.currentThread().isInterrupted()) throw e;
                if (!(e instanceof InterruptedIOException)) source.discard(uri);
                failure = e;
            } finally {
                try {
                    Files.deleteIfExists(tempFile);
                } catch (IOException ignored) {
                }
            }
        }
        throw failure;
    }

    private static int readUpTo(InputStream in, byte[] dst, int len) throws IOException {
        int total = 0;
        while (total < len) {
            int n = in.read(dst, total, len - total);
            if (n < 0) break;
            total += n;
        }
        return total;
    }

    private static void skipExact(InputStream in, long bytes) throws IOException {
        long remaining = bytes;
        byte[] discard = new byte[4096];
        while (remaining > 0) {
            int n = in.read(discard, 0, (int) Math.min(discard.length, remaining));
            if (n < 0) throw new IOException("Truncated ID3 tag");
            remaining -= n;
        }
    }
}




