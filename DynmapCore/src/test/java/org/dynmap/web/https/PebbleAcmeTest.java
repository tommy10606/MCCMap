package org.dynmap.web.https;

import static org.junit.jupiter.api.Assertions.*;
import java.net.*;
import java.util.Map;
import java.util.List;
import java.io.IOException;
import org.json.simple.JSONValue;
import java.net.http.*;
import java.nio.file.*;
import java.security.*;
import java.security.cert.*;
import javax.net.ssl.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.shredzone.acme4j.Session;

/** Optional real ACME protocol/HTTP-01 test against a local Pebble CA, never production. */
@EnabledIfEnvironmentVariable(named="MCCMAP_PEBBLE_CERT",matches=".+")
class PebbleAcmeTest {
    @TempDir Path root;
    private Session session()throws Exception {
        var trust=KeyStore.getInstance(KeyStore.getDefaultType());trust.load(null,null);
        try(var input=Files.newInputStream(Path.of(System.getenv("MCCMAP_PEBBLE_CERT")))){trust.setCertificateEntry("pebble",CertificateFactory.getInstance("X.509").generateCertificate(input));}
        var tm=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());tm.init(trust);
        var ssl=SSLContext.getInstance("TLS");ssl.init(null,tm.getTrustManagers(),null);
        var client=HttpClient.newBuilder().sslContext(ssl).connectTimeout(java.time.Duration.ofSeconds(5)).build();
        return new Session("https://localhost:14000/dir"){@Override public HttpClient getHttpClient(){return client;}};
    }
    @Test void validatesRealHttp01IssuesResumesAndRenewsWithPersistedKeys()throws Exception {
        var session=session();
        var settings=new HttpsSettings("mccmap-test.example",443,true,true,"","127.0.0.1",18080,true);
        var store=new TlsStore(root,root.resolve("web"),settings);var key=store.key("acme-account.pk8").getPublic();
        try(var responder=new Http01Server(settings)) {
            responder.start();var issuer=new AcmeCertificateIssuer(settings,store,responder,session);
            var first=issuer.issue();store.install(settings.domain(),first.key(),first.chain());
            assertNotNull(store.read("pending-order",2048));
            // Simulate a stop after download but before commit: resume the same order/key.
            var resumed=new AcmeCertificateIssuer(settings,new TlsStore(root,root.resolve("web"),settings),responder,session);
            var again=resumed.issue();assertArrayEquals(first.chain().getFirst().getEncoded(),again.chain().getFirst().getEncoded());assertArrayEquals(first.key().getEncoded(),again.key().getEncoded());resumed.committed();
            assertNull(store.read("pending-order",2048));
            var renewed=resumed.issue();store.install(settings.domain(),renewed.key(),renewed.chain());resumed.committed();
            assertNotEquals(first.chain().getFirst().getSerialNumber(),renewed.chain().getFirst().getSerialNumber());assertEquals(key,store.key("acme-account.pk8").getPublic());assertNotNull(store.load(settings.domain()));
        }
    }

    /** Pebble verifies the actual digest by querying its local DNS server. */
    @Test @EnabledIfEnvironmentVariable(named="MCCMAP_PEBBLE_DNS",matches="true")
    void validatesDns01AndRemovesRecordWithoutHttpListener() throws Exception {
        var settings=new HttpsSettings("dns-test.example",443,true,true,"","127.0.0.1",18080,true,
                new HttpsSettings.Cloudflare("a".repeat(32),"cloudflare-token.txt"));
        var store=new TlsStore(root,root.resolve("web"),settings);
        Files.writeString(root.resolve("cloudflare-token.txt"),"t".repeat(40)+"\r\n");
        class LocalDns implements CloudflareDns.Transport {
            final String name="_acme-challenge.dns-test.example";
            String digest,comment;
            boolean removed;
            void update(String path,Map<String,String> data)throws IOException {
                try(var client=HttpClient.newHttpClient()){
                    var req=HttpRequest.newBuilder(URI.create("http://127.0.0.1:8055/"+path))
                        .POST(HttpRequest.BodyPublishers.ofString(JSONValue.toJSONString(data))).build();
                    assertEquals(200,client.send(req,HttpResponse.BodyHandlers.discarding()).statusCode());
                }catch(InterruptedException ex){Thread.currentThread().interrupt();throw new IOException(ex);}
            }
            public Map<?,?> request(String method,String url,String token,String body)throws IOException {
                if(token==null)return Map.of("Answer",List.of(Map.of("name",name,"data",digest,"type",16)));
                assertEquals("t".repeat(40),token);
                if(method.equals("POST")){
                    var json=(Map<?,?>)JSONValue.parse(body);
                    assertEquals(name,json.get("name"));
                    digest=(String)json.get("content");
                    comment=(String)json.get("comment");
                    update("set-txt",Map.of("host",name+".","value",digest));
                }else if(method.equals("GET")){
                    return Map.of("success",true,"result",List.of(Map.of("name",name,"type","TXT",
                            "content",digest,"comment",comment,"id","a".repeat(32))));
                }else{
                    assertEquals("DELETE",method);
                    update("clear-txt",Map.of("host",name+"."));
                    removed=true;
                }
                return Map.of("success",true,"result",Map.of("id","a".repeat(32)));
            }
        }
        var local=new LocalDns();
        var issuer=new AcmeCertificateIssuer(settings,store,null,session(),new CloudflareDns(settings,store,local));
        var material=issuer.issue();
        store.install(settings.domain(),material.key(),material.chain());
        issuer.committed();
        assertTrue(local.removed);
        assertNull(store.read("cloudflare-pending",256));
        assertNotNull(store.load(settings.domain()));
    }
}
