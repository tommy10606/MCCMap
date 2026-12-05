package org.dynmap.utils;
import static org.junit.jupiter.api.Assertions.*;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
class WebpCodecTest {
    @Test void bundledCodecRoundTripsExactPixelsIncludingTransparencyWithoutExternalTools() throws Exception {
        assertTrue(WebpCodec.available());
        var image=new BufferedImage(128,128,BufferedImage.TYPE_INT_ARGB);
        for(int y=0;y<128;y++)for(int x=0;x<128;x++)image.setRGB(x,y,(x%3==0?0:x%3==1?0x7f000000:0xff000000)|((x*199+y*73)&0xffffff));
        var png=new ByteArrayOutputStream();ImageIO.write(image,"png",png);
        var webp=WebpCodec.lossless(png.toByteArray());var decoded=WebpCodec.decode(webp,null);
        assertEquals(128,decoded.getWidth());assertEquals(128,decoded.getHeight());
        for(int y=0;y<128;y++)for(int x=0;x<128;x++)assertEquals(image.getRGB(x,y),decoded.getRGB(x,y));
        assertThrows(java.io.IOException.class,()->WebpCodec.decode(new byte[]{1,2,3},null));
    }
}
