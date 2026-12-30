package in.devos.browser;
import java.io.*;

class Transfer {
    private boolean paused;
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
}
