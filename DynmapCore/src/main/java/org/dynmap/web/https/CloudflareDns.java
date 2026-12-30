package org.dynmap.web.https;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.net.ssl.HttpsURLConnection;
import org.dynmap.Log;
import org.json.simple.JSONValue;

/** Used only by the certificate worker. No DNS credentials are sent to the resolver. */
final class CloudflareDns {
    private static final String JOURNAL = "cloudflare-pending";
    private static final int MAX_RESPONSE = 256 * 1024;
    private final TlsStore store;
    private final HttpsSettings.Cloudflare config;
    private final String name;
    private final String records;
    private final Transport transport;

    interface Transport {
        Map<?,?> request(String method, String url, String token, String body) throws IOException;
    }

    CloudflareDns(HttpsSettings settings, TlsStore store) {
        this(settings, store, CloudflareDns::request);
    }

    CloudflareDns(HttpsSettings settings, TlsStore store, Transport transport) {
        this.store = store;
        this.config = settings.cloudflare();
        this.transport = transport;
        name = "_acme-challenge." + settings.domain();
        records = "https://api.cloudflare.com/client/v4/zones/" + config.zoneId() + "/dns_records";
    }

    AutoCloseable publish(String digest, Instant deadline) throws Exception {
        if (!digest.matches("[a-zA-Z0-9_-]{43}")) throw new IOException("Invalid ACME digest");
        cleanup();
        String token = store.cloudflareToken(config);
        String marker = "MCCMap-" + UUID.randomUUID();
        // Persist the unique marker first, even if the POST response is lost.
        store.write(JOURNAL, (config.zoneId()+" "+marker+" "+digest).getBytes(StandardCharsets.US_ASCII));
        try {
            String body = JSONValue.toJSONString(Map.of("type","TXT","name",name,"content",digest,
                    "ttl",60,"comment",marker));
            api("POST",records,token,body);
            while (Instant.now().isBefore(deadline)) {
                if (visible(digest)) return this::cleanupQuietly;
                Thread.sleep(5000);
            }
            throw new IOException("DNS propagation timed out");
        } catch (Exception failure) {
            cleanupQuietly();
            throw failure;
        }
    }

    private boolean visible(String digest) throws IOException {
        Map<?,?> reply;
        try {reply=transport.request("GET","https://cloudflare-dns.com/dns-query?type=TXT&name="+name,null,null);}
        catch(IOException failed){throw new IOException("Cloudflare DNS-over-HTTPS TXT lookup failed",failed);}
        if (reply.get("Answer") instanceof List<?> answers) {
            for (Object answer : answers) {
                if (answer instanceof Map<?,?> rr && rr.get("type") instanceof Number type && type.intValue()==16
                        && name.equalsIgnoreCase(String.valueOf(rr.get("name")).replaceFirst("[.]$", ""))
                        && matches(rr.get("data"),digest)) return true;
            }
        }
        return false;
    }

    private static boolean matches(Object value, String digest) {
        return digest.equals(value) || ("\"" + digest + "\"").equals(value);
    }

    void cleanupQuietly() {
        try {
            cleanup();
        } catch (IOException failure) {
            Log.warning("Cloudflare DNS-01 cleanup pending. "+CertificateFailure.describe(failure)+". MCCMap will retry.");
        }
    }

    private void cleanup() throws IOException {
        byte[] pending = store.read(JOURNAL,256);
        if (pending==null) return;
        String[] saved = new String(pending,StandardCharsets.US_ASCII).split(" ");
        if (saved.length!=3 || !config.zoneId().equals(saved[0]) || !saved[1].matches("MCCMap-[0-9a-f-]{36}")
                || !saved[2].matches("[a-zA-Z0-9_-]{43}")) throw new IOException("Invalid pending DNS cleanup");
        String token = store.cloudflareToken(config);
        Object result = api("GET",records+"?type=TXT&name="+name+"&comment.exact="+saved[1],token,null);
        if (!(result instanceof List<?> list)) throw new IOException("Invalid DNS response");
        for (Object record : list) {
            if (record instanceof Map<?,?> rr && saved[1].equals(rr.get("comment"))
                    && "TXT".equals(rr.get("type")) && name.equalsIgnoreCase(String.valueOf(rr.get("name")))
                    && matches(rr.get("content"),saved[2]) && rr.get("id") instanceof String id
                    && id.matches("[0-9A-Fa-f]{32}")) {
                api("DELETE",records+"/"+id,token,null);
            }
        }
        store.delete(JOURNAL);
    }

    private Object api(String method,String url,String token,String body) throws IOException {
        Map<?,?> reply;
        try {reply=transport.request(method,url,token,body);}
        catch(IOException failure){throw new IOException("Cloudflare DNS API "+method+" failed",failure);}
        if (!Boolean.TRUE.equals(reply.get("success"))) throw new IOException("Cloudflare DNS API "+method+" rejected"+codes(reply));
        return reply.get("result");
    }

    // Cloudflare can echo request content in its text. Only log numeric error codes.
    static String codes(Object data) {
        if(data instanceof Map<?,?> reply && reply.get("errors") instanceof List<?> errors) {
            for(Object item:errors)if(item instanceof Map<?,?> error && error.get("code") instanceof Number code)
                return " (Cloudflare error "+code.intValue()+")";
        }
        return "";
    }

    private static Map<?,?> request(String method,String url,String token,String body) throws IOException {
        return exchange((HttpsURLConnection)URI.create(url).toURL().openConnection(),method,token,body);
    }

    static Map<?,?> exchange(HttpsURLConnection connection,String method,String token,String body) throws IOException {
        connection.setInstanceFollowRedirects(false);
        connection.setUseCaches(false);
        connection.setConnectTimeout(10000);
        connection.setReadTimeout(15000);
        connection.setRequestMethod(method);
        connection.setRequestProperty("Accept",token==null ? "application/dns-json" : "application/json");
        if (token!=null) connection.setRequestProperty("Authorization","Bearer "+token);
        try {
            if (body!=null) {
                connection.setRequestProperty("Content-Type","application/json");
                byte[] data = body.getBytes(StandardCharsets.UTF_8);
                connection.setFixedLengthStreamingMode(data.length);
                connection.setDoOutput(true);
                try (var out=connection.getOutputStream()) {out.write(data);}
            }
            int status = connection.getResponseCode();
            if (status<200 || status>=300) {
                String code="";
                try(var error=connection.getErrorStream()) {
                    if(error!=null)code=codes(JSONValue.parse(new String(error.readNBytes(8192),StandardCharsets.UTF_8)));
                }
                throw new IOException("Cloudflare HTTP "+status+code);
            }
            try (var in=connection.getInputStream()) {
                byte[] data = in.readNBytes(MAX_RESPONSE+1);
                if (data.length<=MAX_RESPONSE && JSONValue.parse(new String(data,StandardCharsets.UTF_8)) instanceof Map<?,?> reply)
                    return reply;
                throw new IOException("Invalid Cloudflare response");
            }
        } finally {
            connection.disconnect();
        }
    }
}
