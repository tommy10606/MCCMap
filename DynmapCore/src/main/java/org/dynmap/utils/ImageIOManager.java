// Modified for MCCMap: Paper-only support and a read-only website (2026).
package org.dynmap.utils;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Iterator;
import java.awt.image.BufferedImage;
import java.awt.image.DirectColorModel;
import java.awt.image.WritableRaster;
import java.io.IOException;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;

import org.dynmap.Log;
import org.dynmap.MapType.ImageEncoding;
import org.dynmap.MapType.ImageFormat;
import org.dynmap.storage.MapStorageTile;

import java.nio.file.Files;

import org.dynmap.DynmapCore;

/**
 * Implements soft-locks for prevent concurrency issues with file updates
 */
public class ImageIOManager {
    public static String preUpdateCommand = null;
    public static String postUpdateCommand = null;
    private static Object imageioLock = new Object();
    public static DynmapCore core;	// Injected during enableCore

    private static final java.util.concurrent.atomic.AtomicLong webpErrorAt=new java.util.concurrent.atomic.AtomicLong();

    private static ImageFormat validateFormat(ImageFormat fmt) throws IOException {
        if(fmt.getEncoding()==ImageEncoding.WEBP&&!WebpCodec.available())throw new IOException("Bundled WebP codec unavailable");
        if(fmt.getEncoding()==ImageEncoding.WEBP&&core!=null&&core.configuration!=null&&core.configuration.getString("tile-storage-format","configured").equals("webp-lossless"))return ImageFormat.FORMAT_WEBPL;
        return fmt;
    }
    private static void doWEBPEncode(BufferedImage img, ImageFormat fmt, OutputStream out) throws IOException {
        out.write(WebpCodec.encode(img,fmt.getID().endsWith("-l"),fmt.getQuality()));
    }

    private static BufferedImage doWEBPDecode(BufferInputStream buf) throws IOException {
        return WebpCodec.decode(java.util.Arrays.copyOf(buf.buffer(),buf.length()),null);
    }

    public static BufferOutputStream imageIOEncode(BufferedImage img, ImageFormat fmt) {
        if(isRequiredJDKVersion(17,-1,-1)){
            return imageIOEncodeUnsafe(img, fmt); //we can skip Thread safety for more performance
        }
        synchronized(imageioLock) {
            return imageIOEncodeUnsafe(img, fmt);
        }
    }
    private static BufferOutputStream imageIOEncodeUnsafe(BufferedImage img, ImageFormat fmt) {
        BufferOutputStream bos = new BufferOutputStream();
        try {
            ImageIO.setUseCache(false); /* Don't use file cache - too small to be worth it */

            fmt = validateFormat(fmt);

            if(fmt.getEncoding() == ImageEncoding.JPG) {
                WritableRaster raster = img.getRaster();
                WritableRaster newRaster = raster.createWritableChild(0, 0, img.getWidth(),
                        img.getHeight(), 0, 0, new int[] {0, 1, 2});
                DirectColorModel cm = (DirectColorModel)img.getColorModel();
                DirectColorModel newCM = new DirectColorModel(cm.getPixelSize(),
                        cm.getRedMask(), cm.getGreenMask(), cm.getBlueMask());
                // now create the new buffer that is used ot write the image:
                BufferedImage rgbBuffer = new BufferedImage(newCM, newRaster, false, null);

                // Find a jpeg writer
                ImageWriter writer = null;
                Iterator<ImageWriter> iter = ImageIO.getImageWritersByFormatName("jpg");
                if (iter.hasNext()) {
                    writer = iter.next();
                }
                if(writer == null) {
                    Log.severe("No JPEG ENCODER - Java VM does not support JPEG encoding");
                    return null;
                }
                ImageWriteParam iwp = writer.getDefaultWriteParam();
                iwp.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
                iwp.setCompressionQuality(fmt.getQuality());

                ImageOutputStream ios;
                ios = ImageIO.createImageOutputStream(bos);
                writer.setOutput(ios);

                writer.write(null, new IIOImage(rgbBuffer, null, null), iwp);
                writer.dispose();

                rgbBuffer.flush();
            }
            else if (fmt.getEncoding() == ImageEncoding.WEBP) {
                doWEBPEncode(img, fmt, bos);
            }
            else {
                ImageIO.write(img, fmt.getFileExt(), bos); /* Write to byte array stream - prevent bogus I/O errors */
            }
        } catch (IOException iox) {
            if(fmt.getEncoding()==ImageEncoding.WEBP) {
                long now=System.nanoTime(),last=webpErrorAt.get();
                if(!(iox instanceof WebpCodec.BusyException)&&(last==0||now-last>java.util.concurrent.TimeUnit.MINUTES.toNanos(1))&&webpErrorAt.compareAndSet(last,now))
                    Log.warning("WebP image operation failed; existing tile data retained");
            }else Log.info("Error encoding image - " + iox.getMessage());
            return null;
        }
        return bos;
    }

    public static BufferedImage imageIODecode(MapStorageTile.TileRead tr) throws IOException {
        if(isRequiredJDKVersion(17,-1,-1)){
            return imageIODecodeUnsafe(tr); //we can skip Thread safety for more performance
        }
        synchronized(imageioLock) {
            return imageIODecodeUnsafe(tr);
        }
    }

    private static BufferedImage imageIODecodeUnsafe(MapStorageTile.TileRead tr) throws IOException {
        ImageIO.setUseCache(false); /* Don't use file cache - too small to be worth it */
        if (tr.format == ImageEncoding.WEBP) {
            return doWEBPDecode(tr.image);
        }
        return ImageIO.read(tr.image);
    }

    /**
     * Checks if the current JDK is running at least a specific version
     * targetMinor and targetBuild can be set to -1, if the java.version only provides a Major release this will then only check for the major release
     * @param targetMajor the required minimum major version
     * @param targetMinor the required minimum minor version
     * @param targetBuild the required minimum build version
     * @return true if the current JDK version is the required minimum version
     */
    private static boolean isRequiredJDKVersion(int targetMajor, int targetMinor, int targetBuild){
        String javaVersion = System.getProperty("java.version");
        String[] versionParts = javaVersion.split("\\.");
        if(versionParts.length < 3){
            if(versionParts.length == 1
                    && targetMinor == -1
                    && targetBuild == -1
                    && parseInt(versionParts[0], -1) >= targetMajor){
                return true;//we only have a major version and thats ok
            }
            return false; //can not evaluate
        }
        int major = parseInt(versionParts[0], -1);
        int minor = parseInt(versionParts[1], -1);
        int build = parseInt(versionParts[2], -1);
        if(major != -1 && major >= targetMajor &&
                minor != -1 && minor >= targetMinor &&
                build != -1 && build >= targetBuild
        ){
            return true;
        }
        return false;
    }

    /**
     * Parses a string to int, with a dynamic fallback value if not parsable
     * @param input the String to parse
     * @param fallback the Fallback value to use
     * @return the parsed integer or the fallback value if unparsable
     */
    private static int parseInt(String input, int fallback){
        int output = fallback;
        try{
            output = Integer.parseInt(input);
        } catch (NumberFormatException e) {}
        return output;
    }
}
