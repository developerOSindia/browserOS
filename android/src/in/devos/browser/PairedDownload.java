package in.devos.browser;
import android.media.*;
import java.io.*;
import java.net.URI;
import java.nio.ByteBuffer;

final class PairedDownload {
    static void save(File cache,File output,URI video,URI audio,Hls.Source source,
                     Transfer gate,Hls.Progress progress)throws IOException {
        File v=File.createTempFile("video-",".ts",cache),a=null;
        try {
            a=File.createTempFile("audio-",".aac",cache);
            try(OutputStream out=new FileOutputStream(v)){
                Hls.save(video,source,gate.guard(out),(n,total)->progress.update(n*45/total,100),false);
            }
            try(OutputStream out=new FileOutputStream(a)){
                Hls.save(audio,source,gate.guard(out),(n,total)->progress.update(45+n*45/total,100),false);
            }
            {
                MediaExtractor vx=new MediaExtractor(),ax=new MediaExtractor();
                MediaMuxer mux=null;
                try {
                    vx.setDataSource(v.getPath());
                    ax.setDataSource(a.getPath());
                    mux=new MediaMuxer(output.getPath(),MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
                    int vi=track(vx,"video/"),ai=track(ax,"audio/mp4a-latm");
                    int vt=mux.addTrack(vx.getTrackFormat(vi)),at=mux.addTrack(ax.getTrackFormat(ai));
                    vx.selectTrack(vi);ax.selectTrack(ai);
                    mux.start();
                    copy(vx,mux,vt,gate);
                    copy(ax,mux,at,gate);
                    mux.stop();
                    progress.update(100,100);
                }finally{
                    vx.release();ax.release();
                    if(mux!=null)mux.release();
                }
            }
        }finally{
            v.delete();
            if(a!=null)a.delete();
        }
    }
    static int track(MediaExtractor x,String prefix)throws IOException {
        for(int i=0;i<x.getTrackCount();i++){
            String mime=x.getTrackFormat(i).getString(MediaFormat.KEY_MIME);
            if(mime!=null && mime.startsWith(prefix))return i;
        }
        throw new IOException();
    }
    static void copy(MediaExtractor x,MediaMuxer mux,int track,Transfer gate)throws IOException {
        ByteBuffer data=ByteBuffer.allocateDirect(8*1024*1024);
        MediaCodec.BufferInfo info=new MediaCodec.BufferInfo();
        long start=x.getSampleTime();
        if(start<0)throw new IOException();
        while(x.getSampleTime()>=0){
            gate.check();
            data.clear();
            int size=x.readSampleData(data,0);
            if(size<0)break;
            info.set(0,size,Math.max(0,x.getSampleTime()-start),(x.getSampleFlags()&MediaExtractor.SAMPLE_FLAG_SYNC)!=0?MediaCodec.BUFFER_FLAG_KEY_FRAME:0);
            mux.writeSampleData(track,data,info);
            if(!x.advance())break;
        }
    }
}

