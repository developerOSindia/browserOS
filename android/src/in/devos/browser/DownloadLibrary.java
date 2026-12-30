package in.devos.browser;

import android.content.Context;
import android.net.Uri;
import android.util.AtomicFile;
import in.devos.browser.privacy.PinnedHttpsClient;
import in.devos.browser.privacy.PrivacyEngine;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.*;
import javax.net.ssl.HttpsURLConnection;
import org.json.*;

public final class DownloadLibrary {
    static final int MAX_REDIRECTS = 5;
    static final long MAX_VIDEO_BYTES = 2147483648L;
    private static final String LAST_MODIFIED_PREFIX = "LM:";

    private static DownloadLibrary instance;
    public static synchronized DownloadLibrary get(Context context){
        if(instance==null)instance=new DownloadLibrary(context.getApplicationContext());
        return instance;
    }

    public static final class Job {
        public final File folder;
        public final String url,name,audio;
        public final boolean hls;
        public volatile boolean paused=true, running, failed, cancel;
        public volatile int percent;
        public volatile long downloadedBytes, totalBytes, speedBytesPerSec;
        public volatile int activeThreads = 1;
        public volatile String displayName, collection="";
        Job(File folder,String url,String name,String audio,boolean hls){
            this.folder=folder;this.url=url;this.name=name;this.audio=audio;this.hls=hls;this.displayName=name;
        }
        public File file(){return new File(folder,name);}
        public boolean complete(){return file().isFile();}
        public boolean visible(){return !cancel;}
    }

    final File base;
    final ExecutorService workers=Executors.newFixedThreadPool(4);
    final List<Job> jobs=new ArrayList<>();
    private final PinnedHttpsClient.DnsResolver dnsResolver;
    private final PinnedHttpsClient.ConnectionOpener connectionOpener;

    DownloadLibrary(Context context){
        this(new File(context.getFilesDir(),"video-library"), null, null);
        loadPersistedJobs();
    }

    /** Testing seam allowing deterministic DNS/connection injection without weakening production defaults. */
    DownloadLibrary(File baseDir,
                    PinnedHttpsClient.DnsResolver dnsResolver,
                    PinnedHttpsClient.ConnectionOpener connectionOpener){
        this.base=baseDir;
        this.base.mkdirs();
        this.dnsResolver=dnsResolver;
        this.connectionOpener=connectionOpener;
    }

    private void loadPersistedJobs(){
        File[] directories=base.listFiles();
        if(directories==null)return;
        Arrays.sort(directories,Comparator.comparingLong(File::lastModified).reversed());
        for(File folder:directories)try{
            byte[] data=new AtomicFile(new File(folder,"job.json")).readFully();
            JSONObject meta=new JSONObject(new String(data,StandardCharsets.UTF_8));
            Job job=new Job(folder,meta.getString("url"),meta.getString("name"),meta.getString("audio"),meta.getBoolean("hls"));
            job.percent=meta.optInt("progress",0);
            job.displayName=meta.optString("displayName",job.name);
            job.collection=meta.optString("collection","");
            if(new File(folder,"deleted").exists())erase(folder);
            else jobs.add(job);
        }catch(Exception ignored){}
    }

    public synchronized List<Job> list(){return new ArrayList<>(jobs);}

    Job add(String url,boolean hls,String fileName,URI audio)throws IOException {
        validateDownloadUrl(url);
        if(audio!=null)validateDownloadUrl(audio.toString());
        try {
            long avail = new android.os.StatFs(base.getAbsolutePath()).getAvailableBytes();
            if (!in.devos.browser.engine.DownloadQueuePolicy.hasEnoughStorage(avail, 0L)) {
                throw new IOException("Low storage space (need at least 64 MB free)");
            }
        } catch (IOException ioe) {
            throw ioe;
        } catch (Throwable ignored) {}
        File folder=new File(base,UUID.randomUUID().toString());
        if(!folder.mkdir())throw new IOException("Cannot create job directory");
        String safe=in.devos.browser.engine.DownloadQueuePolicy.sanitizeFilename(fileName);
        if(safe.equals("download.bin")) {
            String suffix = Long.toHexString(url.hashCode() & 0xffffffffL);
            safe = hls ? ("video-" + suffix + ".mp4") : ("download-" + suffix + ".bin");
        }
        Job job=new Job(folder,url,safe,audio==null?"":audio.toString(),hls);
        try{write(job);}
        catch(IOException error){erase(folder);throw error;}
        synchronized(this){
            jobs.add(0,job);
            resume(job);
        }
        return job;
    }

    private static final Object WRITE_LOCK = new Object();

    static void write(Job job)throws IOException {
        JSONObject meta=new JSONObject();
        try{
            meta.put("name",job.name).put("url",job.url).put("audio",job.audio)
                .put("hls",job.hls).put("progress",job.percent)
                .put("displayName",job.displayName).put("collection",job.collection);
        }catch(JSONException e){throw new IOException(e);}
        synchronized(WRITE_LOCK){
            AtomicFile atom=new AtomicFile(new File(job.folder,"job.json"));
            FileOutputStream stream=atom.startWrite();
            try{
                stream.write(meta.toString().getBytes(StandardCharsets.UTF_8));
                atom.finishWrite(stream);
            }catch(IOException error){atom.failWrite(stream);throw error;}
        }
    }

    public synchronized void organize(Job job,String title,String collection)throws IOException {
        if(!jobs.contains(job) || !job.complete() || job.cancel)throw new IOException("File unavailable");
        String cleaned=title.trim(),group=collection.trim();
        if(cleaned.isEmpty() || cleaned.length()>120 || group.length()>40 ||
            cleaned.matches(".*[\\\\/\\p{Cntrl}].*") || group.matches(".*[\\\\/\\p{Cntrl}].*"))
            throw new IOException("Invalid file name or folder");
        String oldName=job.displayName,oldGroup=job.collection;
        job.displayName=cleaned;
        job.collection=group;
        try {write(job);}
        catch(IOException e){job.displayName=oldName;job.collection=oldGroup;throw e;}
    }

    public synchronized void resume(Job job){
        if(job.cancel || job.complete())return;
        job.failed=false;
        job.paused=false;
        if(job.running)return;
        job.running=true;
        workers.execute(()->work(job));
    }

    public synchronized void pause(Job job){
        job.paused=true;
        job.speedBytesPerSec=0;
    }

    public synchronized void pauseAll(){
        for(Job job : jobs){
            if(!job.complete() && !job.cancel){
                job.paused=true;
                job.speedBytesPerSec=0;
            }
        }
    }

    public synchronized void resumeAll(){
        for(Job job : jobs){
            if(!job.complete() && !job.cancel && (job.paused || job.failed)){
                resume(job);
            }
        }
    }

    public synchronized long totalSpeedBytesPerSec(){
        long total=0L;
        for(Job job : jobs){
            if(!job.complete() && !job.paused && !job.cancel && !job.failed){
                total+=Math.max(0L, job.speedBytesPerSec);
            }
        }
        return total;
    }

    public void delete(Job job)throws IOException {
        boolean eraseNow;
        File folderToErase=job.folder;
        synchronized(this){
            File marker=new File(folderToErase,"deleted");
            if(!marker.exists() && !marker.createNewFile())throw new IOException();
            job.cancel=true;
            jobs.remove(job);
            eraseNow=!job.running;
        }
        if(eraseNow)erase(folderToErase);
    }

    static void erase(File file){
        File[] children=file.listFiles();
        if(children!=null)for(File child:children)erase(child);
        file.delete();
    }

    private void work(Job job){
        File part=new File(job.folder,"working.part");
        File segments=new File(job.folder,"segments");
        try{
            check(job);
            if(job.hls){
                segments.mkdirs();
                job.activeThreads = 6;
                prefetchHlsSegments(job, segments, URI.create(job.url));
                if(!job.audio.isEmpty()) prefetchHlsSegments(job, segments, URI.create(job.audio));
                Hls.Source source=new Hls.Source(){
                    public InputStream open(URI uri)throws IOException{return openCached(job,segments,uri);}
                    public void discard(URI uri){cacheFile(segments,uri).delete();}
                };
                Hls.Progress progress=(n,total)->progress(job,n,total);
                Transfer gate=new Transfer(){
                    @Override synchronized void check()throws IOException{DownloadLibrary.check(job);}
                };
                URI video=URI.create(job.url);
                if(job.audio.isEmpty()){
                    try(OutputStream stream=new FileOutputStream(part)){
                        Hls.save(video,source,gate.guard(stream),progress,true);
                    }
                }else{
                    File scratch=new File(job.folder,"mux");
                    erase(scratch);
                    if(!scratch.mkdir())throw new IOException();
                    try {PairedDownload.save(scratch,part,video,URI.create(job.audio),source,gate,progress);}
                    finally {erase(scratch);}
                }
            }else downloadFileFast(job,part);
            job.speedBytesPerSec = 0;
            job.activeThreads = 1;
            File trashSegments=null;
            boolean renamedTrash=false;
            boolean hasSegments=false;
            synchronized(this){
                check(job);
                if(!part.renameTo(job.file()))throw new IOException("Cannot publish video");
                job.percent=100;
                if(segments.exists()){
                    hasSegments=true;
                    trashSegments=new File(job.folder,"segments.trash");
                    renamedTrash=segments.renameTo(trashSegments);
                }
            }
            if(hasSegments){
                erase(renamedTrash ? trashSegments : segments);
            }
        }catch(InterruptedIOException paused){
            if(!job.paused && !job.cancel)job.failed=true;
        }catch(Exception error){
            if(!job.cancel && !job.paused)job.failed=true;
            android.util.Log.w("browserOSDownloads","Transfer stopped",error);
        }finally{
            boolean eraseFolder;
            boolean deletePart;
            synchronized(this){
                job.running=false;
                eraseFolder=job.cancel;
                deletePart=!job.cancel && job.hls;
                if(!job.paused && !job.failed && !job.cancel && !job.complete())resume(job);
            }
            if(eraseFolder)erase(job.folder);
            else if(deletePart)part.delete();
        }
    }

    static void check(Job job)throws IOException {
        if(job.paused || job.cancel)throw new InterruptedIOException();
    }

    static void progress(Job job,int n,int total)throws IOException {
        check(job);
        int percent=total<=0?0:Math.min(99,(int)(100L*n/total));
        if(percent>job.percent){job.percent=percent;write(job);}
    }

    static void progressLong(Job job,long n,long total)throws IOException {
        check(job);
        int percent=total<=0?0:Math.min(99,(int)(100L*n/total));
        if(percent>job.percent){job.percent=percent;write(job);}
    }

    static HttpURLConnection openHttpsConnection(String rawUrl, int connectMs, int readMs, String range, String ifRange) throws IOException {
        return openHttpsConnection(rawUrl, connectMs, readMs, range, ifRange, null, null);
    }

    /**
     * Opens a pinned HTTPS download connection with hop-by-hop redirect validation.
     * Each hop validates URL syntax/control chars/public-HTTPS rules, resolves DNS once via
     * {@link PinnedHttpsClient}, pins the resolved public IP in TLS socket creation, attaches
     * {@code Accept-Encoding: identity}, {@code Range}, and {@code If-Range} before requesting the
     * response code, and disconnects intermediate hops.
     */
    static HttpURLConnection openHttpsConnection(
            String rawUrl,
            int connectMs,
            int readMs,
            String range,
            String ifRange,
            PinnedHttpsClient.DnsResolver dnsResolver,
            PinnedHttpsClient.ConnectionOpener connectionOpener) throws IOException {
        if (range != null && containsControlChars(range)) {
            throw new IOException("Blocked Range header containing control characters");
        }
        if (ifRange != null && containsControlChars(ifRange)) {
            throw new IOException("Blocked If-Range header containing control characters");
        }
        validateDownloadUrl(rawUrl);
        String currentUrl = rawUrl.trim();
        PinnedHttpsClient.DnsResolver strictResolver = wrapStrictResolver(dnsResolver);

        for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
            validateDownloadUrl(currentUrl);
            final PinnedHttpsClient.PreparedConnection prepared;
            if (connectionOpener != null) {
                prepared = PinnedHttpsClient.openValidated(
                    currentUrl, connectMs, readMs, 0, false, strictResolver, null, connectionOpener);
            } else {
                prepared = PinnedHttpsClient.openValidated(
                    currentUrl, connectMs, readMs, 0, false, strictResolver, null);
            }
            HttpsURLConnection c = prepared.connection;
            boolean handOff = false;
            try {
                if (!isStrictlyPublicAddress(prepared.pinnedAddress)) {
                    throw new IOException("Blocked non-public pinned address");
                }
                c.setInstanceFollowRedirects(false);
                c.setUseCaches(false);
                c.setConnectTimeout(connectMs);
                c.setReadTimeout(readMs);
                c.setRequestProperty("Accept-Encoding", "identity");
                if (range != null && !range.isEmpty()) c.setRequestProperty("Range", range);
                if (ifRange != null && !ifRange.isEmpty()) c.setRequestProperty("If-Range", ifRange);
                int code = c.getResponseCode();
                if (isRedirectStatus(code)) {
                    String loc = c.getHeaderField("Location");
                    if (loc == null) {
                        throw new IOException("Redirect HTTP " + code + " missing Location header");
                    }
                    if (containsControlChars(loc)) {
                        throw new IOException("Blocked redirect Location containing control characters");
                    }
                    String cleanLoc = loc.trim();
                    if (cleanLoc.isEmpty()) {
                        throw new IOException("Redirect HTTP " + code + " missing Location header");
                    }
                    if (hop == MAX_REDIRECTS) {
                        throw new IOException("Too many redirects (>" + MAX_REDIRECTS + ")");
                    }
                    final String nextUrl;
                    try {
                        nextUrl = URI.create(currentUrl).resolve(cleanLoc).toString();
                    } catch (IllegalArgumentException e) {
                        throw new IOException("Malformed redirect Location header", e);
                    }
                    validateDownloadUrl(nextUrl);
                    currentUrl = nextUrl;
                    continue;
                }
                handOff = true;
                return c;
            } finally {
                if (!handOff) {
                    try { c.disconnect(); } catch (Exception ignored) {}
                }
            }
        }
        throw new IOException("Too many redirects (>" + MAX_REDIRECTS + ")");
    }

    static void validateDownloadUrl(String rawUrl) throws IOException {
        if (rawUrl == null || rawUrl.isEmpty()) {
            throw new IOException("Blocked empty download URL");
        }
        if (containsControlChars(rawUrl)) {
            throw new IOException("Blocked URL containing control characters");
        }
        String trimmed = rawUrl.trim();
        if (trimmed.isEmpty() || !PrivacyEngine.isPublicHttpsUrl(trimmed)) {
            throw new IOException("Blocked non-public or insecure URL: " + trimmed);
        }
        final URI uri;
        try {
            uri = URI.create(trimmed);
        } catch (IllegalArgumentException e) {
            throw new IOException("Malformed download URL", e);
        }
        String host = uri.getHost();
        if (host == null || host.isEmpty()) {
            throw new IOException("Missing host in download URL");
        }
        String unbracketed = host;
        if (unbracketed.startsWith("[") && unbracketed.endsWith("]")) {
            unbracketed = unbracketed.substring(1, unbracketed.length() - 1);
        }
        if (unbracketed.contains("%")) {
            throw new IOException("Blocked scoped IPv6 address: " + host);
        }
        if (isIpLiteral(unbracketed)) {
            try {
                InetAddress addr = InetAddress.getByName(unbracketed);
                if (!isStrictlyPublicAddress(addr)) {
                    throw new IOException("Blocked non-public IP literal: " + host);
                }
            } catch (UnknownHostException e) {
                throw new IOException("Invalid IP literal: " + host, e);
            }
        }
    }

    private static PinnedHttpsClient.DnsResolver wrapStrictResolver(PinnedHttpsClient.DnsResolver delegate) {
        final PinnedHttpsClient.DnsResolver base = delegate != null ? delegate : InetAddress::getAllByName;
        return host -> {
            InetAddress[] addrs = base.resolveAll(host);
            if (addrs == null || addrs.length == 0) {
                throw new UnknownHostException("No DNS addresses resolved for: " + host);
            }
            for (InetAddress addr : addrs) {
                if (!isStrictlyPublicAddress(addr)) {
                    throw new UnknownHostException("Blocked non-public address for: " + host);
                }
            }
            return addrs;
        };
    }

    static boolean isStrictlyPublicAddress(InetAddress a) {
        if (a == null || !PinnedHttpsClient.isPublicAddress(a)) return false;
        byte[] raw = a.getAddress();
        if (raw == null) return false;
        if (raw.length == 4) {
            return isStrictlyPublicIpv4Bytes(raw);
        }
        if (raw.length == 16) {
            if (isIpv4MappedOrCompatibleIpv6(raw)) {
                return isStrictlyPublicIpv4Bytes(Arrays.copyOfRange(raw, 12, 16));
            }
            int b0 = raw[0] & 0xFF;
            int b1 = raw[1] & 0xFF;
            if ((b0 & 0xFE) == 0xFC) return false; // fc00::/7 ULA
            if (b0 == 0xFE && (b1 & 0xC0) == 0x80) return false; // fe80::/10 link-local
            if (b0 == 0xFF) return false; // ff00::/8 multicast
        }
        return true;
    }

    private static boolean isStrictlyPublicIpv4Bytes(byte[] v4) {
        if (v4 == null || v4.length != 4) return false;
        int a = v4[0] & 0xFF;
        int b = v4[1] & 0xFF;
        if (a == 0) return false;                          // 0.0.0.0/8
        if (a == 10) return false;                         // 10.0.0.0/8
        if (a == 100 && b >= 64 && b <= 127) return false; // 100.64.0.0/10 CGNAT
        if (a == 127) return false;                        // 127.0.0.0/8 loopback
        if (a == 169 && b == 254) return false;            // 169.254.0.0/16 link-local
        if (a == 172 && b >= 16 && b <= 31) return false;  // 172.16.0.0/12
        if (a == 192 && b == 168) return false;            // 192.168.0.0/16
        if (a >= 224) return false;                        // 224.0.0.0/4 multicast + 240.0.0.0/4 reserved
        return true;
    }

    private static boolean isIpv4MappedOrCompatibleIpv6(byte[] raw) {
        for (int i = 0; i < 10; i++) {
            if (raw[i] != 0) return false;
        }
        int b10 = raw[10] & 0xFF;
        int b11 = raw[11] & 0xFF;
        return (b10 == 0xFF && b11 == 0xFF) || (b10 == 0x00 && b11 == 0x00);
    }

    private static boolean isIpLiteral(String host) {
        return host.matches("^\\d{1,3}(?:\\.\\d{1,3}){3}$") || host.contains(":");
    }

    private static boolean isRedirectStatus(int code) {
        return code == 301 || code == 302 || code == 303 || code == 307 || code == 308;
    }

    static boolean containsControlChars(String s) {
        if (s == null) return false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < 0x20 || c == 0x7F) return true;
        }
        return false;
    }

    static boolean isAllowedContentType(String type) {
        if (type == null) return false;
        String norm = type.trim().toLowerCase(Locale.ROOT);
        return norm.startsWith("video/") || norm.startsWith("application/octet-stream");
    }

    static String normalizeStrongEtag(String raw) {
        if (raw == null || containsControlChars(raw)) return "";
        String trimmed = raw.trim();
        if (trimmed.isEmpty() || trimmed.startsWith("W/") || trimmed.startsWith("w/")) return "";
        return trimmed;
    }

    static String normalizeLastModified(String raw) {
        if (raw == null || containsControlChars(raw)) return "";
        String trimmed = raw.trim();
        return trimmed.isEmpty() ? "" : trimmed;
    }

    private static boolean isAsciiDigits(String s) {
        if (s == null || s.isEmpty()) return false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < '0' || c > '9') return false;
        }
        return true;
    }

    static final class ContentRange {
        final long start;
        final long end;
        final long total; // -1 when '*'

        ContentRange(long start, long end, long total) {
            this.start = start;
            this.end = end;
            this.total = total;
        }
    }

    static ContentRange parseContentRange(String header) throws IOException {
        if (header == null || containsControlChars(header)) {
            throw new IOException("Missing or invalid Content-Range");
        }
        String trimmed = header.trim();
        if (!trimmed.regionMatches(true, 0, "bytes ", 0, 6)) {
            throw new IOException("Unsupported Content-Range unit: " + trimmed);
        }
        String spec = trimmed.substring(6).trim();
        int slash = spec.indexOf('/');
        if (slash <= 0 || slash != spec.lastIndexOf('/')) {
            throw new IOException("Malformed Content-Range: " + trimmed);
        }
        String rangePart = spec.substring(0, slash).trim();
        String totalPart = spec.substring(slash + 1).trim();
        int dash = rangePart.indexOf('-');
        if (dash <= 0 || dash != rangePart.lastIndexOf('-')) {
            throw new IOException("Malformed Content-Range bounds: " + trimmed);
        }
        String startStr = rangePart.substring(0, dash).trim();
        String endStr = rangePart.substring(dash + 1).trim();
        if (!isAsciiDigits(startStr) || !isAsciiDigits(endStr)
                || (!"*".equals(totalPart) && !isAsciiDigits(totalPart))) {
            throw new IOException("Non-numeric Content-Range: " + trimmed);
        }
        final long start;
        final long end;
        final long total;
        try {
            start = Long.parseLong(startStr);
            end = Long.parseLong(endStr);
            total = "*".equals(totalPart) ? -1L : Long.parseLong(totalPart);
        } catch (NumberFormatException e) {
            throw new IOException("Content-Range overflow: " + trimmed, e);
        }
        if (start < 0 || end < start) {
            throw new IOException("Invalid Content-Range interval: " + trimmed);
        }
        if (total != -1L && (total <= 0 || end >= total)) {
            throw new IOException("Content-Range exceeds total: " + trimmed);
        }
        return new ContentRange(start, end, total);
    }

    InputStream openCached(Job job,File directory,URI uri)throws IOException {
        check(job);
        File cached=cacheFile(directory,uri);
        if(cached.isFile())return new FileInputStream(cached);
        File temp=new File(directory,cached.getName()+"-"+Thread.currentThread().getId()+".part");
        try{
            try(InputStream in=Hls.HTTPS.open(uri);FileOutputStream out=new FileOutputStream(temp)){
                byte[] block=new byte[65536];
                long count=0;
                for(int n;(n=in.read(block))!=-1;){
                    check(job);
                    if((count+=n)>32L*1024*1024)throw new IOException("Segment too large");
                    out.write(block,0,n);
                }
            }
            if(!temp.renameTo(cached)){
                if(!cached.isFile())throw new IOException("Cannot checkpoint segment");
            }
            return new FileInputStream(cached);
        }finally{temp.delete();}
    }

    File cacheFile(File directory,URI uri){
        String key=UUID.nameUUIDFromBytes(uri.toString().getBytes(StandardCharsets.UTF_8)).toString();
        return new File(directory,key);
    }

    void prefetchHlsSegments(Job job, File directory, URI playlistUri) {
        ExecutorService pool = null;
        try {
            List<URI> segs = parseHlsSegmentList(playlistUri, true);
            if (segs.isEmpty()) return;
            // Deduplicate identical segment URIs to avoid parallel temp-file collisions
            List<URI> uniqueSegs = new ArrayList<>(new LinkedHashSet<>(segs));
            pool = Executors.newFixedThreadPool(6);
            java.util.concurrent.atomic.AtomicInteger done = new java.util.concurrent.atomic.AtomicInteger();
            java.util.concurrent.atomic.AtomicLong totalBytesAcc = new java.util.concurrent.atomic.AtomicLong();
            long startNs = System.nanoTime();
            List<Future<?>> futures = new ArrayList<>();
            for (URI u : uniqueSegs) {
                futures.add(pool.submit(() -> {
                    try {
                        check(job);
                        File cached = cacheFile(directory, u);
                        if (!cached.isFile()) {
                            openCached(job, directory, u).close();
                        }
                        long sz = cached.length();
                        long acc = totalBytesAcc.addAndGet(sz);
                        if (acc > 2147483648L) throw new IOException("HLS exceeds 2 GB cap");
                        job.downloadedBytes = acc;
                        double secs = Math.max(0.1, (System.nanoTime() - startNs) / 1e9);
                        job.speedBytesPerSec = (long) (acc / secs);
                        int finished = done.incrementAndGet();
                        progress(job, finished, uniqueSegs.size() + 2);
                    } catch (IOException ignored) {}
                }));
            }
            for (Future<?> f : futures) {
                try { f.get(); } catch (Exception ignored) {}
            }
        } catch (Exception ignored) {
        } finally {
            if (pool != null) pool.shutdownNow();
        }
    }

    private List<URI> parseHlsSegmentList(URI base, boolean master) throws IOException {
        if (!"https".equalsIgnoreCase(base.getScheme()) || base.getHost() == null || base.getUserInfo() != null)
            return Collections.emptyList();
        List<URI> segs = new ArrayList<>();
        URI bestVariant = null;
        long bestBw = 0, nextBw = 0;
        boolean dur = false;
        try (InputStream raw = Hls.HTTPS.open(base);
             BufferedReader in = new BufferedReader(new InputStreamReader(raw, StandardCharsets.UTF_8))) {
            if (!"#EXTM3U".equals(in.readLine())) return Collections.emptyList();
            for (String line; (line = in.readLine()) != null; ) {
                line = line.trim();
                if (line.isEmpty()) continue;
                if (line.matches("#EXT-X-(KEY|SESSION-KEY|MAP|BYTERANGE|DISCONTINUITY|GAP|PART|I-FRAMES-ONLY).*"))
                    return Collections.emptyList();
                if (line.startsWith("#EXT-X-STREAM-INF:")) {
                    if (!master) return Collections.emptyList();
                    java.util.regex.Matcher m = java.util.regex.Pattern.compile("[:,]BANDWIDTH=([0-9]+)").matcher(line);
                    if (m.find()) nextBw = Long.parseLong(m.group(1));
                } else if (line.startsWith("#EXTINF:")) {
                    dur = true;
                } else if (!line.startsWith("#")) {
                    URI u = base.resolve(line);
                    if (!"https".equalsIgnoreCase(u.getScheme()) || !base.getAuthority().equalsIgnoreCase(u.getAuthority())) continue;
                    if (nextBw > 0) {
                        if (nextBw > bestBw) { bestBw = nextBw; bestVariant = u; }
                        nextBw = 0;
                    } else if (dur) {
                        dur = false;
                        if (segs.size() < 4000) segs.add(u);
                    }
                }
            }
        }
        if (bestVariant != null && segs.isEmpty()) return parseHlsSegmentList(bestVariant, false);
        return segs;
    }

    /**
     * UC Browser-style multi-thread HTTP Range downloader (up to 6 parallel byte-range workers).
     * Automatically falls back to single-stream resumable download when Range or strong ETag is unsupported.
     */
    void downloadFileFast(Job job, File target) throws IOException {
        check(job);
        long totalLen = -1;
        String strongEtag = "";
        boolean supportsRanges = false;
        HttpURLConnection probe = openHttpsConnection(
            job.url, 10000, 12000, "bytes=0-0", null, dnsResolver, connectionOpener);
        try {
            int code = probe.getResponseCode();
            String type = probe.getContentType();
            if (isAllowedContentType(type)) {
                strongEtag = normalizeStrongEtag(probe.getHeaderField("ETag"));
                if (code == 206 && !strongEtag.isEmpty()) {
                    ContentRange cr = parseContentRange(probe.getHeaderField("Content-Range"));
                    long cl = probe.getContentLengthLong();
                    if (cr.start == 0 && cr.end == 0 && cr.total >= 1024L * 1024L && cr.total <= MAX_VIDEO_BYTES
                            && (cl < 0 || cl == 1)) {
                        totalLen = cr.total;
                        supportsRanges = true;
                    }
                }
            }
        } catch (Exception ignored) {
            supportsRanges = false;
        } finally {
            probe.disconnect();
        }

        if (!supportsRanges) {
            job.activeThreads = 1;
            downloadFile(job, target);
            return;
        }

        final int threads = Math.min(6, Math.max(2, (int) (totalLen / (512L * 1024L))));
        final long chunkSize = (totalLen + threads - 1) / threads;
        final File chunksFile = new File(job.folder, "chunks.json");
        final java.util.concurrent.atomic.AtomicLongArray offsets = new java.util.concurrent.atomic.AtomicLongArray(threads);
        final long[] ends = new long[threads];
        boolean resumed = false;
        if (!strongEtag.isEmpty() && chunksFile.isFile() && target.isFile() && target.length() == totalLen) {
            try {
                byte[] raw = new AtomicFile(chunksFile).readFully();
                JSONObject meta = new JSONObject(new String(raw, StandardCharsets.UTF_8));
                if (meta.optLong("total") == totalLen && meta.optInt("threads") == threads
                        && strongEtag.equals(meta.optString("etag", ""))) {
                    JSONArray arr = meta.getJSONArray("offsets");
                    boolean validOffsets = arr.length() == threads;
                    for (int i = 0; i < threads && validOffsets; i++) {
                        long startBound = i * chunkSize;
                        long endBound = Math.min(totalLen - 1, (i + 1L) * chunkSize - 1);
                        long saved = arr.getLong(i);
                        if (saved < startBound || saved > endBound + 1) validOffsets = false;
                        offsets.set(i, saved);
                        ends[i] = endBound;
                    }
                    resumed = validOffsets;
                }
            } catch (Exception ignored) {}
        }
        if (!resumed) {
            try (RandomAccessFile raf = new RandomAccessFile(target, "rw")) {
                raf.setLength(totalLen);
            }
            for (int i = 0; i < threads; i++) {
                offsets.set(i, i * chunkSize);
                ends[i] = Math.min(totalLen - 1, (i + 1L) * chunkSize - 1);
            }
        }

        job.totalBytes = totalLen;
        job.activeThreads = threads;
        final long fTotal = totalLen;
        final String fEtag = strongEtag;
        final java.util.concurrent.atomic.AtomicLong doneAcc = new java.util.concurrent.atomic.AtomicLong();
        for (int i = 0; i < threads; i++) doneAcc.addAndGet(offsets.get(i) - i * chunkSize);
        job.downloadedBytes = doneAcc.get();
        final long startBytes = doneAcc.get();
        final long startNs = System.nanoTime();
        final java.util.concurrent.atomic.AtomicReference<Throwable> failure = new java.util.concurrent.atomic.AtomicReference<>();
        final Set<HttpURLConnection> activeConns = ConcurrentHashMap.newKeySet();
        final Object metaLock = new Object();
        final java.util.concurrent.atomic.AtomicLong lastPersist = new java.util.concurrent.atomic.AtomicLong(0L);

        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (int idx = 0; idx < threads; idx++) {
                final int ti = idx;
                futures.add(pool.submit(() -> {
                    long cur = offsets.get(ti);
                    long end = ends[ti];
                    if (cur > end) return;
                    HttpURLConnection c = null;
                    try (RandomAccessFile raf = new RandomAccessFile(target, "rw")) {
                        c = openHttpsConnection(
                            job.url, 12000, 25000, "bytes=" + cur + "-" + end, fEtag, dnsResolver, connectionOpener);
                        activeConns.add(c);
                        int status = c.getResponseCode();
                        String respEtag = normalizeStrongEtag(c.getHeaderField("ETag"));
                        String respRange = c.getHeaderField("Content-Range");
                        String respType = c.getContentType();
                        if (status != 206 || respEtag.isEmpty() || !respEtag.equals(fEtag)
                                || !isAllowedContentType(respType))
                            throw new IOException("Range chunk rejected HTTP " + status);
                        ContentRange parsedRange = parseContentRange(respRange);
                        long respCl = c.getContentLengthLong();
                        if (parsedRange.total != fTotal || parsedRange.start != cur
                                || parsedRange.end < cur || parsedRange.end > end
                                || (respCl >= 0 && (parsedRange.end - parsedRange.start + 1) != respCl))
                            throw new IOException("Range chunk mismatch: " + respRange);
                        raf.seek(cur);
                        byte[] buf = new byte[131072]; // 128 KB turbo buffer
                        try (InputStream in = c.getInputStream()) {
                            for (int n; (n = in.read(buf)) != -1; ) {
                                check(job);
                                if (failure.get() != null) throw new InterruptedIOException("Sibling worker failed");
                                if (n > (end - cur + 1) || n > (parsedRange.end - cur + 1))
                                    throw new IOException("Range chunk overflow");
                                raf.write(buf, 0, n);
                                cur += n;
                                offsets.set(ti, cur);
                                long acc = doneAcc.addAndGet(n);
                                job.downloadedBytes = acc;
                                long now = System.currentTimeMillis();
                                double secs = Math.max(0.15, (System.nanoTime() - startNs) / 1e9);
                                job.speedBytesPerSec = (long) ((acc - startBytes) / secs);
                                int pct = Math.min(99, (int) (acc * 100L / fTotal));
                                if (pct > job.percent) job.percent = pct;
                                long prev = lastPersist.get();
                                if (now - prev > 700L && lastPersist.compareAndSet(prev, now)) {
                                    synchronized (metaLock) {
                                        saveChunksMeta(chunksFile, fTotal, threads, fEtag, offsets);
                                        write(job);
                                    }
                                }
                            }
                        }
                        if (cur <= end) throw new IOException("Incomplete chunk");
                    } catch (Throwable e) {
                        if (failure.compareAndSet(null, e)) {
                            for (HttpURLConnection conn : activeConns) {
                                if (conn != c) {
                                    try { conn.disconnect(); } catch (Exception ignored) {}
                                }
                            }
                        }
                    } finally {
                        if (c != null) {
                            activeConns.remove(c);
                            c.disconnect();
                        }
                    }
                }));
            }
            for (Future<?> f : futures) {
                try {
                    f.get();
                } catch (Exception e) {
                    failure.compareAndSet(null, e);
                }
            }
        } finally {
            for (HttpURLConnection conn : activeConns) {
                try { conn.disconnect(); } catch (Exception ignored) {}
            }
            pool.shutdownNow();
        }
        synchronized (metaLock) {
            saveChunksMeta(chunksFile, fTotal, threads, fEtag, offsets);
        }
        check(job);
        Throwable err = failure.get();
        if (err != null) {
            if (err instanceof IOException) throw (IOException) err;
            throw new IOException("Download failed", err);
        }
        chunksFile.delete();
        try (RandomAccessFile raf = new RandomAccessFile(target, "rw")) {
            raf.getFD().sync();
        }
    }

    private static void saveChunksMeta(File file, long total, int threads, String etag, java.util.concurrent.atomic.AtomicLongArray offsets) {
        try {
            JSONArray arr = new JSONArray();
            for (int i = 0; i < offsets.length(); i++) arr.put(offsets.get(i));
            JSONObject obj = new JSONObject()
                .put("total", total).put("threads", threads).put("etag", etag).put("offsets", arr);
            AtomicFile af = new AtomicFile(file);
            FileOutputStream fos = af.startWrite();
            try {
                fos.write(obj.toString().getBytes(StandardCharsets.UTF_8));
                af.finishWrite(fos);
            } catch (IOException e) {
                af.failWrite(fos);
            }
        } catch (Exception ignored) {}
    }

    void downloadFile(Job job,File target)throws IOException {
        check(job);
        File validator=new File(job.folder,"validator");
        long start=target.isFile()?target.length():0L;
        String savedTag=validator.isFile()?new String(Files.readAllBytes(validator.toPath()),StandardCharsets.UTF_8):"";
        boolean usingLastModified=false;
        String tag="";
        if(!containsControlChars(savedTag)){
            String trimmedTag=savedTag.trim();
            if(trimmedTag.startsWith(LAST_MODIFIED_PREFIX)){
                String lm=normalizeLastModified(trimmedTag.substring(LAST_MODIFIED_PREFIX.length()));
                if(!lm.isEmpty()){tag=lm;usingLastModified=true;}
            }else{
                tag=normalizeStrongEtag(trimmedTag);
            }
        }
        if(tag.isEmpty())start=0L;
        for(int attempt=0;attempt<2;attempt++){
            HttpURLConnection c=openHttpsConnection(
                job.url,12000,20000,start>0?"bytes="+start+"-":null,start>0?tag:null,dnsResolver,connectionOpener);
            boolean restartFromZero=false;
            try{
                int status=c.getResponseCode();
                if(attempt==0 && start>0L && (status==412 || status==416)){
                    // Stale validator or out-of-bounds offset: clear partial state and restart once from byte 0.
                    start=0L;
                    tag="";
                    usingLastModified=false;
                    validator.delete();
                    new File(job.folder,"chunks.json").delete();
                    try(RandomAccessFile file=new RandomAccessFile(target,"rw")){file.setLength(0);}
                    job.downloadedBytes=0L;
                    job.percent=0;
                    restartFromZero=true;
                }else{
                    if(status!=200 && status!=206)throw new IOException("HTTP "+status);
                    if(!isAllowedContentType(c.getContentType()))
                        throw new IOException("Unexpected video content type");
                    long length=c.getContentLengthLong();
                    long expectedTotal=-1L;
                    if(status==200){
                        if(length>MAX_VIDEO_BYTES || length==0)throw new IOException("Invalid video length");
                        start=0L;
                        new File(job.folder,"chunks.json").delete();
                        try(RandomAccessFile file=new RandomAccessFile(target,"rw")){file.setLength(0);}
                        job.downloadedBytes=0L;
                        job.percent=0;
                        String rawEtag=c.getHeaderField("ETag");
                        String newEtag=normalizeStrongEtag(rawEtag);
                        String newLm=(rawEtag==null || rawEtag.trim().isEmpty())
                            ?normalizeLastModified(c.getHeaderField("Last-Modified")):"";
                        String toSave=!newEtag.isEmpty()?newEtag:(!newLm.isEmpty()?LAST_MODIFIED_PREFIX+newLm:"");
                        Files.write(validator.toPath(),toSave.getBytes(StandardCharsets.UTF_8));
                    }else{
                        if(start==0L)throw new IOException("Unexpected HTTP 206 without Range request");
                        if(tag.isEmpty())throw new IOException("Missing resume validator for HTTP 206");
                        if(usingLastModified){
                            String rawRespEtag=c.getHeaderField("ETag");
                            if(rawRespEtag!=null && !rawRespEtag.trim().isEmpty() && normalizeStrongEtag(rawRespEtag).isEmpty())
                                throw new IOException("Weak or invalid ETag on HTTP 206");
                            String respLm=normalizeLastModified(c.getHeaderField("Last-Modified"));
                            if(respLm.isEmpty() || !tag.equals(respLm))throw new IOException("Resume Last-Modified mismatch");
                        }else{
                            String respEtag=normalizeStrongEtag(c.getHeaderField("ETag"));
                            if(respEtag.isEmpty() || !tag.equals(respEtag))throw new IOException("Resume ETag mismatch");
                        }
                        ContentRange parsed=parseContentRange(c.getHeaderField("Content-Range"));
                        if(parsed.total<0 || parsed.total>MAX_VIDEO_BYTES
                            || parsed.start!=start || parsed.end!=parsed.total-1
                            || (length>=0 && (parsed.total-start)!=length))
                            throw new IOException("Incomplete or mismatched range");
                        expectedTotal=parsed.total;
                    }
                    long end=length<0?(status==206?expectedTotal:-1L):start+length,done=start;
                    job.totalBytes = end;
                    long startBytes = start;
                    long startNs = System.nanoTime();
                    try(InputStream in=c.getInputStream();RandomAccessFile file=new RandomAccessFile(target,"rw")){
                        file.seek(start);
                        byte[] buf=new byte[131072];
                        try{
                            for(int n;(n=in.read(buf))!=-1;){
                                check(job);
                                if(n>MAX_VIDEO_BYTES-done)throw new IOException("Video too large");
                                if(end>=0 && n>end-done)throw new IOException("Response exceeded expected length");
                                file.write(buf,0,n);
                                done+=n;
                                job.downloadedBytes = done;
                                double secs = Math.max(0.15, (System.nanoTime() - startNs) / 1e9);
                                job.speedBytesPerSec = (long) ((done - startBytes) / secs);
                                progressLong(job,done,end);
                            }
                            file.getFD().sync();
                        }catch(InterruptedIOException paused){
                            try{file.getFD().sync();}catch(IOException ignored){}
                            throw paused;
                        }
                    }
                    if(done==0 || (end>=0 && done!=end))throw new IOException("Incomplete file");
                }
            }finally{c.disconnect();}
            if(!restartFromZero)return;
        }
        throw new IOException("Download restart failed");
    }
}


