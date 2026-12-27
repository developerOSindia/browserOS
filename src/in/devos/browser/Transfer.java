package in.devos.browser;
import java.io.*;
import java.net.*;

class Transfer {
    private boolean paused;
    synchronized boolean toggle(){paused=!paused;notifyAll();return paused;}
    synchronized void check() throws IOException {
        try {while(paused) wait();}
        catch(InterruptedException e){throw new InterruptedIOException();}
        if(Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
    }
    OutputStream guard(OutputStream out){
        return new FilterOutputStream(out){
            public void write(byte[] data,int start,int n)throws IOException {
                check();
                out.write(data,start,n);
            }
        };
    }
    void direct(URI uri,OutputStream out,Hls.Progress progress)throws IOException {
        HttpURLConnection c=(HttpURLConnection)uri.toURL().openConnection();
        c.setConnectTimeout(12000);
        c.setReadTimeout(30000);
        c.setUseCaches(false);
        c.setRequestProperty("Accept-Encoding","identity");
        try {
            if(c.getResponseCode()!=200 || !"https".equals(c.getURL().getProtocol()))throw new IOException();
            String type=c.getContentType();
            if(type==null || !(type.startsWith("video/") || type.startsWith("application/octet-stream")))throw new IOException();
            long length=c.getContentLengthLong(),done=0;
            int last=-1;
            byte[] buf=new byte[65536];
            try(InputStream in=c.getInputStream()){
                for(int n;(n=in.read(buf))!=-1;){
                    check();
                    out.write(buf,0,n);
                    done+=n;
                    int pct=length>0?(int)(done*100/length):0;
                    if(pct!=last){progress.update(pct,100);last=pct;}
                }
            }
            if(done==0 || (length>=0 && done!=length)) throw new IOException();
        } finally {c.disconnect();}
    }
}
