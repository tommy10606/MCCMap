package org.dynmap.web;

import static org.junit.jupiter.api.Assertions.*;
import java.net.URI;
import java.net.http.*;
import java.nio.file.*;
import java.util.*;
import javax.servlet.Filter;
import javax.servlet.http.*;
import org.dynmap.ConfigurationNode;
import org.dynmap.DynmapCore;
import org.eclipse.jetty.ee8.nested.ContextHandler;
import org.eclipse.jetty.server.Server;
import org.eclipse.jetty.server.ServerConnector;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

class ReverseProxyFilterTest {
    @TempDir Path folder;
    private static ReverseProxyFilter filter(String trust,int rate,WebConnectionLog log) {
        return ReverseProxyFilter.read(new ConfigurationNode(Map.of("reverse-proxy",Map.of(
                "enabled",true,"trusted-proxies",List.of(trust),"requests-per-second",rate))),log);
    }
    @Test void disabledByDefaultAndRejectsInvalidTrust() {
        assertNull(ReverseProxyFilter.read(new ConfigurationNode(),null));
        for (String bad : List.of("example.org","0.0.0.0/0","::/0","::1/129","192.0.2.5/33","127.1"))
            assertNull(filter(bad,1,null),bad);
    }
    @Test void strictLiteralsAndPerVisitorRefill() {
        for (String bad : List.of("127.1","[::1]","localhost","1.2.3.4:80","1.2.3.4, 1.2.3.5",
                "012.0.0.1","::ffff:127.1","fe80::1%lo","256.1.2.3","1.2.3.4\r\n"))
            assertNull(ReverseProxyFilter.literal(bad),bad);
        var proxy=filter("::1",1,null);
        var a=ReverseProxyFilter.literal("2001:db8::1");
        assertTrue(proxy.allow(a,0));
        assertTrue(proxy.allow(a,0));
        assertFalse(proxy.allow(ReverseProxyFilter.literal("2001:db8:0::1"),0));
        assertTrue(proxy.allow(ReverseProxyFilter.literal("2001:db8::2"),0));
        assertTrue(proxy.allow(a,1_000_000_000L));
    }
    private HttpResponse<String> get(HttpClient client,URI uri,String... values)throws Exception {
        var req=HttpRequest.newBuilder(uri);
        for(String value:values)req.header("CF-Connecting-IP",value);
        return client.send(req.build(),HttpResponse.BodyHandlers.ofString());
    }
    @Test void actualRequestsShareProxyButUseSeparateVisitorIdentities() throws Exception {
        var log=new WebConnectionLog(folder,65536,1);
        log.start();
        try {
            for(boolean trusted:List.of(false,true)) {
                var server=new Server();
                var connector=new ServerConnector(server);
                connector.setPort(0);
                connector.setHost("127.0.0.1");
                server.addConnector(connector);
                var router=new HandlerRouter();
                router.addServlet("/",new HttpServlet(){
                    @Override protected void doGet(HttpServletRequest req,HttpServletResponse res)throws java.io.IOException {
                        res.getWriter().write(req.getRemoteAddr());
                    }
                });
                var bans=new BanIPFilter(new DynmapCore(){
                    @Override public Set<String> getIPBans(){return Set.of("2001:db8::bad","192.0.2.10");}
                });
                var proxy=filter(trusted?"127.0.0.0/24":"127.0.0.2",trusted?1:0,log);
                var context=new ContextHandler();
                context.setContextPath("/");
                context.setHandler(new FilterHandler(router,List.<Filter>of(proxy,bans)));
                server.setHandler(context.getCoreContextHandler());
                try(var client=HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build()){
                    server.start();
                    var uri=URI.create("http://127.0.0.1:"+connector.getLocalPort()+"/");
                    if(!trusted) {
                        assertEquals("127.0.0.1",get(client,uri,"192.0.2.10").body());
                        continue;
                    }
                    assertEquals(403,get(client,uri,"2001:0db8::bad").statusCode());
                    assertEquals(403,get(client,uri,"192.0.2.10").statusCode());
                    assertEquals("192.0.2.11",get(client,uri,"192.0.2.11").body());
                    assertEquals("192.0.2.11",get(client,uri,"192.0.2.11").body());
                    assertEquals(429,get(client,uri,"192.0.2.11").statusCode());
                    assertEquals("192.0.2.12",get(client,uri,"192.0.2.12").body());
                    assertEquals("127.0.0.1",get(client,uri,"invalid").body());
                    assertEquals("127.0.0.1",get(client,uri,"192.0.2.10","192.0.2.11").body());
                } finally {server.stop();}
            }
        } finally {log.stop();}
        var lines=Files.readString(folder.resolve("web-connections.log"));
        assertTrue(lines.contains(" VISITOR 192.0.2.10"));
        assertTrue(lines.contains(" VISITOR 192.0.2.11"));
        assertFalse(lines.contains("invalid"));
    }
}
