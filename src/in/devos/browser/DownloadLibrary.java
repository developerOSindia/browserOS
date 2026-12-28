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

final class DownloadLibrary {
    private static DownloadLibrary instance;
    static synchronized DownloadLibrary get(Context context){
        if(instance==null)instance=new DownloadLibrary(context.getApplicationContext());
        return instance;
    }

    static final class Job {
        final File folder;
        final String url,name,audio;
        final boolean hls;
        volatile boolean paused=true, running, failed, cancel;
        volatile int percent;
        volatile String displayName, collection="";
        Job(File folder,String url,String name,String audio,boolean hls){
            this.folder=folder;this.url=url;this.name=name;this.audio=audio;this.hls=hls;this.displayName=name;
        }
        File file(){return new File(folder,name);}
        boolean complete(){return file().isFile();}
        boolean visible(){return !cancel;}
    }

    final File base;
    final ExecutorService workers=Executors.newFixedThreadPool(2);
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

    synchronized List<Job> list(){return new ArrayList<>(jobs);}

    synchronized Job add(String url,boolean hls,String fileName,URI audio)throws IOException {
        File folder=new File(base,UUID.randomUUID().toString());
        if(!folder.mkdir())throw new IOException("Cannot create job directory");
        String safe=fileName.replaceAll("[^A-Za-z0-9._-]","_");
        if(safe.length()>100)safe=safe.substring(0,100);
        if(safe.isEmpty() || safe.startsWith(".") || Arrays.asList("job.json","working.part","deleted","validator","segments","mux").contains(safe))safe="video-"+safe+".mp4";
        Job job=new Job(folder,url,safe,audio==null?"":audio.toString(),hls);
        try{write(job);}
        catch(IOException error){erase(folder);throw error;}
        jobs.add(0,job);
        resume(job);
        return job;
    }

    static void write(Job job)throws IOException {
        JSONObject meta=new JSONObject();
        try{
            meta.put("name",job.name).put("url",job.url).put("audio",job.audio)
                .put("hls",job.hls).put("progress",job.percent)
                .put("displayName",job.displayName).put("collection",job.collection);
        }catch(JSONException e){throw new IOException(e);}
        AtomicFile atom=new AtomicFile(new File(job.folder,"job.json"));
        FileOutputStream stream=atom.startWrite();
        try{
            stream.write(meta.toString().getBytes(StandardCharsets.UTF_8));
            atom.finishWrite(stream);
        }catch(IOException error){atom.failWrite(stream);throw error;}
    }

    synchronized void organize(Job job,String title,String collection)throws IOException {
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

    synchronized void resume(Job job){
        if(job.cancel || job.complete())return;
        job.failed=false;
        job.paused=false;
        if(job.running)return;
        job.running=true;
        workers.execute(()->work(job));
    }

    synchronized void pause(Job job){job.paused=true;}

    synchronized void delete(Job job)throws IOException {
        if(!new File(job.folder,"deleted").createNewFile())throw new IOException();
        job.cancel=true;
        jobs.remove(job);
        if(!job.running)erase(job.folder);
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
            }else downloadFile(job,part);
            synchronized(this){
                check(job);
                if(!part.renameTo(job.file()))throw new IOException("Cannot publish video");
                job.percent=100;
                erase(segments);
            }
        }catch(InterruptedIOException paused){
            if(!job.paused && !job.cancel)job.failed=true;
        }catch(Exception error){
            if(!job.cancel && !job.paused)job.failed=true;
            android.util.Log.w("browserOSDownloads","Transfer stopped",error);
        }finally{
            synchronized(this){
                job.running=false;
                if(job.cancel)erase(job.folder);
                else if(job.hls)part.delete();
                if(!job.paused && !job.failed && !job.cancel && !job.complete())resume(job);
            }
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

    InputStream openCached(Job job,File directory,URI uri)throws IOException {
        check(job);
        File cached=cacheFile(directory,uri);
        if(cached.isFile())return new FileInputStream(cached);
        File temp=new File(directory,cached.getName()+".part");
        try{
            try(InputStream in=Hls.HTTPS.open(uri);FileOutputStream out=new FileOutputStream(temp)){
                byte[] block=new byte[65536];
                long count=0;
                for(int n;(n=in.read(block))!=-1;){
                    if((count+=n)>32L*1024*1024)throw new IOException("Segment too large");
                    out.write(block,0,n);
                }
                out.getFD().sync();
            }
            if(!temp.renameTo(cached))throw new IOException("Cannot checkpoint segment");
            return new FileInputStream(cached);
        }finally{temp.delete();}
    }

    File cacheFile(File directory,URI uri){
        String key=UUID.nameUUIDFromBytes(uri.toString().getBytes(StandardCharsets.UTF_8)).toString();
        return new File(directory,key);
    }

    void downloadFile(Job job,File target)throws IOException {
        check(job);
        File validator=new File(job.folder,"validator");
        long start=target.length();
        String tag=validator.exists()?new String(Files.readAllBytes(validator.toPath()),StandardCharsets.UTF_8):"";
        if(tag.isEmpty())start=0;
        HttpURLConnection c=(HttpURLConnection)new URL(job.url).openConnection();
        c.setConnectTimeout(12000);
        c.setReadTimeout(20000);
        c.setRequestProperty("Accept-Encoding","identity");
        if(start>0){
            c.setRequestProperty("Range","bytes="+start+"-");
            c.setRequestProperty("If-Range",tag);
        }
        try{
            int status=c.getResponseCode();
            if(!"https".equals(c.getURL().getProtocol()) || (status!=200 && status!=206))throw new IOException();
            String type=c.getContentType();
            if(type==null || !(type.startsWith("video/") || type.startsWith("application/octet-stream")))
                throw new IOException("Unexpected video content type");
            if(status==200){
                start=0;
                try(RandomAccessFile file=new RandomAccessFile(target,"rw")){file.setLength(0);}
                String etag=c.getHeaderField("ETag");
                Files.write(validator.toPath(),(etag!=null && !etag.startsWith("W/")?etag:"").getBytes(StandardCharsets.UTF_8));
            }else{
                String range=c.getHeaderField("Content-Range");
                if(!tag.equals(c.getHeaderField("ETag"))||range==null||!range.startsWith("bytes "+start+"-"))throw new IOException();
                String end=range.substring(range.indexOf('-')+1);
                String[] bounds=end.split("/");
                if(bounds.length!=2 || Long.parseLong(bounds[0])+1!=Long.parseLong(bounds[1]) ||
                    Long.parseLong(bounds[1])-start!=c.getContentLengthLong())throw new IOException("Incomplete range");
            }
            long length=c.getContentLengthLong();
            long end=length<0?-1:start+length,done=start;
            try(InputStream in=c.getInputStream();RandomAccessFile file=new RandomAccessFile(target,"rw")){
                file.seek(start);
                byte[] buf=new byte[65536];
                for(int n;(n=in.read(buf))!=-1;){
                    check(job);
                    if(done+n>2147483648L)throw new IOException("Video too large");
                    file.write(buf,0,n);
                    done+=n;
                    progress(job,(int)done,(int)end);
                }
                file.getFD().sync();
            }
            if(done==0 || (end>=0 && done!=end))throw new IOException("Incomplete file");
        }finally{c.disconnect();}
    }
}


