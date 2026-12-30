package org.dynmap.web.https;

/** Run with only the finished plugin JAR and this class, plus the SLF4J API normally provided by Paper. */
public final class BundledAcmeSmoke {
    public static void main(String[] args)throws Exception {
        String prefix="org.mccmap.internal.acme4j.";
        Class.forName(prefix+"challenge.Dns01Challenge").getMethod("getDigest");
        Class.forName("org.dynmap.web.https.CloudflareDns");
        var sessionClass=Class.forName(prefix+"Session");
        Object session=sessionClass.getConstructor(String.class).newInstance("https://acme-staging-v02.api.letsencrypt.org/directory");
        if(sessionClass.getMethod("provider").invoke(session)==null)throw new AssertionError("Missing relocated ACME provider");
        var generator=java.security.KeyPairGenerator.getInstance("RSA");generator.initialize(2048);
        var csrClass=Class.forName(prefix+"util.CSRBuilder");var csr=csrClass.getConstructor().newInstance();csrClass.getMethod("addDomain",String.class).invoke(csr,"map.example.com");csrClass.getMethod("sign",java.security.KeyPair.class).invoke(csr,generator.generateKeyPair());
        if(((byte[])csrClass.getMethod("getEncoded").invoke(csr)).length<256)throw new AssertionError("Invalid bundled certificate request");
        var jwsClass=Class.forName("org.mccmap.internal.jose4j.jws.JsonWebSignature");var jws=jwsClass.getConstructor().newInstance();jwsClass.getMethod("setPayload",String.class).invoke(jws,"bundled ACME signature test");jwsClass.getMethod("setKey",java.security.Key.class).invoke(jws,generator.generateKeyPair().getPrivate());jwsClass.getMethod("setAlgorithmHeaderValue",String.class).invoke(jws,"RS256");if(((String)jwsClass.getMethod("getCompactSerialization").invoke(jws)).split("\\.").length!=3)throw new AssertionError("Invalid bundled signature");
        if(!org.dynmap.utils.WebpCodec.available())throw new AssertionError("Bundled WebP native codec unavailable");
        var pixels=new java.awt.image.BufferedImage(128,128,java.awt.image.BufferedImage.TYPE_INT_ARGB);
        pixels.setRGB(31,79,0x7f123456);var png=new java.io.ByteArrayOutputStream();javax.imageio.ImageIO.write(pixels,"png",png);
        var compressed=org.dynmap.utils.WebpCodec.lossless(png.toByteArray());
        var decoded=org.dynmap.utils.WebpCodec.decode(compressed,null);
        if(decoded.getRGB(31,79)!=0x7f123456||decoded.getRGB(0,0)!=0)throw new AssertionError("Bundled WebP pixels changed");
        System.out.println("Bundled ACME provider, CSR, JWS signing and lossless WebP round trip passed");
    }
}
