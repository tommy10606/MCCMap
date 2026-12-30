package org.dynmap.web.https;

import java.io.IOException;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import org.dynmap.ConfigurationNode;
import org.json.simple.JSONValue;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CloudflareDnsTest {
    @TempDir Path temp;
    static final String ZONE="a".repeat(32), TOKEN="t".repeat(40), DIGEST="D".repeat(43);
    static final String NAME="_acme-challenge.mc.example.com";
    static final String API="https://api.cloudflare.com/client/v4/zones/"+ZONE+"/dns_records";
    private HttpsSettings settings;
    private TlsStore store;
    private Path file;

    private HttpsSettings read(String method, String zone, String filename) {
        var node=new ConfigurationNode();
        node.put("https",Map.of("enabled",true,"domain","mc.example.com","letsencrypt",
                Map.of("agree-to-terms",true,"validation-method",method,"challenge-port",8123,
                       "cloudflare",Map.of("zone-id",zone,"api-token-file",filename))));
        return HttpsSettings.read(node,8123);
    }

    @BeforeEach void init() throws Exception {
        settings=read("dns-01",ZONE,"token.txt");
        store=new TlsStore(temp,temp.resolve("web"),settings);
        file=Files.createDirectories(temp.resolve("tls/cloudflare")).resolve("token.txt");
        Files.writeString(file,TOKEN+"\n");
    }

    @Test void configurationIsExplicitAndConstrained() {
        assertTrue(settings.dns01());
        assertThrows(IllegalArgumentException.class,()->read("dns-02",ZONE,"token.txt"));
        assertThrows(IllegalArgumentException.class,()->read("dns-01","bad","token.txt"));
        assertThrows(IllegalArgumentException.class,()->read("dns-01",ZONE,"../token.txt"));
        assertThrows(IllegalArgumentException.class,()->read("http-01",ZONE,"token.txt"));
    }

    @Test void rejectsMissingMalformedAndLinkedTokens() throws Exception {
        Files.writeString(file,TOKEN+"\r\nExtra: data");
        assertThrows(IOException.class,()->store.cloudflareToken(settings.cloudflare()));
        Files.delete(file);
        assertThrows(IOException.class,()->store.cloudflareToken(settings.cloudflare()));
        assertEquals(0,Files.size(file));
        Files.delete(file);
        Files.createSymbolicLink(file,Files.writeString(temp.resolve("secret"),TOKEN));
        assertThrows(IOException.class,()->store.cloudflareToken(settings.cloudflare()));
    }

    @Test void pluginRootCompatibilityAndCanonicalPrecedence()throws Exception {
        var config=new HttpsSettings.Cloudflare(ZONE,"cloudflare-token.txt");
        var old=temp.resolve(config.tokenFile());
        Files.writeString(old,"\uFEFF  "+TOKEN+"  \r\n");
        assertEquals(TOKEN,store.cloudflareToken(config));
        var preferred=file.resolveSibling(config.tokenFile());
        Files.writeString(preferred,"y".repeat(45));
        assertEquals("y".repeat(45),store.cloudflareToken(config));
        assertTrue(Files.readString(old).contains(TOKEN));
        Files.delete(preferred);
        Files.delete(old);
        Files.createSymbolicLink(old,file);
        assertThrows(IOException.class,()->store.cloudflareToken(config));
    }

    @Test void startupCreatesPrivateEmptyFileBeforeAnyOrderAndNeverTruncatesIt() throws Exception {
        Files.delete(file);
        var calls=new java.util.concurrent.atomic.AtomicInteger();
        try(var https=new NativeHttps(settings,store,()->{calls.incrementAndGet();throw new IOException("mock CA");})){
            https.check();
            assertEquals(0,calls.get());
            assertEquals("",Files.readString(file));
            if(Files.getFileStore(file).supportsFileAttributeView("posix"))
                assertEquals("rw-------",java.nio.file.attribute.PosixFilePermissions.toString(Files.getPosixFilePermissions(file)));
            assertNull(store.read("retry-state",128));
            Files.writeString(file,TOKEN);
            https.check();
            assertEquals(1,calls.get());
            assertEquals(TOKEN,Files.readString(file));
        }
    }

    @Test void nestedDiagnosticsKeepTrustErrorsAndRejectSecretMaterial() {
        var tls=new javax.net.ssl.SSLHandshakeException("PKIX path building failed");
        var ex=new IOException("Cloudflare DNS API POST failed",new IOException("Authorization: Bearer "+TOKEN,tls));
        String report=CertificateFailure.describe(ex);
        assertTrue(report.contains("POST failed"));
        assertTrue(report.contains("SSLHandshakeException: PKIX path building failed"));
        assertFalse(report.contains(TOKEN));
        assertFalse(CertificateFailure.describe(new IOException("-----BEGIN PRIVATE KEY-----\nvalue\n")).contains("value"));
        assertEquals(" (Cloudflare error 9109)",CloudflareDns.codes(Map.of("errors",List.of(Map.of("code",9109L,"message",TOKEN)))));
    }

    @Test void httpTransportUsesBearerOnlyForApiAndBoundsErrors() throws Exception {
        var api=mock(javax.net.ssl.HttpsURLConnection.class);
        var sent=new java.io.ByteArrayOutputStream();
        when(api.getOutputStream()).thenReturn(sent);
        when(api.getResponseCode()).thenReturn(201);
        when(api.getInputStream()).thenReturn(new java.io.ByteArrayInputStream("{\"success\":true}".getBytes()));
        assertEquals(true,CloudflareDns.exchange(api,"POST",TOKEN,"{}").get("success"));
        verify(api).setInstanceFollowRedirects(false);
        verify(api).setRequestMethod("POST");
        verify(api).setRequestProperty("Authorization","Bearer "+TOKEN);
        verify(api).setRequestProperty("Content-Type","application/json");
        assertEquals("{}",sent.toString());
        var resolver=mock(javax.net.ssl.HttpsURLConnection.class);
        when(resolver.getResponseCode()).thenReturn(403);
        String json=JSONValue.toJSONString(Map.of("errors",List.of(Map.of("code",9109,"message",TOKEN))));
        when(resolver.getErrorStream()).thenReturn(new java.io.ByteArrayInputStream(json.getBytes()));
        var error=assertThrows(IOException.class,()->CloudflareDns.exchange(resolver,"GET",null,null));
        verify(resolver,never()).setRequestProperty(eq("Authorization"),anyString());
        verify(resolver).setRequestProperty("Accept","application/dns-json");
        assertEquals("Cloudflare HTTP 403 (Cloudflare error 9109)",error.getMessage());
    }

    static final class Fake implements CloudflareDns.Transport {
        String marker;
        boolean failDelete,failCreate,failLookup;
        int deletes,queries;
        public Map<?,?> request(String method,String url,String token,String body) throws IOException {
            if(url.startsWith("https://cloudflare-dns.com/")){
                assertNull(token);
                assertTrue(url.endsWith("name="+NAME));
                queries++;
                if(failLookup)throw new IOException();
                return Map.of("Answer",List.of(Map.of("type",16L,"name",NAME+".","data","\""+DIGEST+"\"")));
            }
            assertEquals(TOKEN,token);
            assertTrue(url.startsWith(API));
            if(method.equals("POST")){
                assertEquals(API,url);
                var data=(Map<?,?>)JSONValue.parse(body);
                assertEquals("TXT",data.get("type"));
                assertEquals(NAME,data.get("name"));
                assertEquals(DIGEST,data.get("content"));
                marker=(String)data.get("comment");
                if(failCreate)throw new IOException("Lost response");
            } else if(method.equals("GET")){
                assertTrue(url.contains(marker));
                return Map.of("success",true,"result",List.of(
                    Map.of("id","1".repeat(32),"type","TXT","name",NAME,"comment","other","content",DIGEST),
                    Map.of("id","2".repeat(32),"type","TXT","name",NAME,"comment",marker,"content","different"),
                    Map.of("id","3".repeat(32),"type","TXT","name",NAME,"comment",marker,"content",DIGEST)));
            } else {
                assertEquals("DELETE",method);
                assertEquals(API+"/"+"3".repeat(32),url);
                if(failDelete)throw new IOException();
                deletes++;
            }
            return Map.of("success",true,"result",Map.of("id","3".repeat(32)));
        }
    }

    @Test void onlyDeletesTheOwnedRecordAfterValidation() throws Exception {
        var fake=new Fake();
        var dns=new CloudflareDns(settings,store,fake);
        try(var lease=dns.publish(DIGEST,Instant.now().plusSeconds(60))){
            assertEquals(1,fake.queries);
            assertEquals(0,fake.deletes);
            assertFalse(new String(store.read("cloudflare-pending",256)).contains(TOKEN));
        }
        assertEquals(1,fake.deletes);
        assertNull(store.read("cloudflare-pending",256));
    }

    @Test void failedCleanupSurvivesRestart() throws Exception {
        var fake=new Fake();
        fake.failDelete=true;
        new CloudflareDns(settings,store,fake).publish(DIGEST,Instant.now().plusSeconds(60)).close();
        assertNotNull(store.read("cloudflare-pending",256));
        fake.failDelete=false;
        new CloudflareDns(settings,new TlsStore(temp,temp.resolve("web"),settings),fake).cleanupQuietly();
        assertEquals(1,fake.deletes);
        assertNull(store.read("cloudflare-pending",256));
    }

    @Test void lostCreateResponsePropagationFailureAndTimeoutCleanUp() {
        var fake=new Fake();
        var dns=new CloudflareDns(settings,store,fake);
        fake.failCreate=true;
        assertThrows(IOException.class,()->dns.publish(DIGEST,Instant.now().plusSeconds(60)));
        fake.failCreate=false;
        fake.failLookup=true;
        assertThrows(IOException.class,()->dns.publish(DIGEST,Instant.now().plusSeconds(60)));
        assertThrows(IOException.class,()->dns.publish(DIGEST,Instant.EPOCH));
        assertEquals(3,fake.deletes);
    }

    @Test void dnsRenewalDoesNotBindAnHttpListener() throws Exception {
        try(var socket=new java.net.ServerSocket(0)){
            var dns=new HttpsSettings(settings.domain(),443,true,true,"","127.0.0.1",socket.getLocalPort(),true,settings.cloudflare());
            var calls=new java.util.concurrent.atomic.AtomicInteger();
            try(var https=new NativeHttps(dns,new TlsStore(temp,temp.resolve("web"),dns),()->{
                calls.incrementAndGet();throw new IOException("test");
            })){
                https.check();
                assertEquals(1,calls.get());
                assertTrue(https.describe().contains("DNS-01"));
            }
        }
    }
}
