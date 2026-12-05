package org.dynmap.utils;

import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import javax.imageio.ImageIO;

/** Bundled, bounded lossless codec; providers are private to the plugin, not globally registered. */
public final class WebpCodec {
    public static final int MAX_BYTES=32*1024*1024;
    private static final Semaphore decoders=new Semaphore(2);
    private static final Semaphore encoders=new Semaphore(2,true);
    public static final class BusyException extends IOException {public BusyException(){super("WebP codec busy");}}
    private static volatile Boolean usable;
    private WebpCodec() {}
    public static BufferedImage png(byte[] bytes)throws IOException {
        if(bytes.length>MAX_BYTES)throw new IOException("Image byte limit");
        try(var input=ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
            var readers=ImageIO.getImageReaders(input);if(!readers.hasNext())throw new IOException("Invalid image");
            var reader=readers.next();try {
                reader.setInput(input,true,true);
                if(!(reader.getFormatName().equalsIgnoreCase("PNG")||reader.getFormatName().equalsIgnoreCase("JPEG")||reader.getFormatName().equalsIgnoreCase("JPG")) || reader.getWidth(0)<1 || reader.getHeight(0)<1
                    ||reader.getWidth(0)>2048||reader.getHeight(0)>2048)throw new IOException("Image dimensions/format");
                return reader.read(0);
            }finally{reader.dispose();}
        }
    }
    public static boolean available() {
        Boolean ready=usable;if(ready!=null)return ready;
        synchronized(WebpCodec.class) {
            if(usable!=null)return usable;
            try {
                var probe=new BufferedImage(2,2,BufferedImage.TYPE_INT_ARGB);
                probe.setRGB(0,0,0x12345678);var decoded=decode(encode(probe),null);
                usable=decoded.getRGB(0,0)==probe.getRGB(0,0);decoded.flush();probe.flush();
            }catch(IOException|RuntimeException|LinkageError unavailable){usable=false;}
            return usable;
        }
    }
    private static byte[] encode(BufferedImage image)throws IOException {return encode(image,true,75,true);}
    public static byte[] encode(BufferedImage image, boolean lossless,float quality)throws IOException {return encode(image,lossless,quality,false);}
    private static byte[] encode(BufferedImage image, boolean lossless,float quality,boolean wait)throws IOException {
        try{if(!(encoders.tryAcquire(wait?15:1,TimeUnit.SECONDS)))throw new BusyException();}
        catch(InterruptedException stopped){Thread.currentThread().interrupt();throw new java.io.InterruptedIOException();}
        try{
        var writer=new com.luciad.imageio.webp.WebPImageWriterSpi().createWriterInstance();
        try(var bytes=new ByteArrayOutputStream();var output=new javax.imageio.stream.MemoryCacheImageOutputStream(bytes)) {
            var params=(com.luciad.imageio.webp.WebPWriteParam)writer.getDefaultWriteParam();
            params.setCompressionType(lossless?com.luciad.imageio.webp.CompressionType.Lossless:com.luciad.imageio.webp.CompressionType.Lossy);
            params.setCompressionQuality(Math.max(0,Math.min(1,quality/100)));
            params.setNearLossless(100);params.setExact(true);params.setMethod(2);params.setThreadLevel(0);
            writer.setOutput(output);writer.write(null,new javax.imageio.IIOImage(image,null,null),params);output.flush();
            if(bytes.size()>MAX_BYTES)throw new IOException("WebP output limit");return bytes.toByteArray();
        }finally{writer.dispose();}
        }finally{encoders.release();}
    }
    public static BufferedImage decode(byte[] webp,String ignored)throws IOException {
        if(webp.length>MAX_BYTES)throw new IOException("WebP byte limit");
        try{if(!decoders.tryAcquire(1,TimeUnit.SECONDS))throw new BusyException();}
        catch(InterruptedException stopped){Thread.currentThread().interrupt();throw new java.io.InterruptedIOException();}
        try(var input=new javax.imageio.stream.MemoryCacheImageInputStream(new ByteArrayInputStream(webp))) {
            var reader=new com.luciad.imageio.webp.WebPImageReaderSpi().createReaderInstance();
            try {
                reader.setInput(input,true,true);int width=reader.getWidth(0),height=reader.getHeight(0);
                if(width<1||height<1||width>2048||height>2048)throw new IOException("WebP dimension limit");
                return reader.read(0);
            }finally{reader.dispose();}
        }catch(RuntimeException|LinkageError invalid){throw new IOException("Bundled WebP decoder unavailable or invalid image",invalid);}
        finally{decoders.release();}
    }
    public static byte[] lossless(byte[] png)throws IOException {
        BufferedImage source=png(png),decoded=null;
        try {
            byte[] result=encode(source);decoded=decode(result,null);
            if(source.getWidth()!=decoded.getWidth()||source.getHeight()!=decoded.getHeight())throw new IOException("WebP dimensions changed");
            for(int y=0;y<source.getHeight();y++) {
                if(Thread.currentThread().isInterrupted())throw new java.io.InterruptedIOException();
                for(int x=0;x<source.getWidth();x++)if(source.getRGB(x,y)!=decoded.getRGB(x,y))throw new IOException("WebP pixels changed");
            }
            return result;
        }catch(RuntimeException|LinkageError failure){throw new IOException("Bundled WebP encoding failed",failure);}
        finally{source.flush();if(decoded!=null)decoded.flush();}
    }
}
