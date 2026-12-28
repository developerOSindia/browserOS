package in.devos.browser;

import android.content.Context;
import android.net.Uri;
import android.util.AtomicFile;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;

public final class DownloadLibrary {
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

    DownloadLibrary(Context context){
        base=new File(context.getFilesDir(),"video-library");
        base.mkdirs();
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
        File folder=new File(base,UUID.randomUUID().toString());
        if(!folder.mkdir())throw new IOException("Cannot create job directory");
        String safe=fileName.replaceAll("[^A-Za-z0-9._-]","_");
        if(safe.length()>100)safe=safe.substring(0,100);
        if(safe.isEmpty() || safe.startsWith(".") || Arrays.asList("job.json","chunks.json","working.part","deleted","validator","segments","mux").contains(safe))safe="video-"+safe+".mp4";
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
        String currentUrl = rawUrl;
        for (int hops = 0; hops < 4; hops++) {
            URL u = new URL(currentUrl);
            if (!"https".equalsIgnoreCase(u.getProtocol()) || u.getHost() == null || u.getUserInfo() != null)
                throw new IOException("HTTPS required");
            if (in.devos.browser.privacy.PrivacyEngine.isPrivateOrLocalHost(u.getHost()))
                throw new IOException("Blocked private host");
            for (InetAddress addr : InetAddress.getAllByName(u.getHost())) {
                if (addr.isAnyLocalAddress() || addr.isLoopbackAddress() || addr.isLinkLocalAddress()
                        || addr.isSiteLocalAddress() || addr.isMulticastAddress()) {
                    throw new IOException("Blocked private IP redirect");
                }
            }
            HttpURLConnection c = (HttpURLConnection) u.openConnection(Proxy.NO_PROXY);
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(connectMs);
            c.setReadTimeout(readMs);
            c.setRequestProperty("Accept-Encoding", "identity");
            if (range != null) c.setRequestProperty("Range", range);
            if (ifRange != null && !ifRange.isEmpty()) c.setRequestProperty("If-Range", ifRange);
            int code = c.getResponseCode();
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                String loc = c.getHeaderField("Location");
                c.disconnect();
                if (loc == null || loc.isEmpty()) throw new IOException("Empty redirect");
                currentUrl = URI.create(currentUrl).resolve(loc).toString();
                continue;
            }
            return c;
        }
        throw new IOException("Too many redirects");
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
        HttpURLConnection probe = null;
        try {
            probe = openHttpsConnection(job.url, 10000, 12000, "bytes=0-0", null);
            int code = probe.getResponseCode();
            String type = probe.getContentType();
            if (type == null || !(type.startsWith("video/") || type.startsWith("application/octet-stream")))
                throw new IOException("Unexpected video content type");
            String etag = probe.getHeaderField("ETag");
            if (etag != null && !etag.trim().isEmpty() && !etag.startsWith("W/")) strongEtag = etag.trim();
            String cr = probe.getHeaderField("Content-Range");
            if (code == 206 && !strongEtag.isEmpty() && cr != null && cr.contains("/")) {
                String totStr = cr.substring(cr.lastIndexOf('/') + 1).trim();
                if (!totStr.equals("*")) {
                    totalLen = Long.parseLong(totStr);
                    supportsRanges = totalLen >= 1024L * 1024L && totalLen <= 2147483648L;
                }
            }
        } catch (Exception ignored) {
            supportsRanges = false;
        } finally {
            if (probe != null) probe.disconnect();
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
                        c = openHttpsConnection(job.url, 12000, 25000, "bytes=" + cur + "-" + end, fEtag);
                        activeConns.add(c);
                        int status = c.getResponseCode();
                        String respEtag = c.getHeaderField("ETag");
                        String respRange = c.getHeaderField("Content-Range");
                        String respType = c.getContentType();
                        if (status != 206 || respEtag == null || !respEtag.trim().equals(fEtag)
                                || respRange == null || !respRange.startsWith("bytes " + cur + "-")
                                || !respRange.endsWith("/" + fTotal)
                                || respType == null || !(respType.startsWith("video/") || respType.startsWith("application/octet-stream")))
                            throw new IOException("Range chunk rejected HTTP " + status);
                        raf.seek(cur);
                        byte[] buf = new byte[131072]; // 128 KB turbo buffer
                        try (InputStream in = c.getInputStream()) {
                            for (int n; (n = in.read(buf)) != -1; ) {
                                check(job);
                                if (failure.get() != null) throw new InterruptedIOException("Sibling worker failed");
                                if (cur + n > end + 1) throw new IOException("Range chunk overflow");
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
        long start=target.length();
        String tag=validator.exists()?new String(Files.readAllBytes(validator.toPath()),StandardCharsets.UTF_8).trim():"";
        if(tag.isEmpty() || tag.startsWith("W/"))start=0;
        HttpURLConnection c=openHttpsConnection(job.url,12000,20000,start>0?"bytes="+start+"-":null,start>0?tag:null);
        try{
            int status=c.getResponseCode();
            if(status!=200 && status!=206)throw new IOException("HTTP "+status);
            String type=c.getContentType();
            if(type==null || !(type.startsWith("video/") || type.startsWith("application/octet-stream")))
                throw new IOException("Unexpected video content type");
            if(status==200){
                start=0;
                try(RandomAccessFile file=new RandomAccessFile(target,"rw")){file.setLength(0);}
                String etag=c.getHeaderField("ETag");
                Files.write(validator.toPath(),(etag!=null && !etag.startsWith("W/")?etag.trim():"").getBytes(StandardCharsets.UTF_8));
            }else{
                String range=c.getHeaderField("Content-Range");
                String respEtag=c.getHeaderField("ETag");
                if(tag.isEmpty()||respEtag==null||!tag.equals(respEtag.trim())||range==null||!range.startsWith("bytes "+start+"-"))throw new IOException();
                String end=range.substring(range.indexOf('-')+1);
                String[] bounds=end.split("/");
                long cl=c.getContentLengthLong();
                if(bounds.length!=2 || Long.parseLong(bounds[0])+1!=Long.parseLong(bounds[1]) ||
                    (cl>=0 && Long.parseLong(bounds[1])-start!=cl))throw new IOException("Incomplete range");
            }
            long length=c.getContentLengthLong();
            long end=length<0?-1:start+length,done=start;
            job.totalBytes = end;
            long startBytes = start;
            long startNs = System.nanoTime();
            try(InputStream in=c.getInputStream();RandomAccessFile file=new RandomAccessFile(target,"rw")){
                file.seek(start);
                byte[] buf=new byte[131072];
                for(int n;(n=in.read(buf))!=-1;){
                    check(job);
                    if(done+n>2147483648L)throw new IOException("Video too large");
                    file.write(buf,0,n);
                    done+=n;
                    job.downloadedBytes = done;
                    double secs = Math.max(0.15, (System.nanoTime() - startNs) / 1e9);
                    job.speedBytesPerSec = (long) ((done - startBytes) / secs);
                    progressLong(job,done,end);
                }
                file.getFD().sync();
            }
            if(done==0 || (end>=0 && done!=end))throw new IOException("Incomplete file");
        }finally{c.disconnect();}
    }
}


