package org.dynmap.web;

import java.io.IOException;
import java.net.InetAddress;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import javax.servlet.*;
import javax.servlet.http.*;
import org.dynmap.ConfigurationNode;
import org.dynmap.Log;

/** Resolve each request independently, even when a proxy reuses its connection. */
public final class ReverseProxyFilter implements Filter {
    private static final Pattern LITERAL = Pattern.compile("[0-9a-fA-F:.]{2,45}");
    private static final Pattern V4 = Pattern.compile("(?:0|[1-9][0-9]{0,2})(?:[.](?:0|[1-9][0-9]{0,2})){3}");
    private static final Pattern HEADER = Pattern.compile("[A-Za-z][A-Za-z0-9-]{0,63}");
    private static final int MAX_VISITORS = 16384;
    private final LinkedHashMap<InetAddress,Visitor> visitors = new LinkedHashMap<>(256,0.75f,true);
    private final List<Network> trusted;
    private final String header;
    private final WebConnectionLog log;
    private final int rate;

    static InetAddress literal(String text) {
        if (text == null || !LITERAL.matcher(text).matches()) return null;
        if ((text.indexOf(':') < 0 || text.contains(".")) &&
                !V4.matcher(text.substring(text.lastIndexOf(':')+1)).matches()) return null;
        try { return InetAddress.ofLiteral(text); }
        catch (IllegalArgumentException invalid) { return null; }
    }

    private record Network(byte[] address,int bits) {
        static Network parse(String value) {
            String[] parts=value.trim().split("/",-1);
            var ip=literal(parts[0]);
            if (ip==null || parts.length>2) throw new IllegalArgumentException();
            byte[] bytes=ip.getAddress();
            int width=bytes.length*8;
            int bits=parts.length==1 ? width : Integer.parseInt(parts[1]);
            if (bits<1 || bits>width || (parts.length==2 && width==32 && parts[0].contains(":")))
                throw new IllegalArgumentException();
            return new Network(bytes,bits);
        }
        boolean matches(byte[] peer) {
            if (peer.length!=address.length) return false;
            for(int i=0; i*8<bits; i++) {
                int mask=0xff << Math.max(0,8*(i+1)-bits);
                if (((peer[i]^address[i]) & mask)!=0) return false;
            }
            return true;
        }
    }

    public static ReverseProxyFilter read(ConfigurationNode config,WebConnectionLog log) {
        if (!config.getBoolean("reverse-proxy/enabled",false)) return null;
        try {
            var peers=config.getStrings("reverse-proxy/trusted-proxies",List.of()).stream()
                    .map(Network::parse).toList();
            String header=config.getString("reverse-proxy/client-ip-header","CF-Connecting-IP");
            int rate=config.getInteger("reverse-proxy/requests-per-second",120);
            if (peers.isEmpty() || !HEADER.matcher(header).matches() || rate<0 || rate>100000)
                throw new IllegalArgumentException();
            return new ReverseProxyFilter(peers,header,rate,log);
        } catch (RuntimeException invalid) {
            Log.warning("Invalid reverse-proxy settings. Forwarded IPs and per-visitor limits disabled. Check trusted-proxies, client-ip-header and requests-per-second.");
            return null;
        }
    }

    private ReverseProxyFilter(List<Network> trusted,String header,int rate,WebConnectionLog log) {
        this.trusted=trusted;
        this.header=header;
        this.rate=rate;
        this.log=log;
    }

    InetAddress resolve(HttpServletRequest request, InetAddress peer) {
        byte[] address=peer.getAddress();
        if (trusted.stream().noneMatch(network->network.matches(address))) return peer;
        var values=request.getHeaders(header);
        if (values==null || !values.hasMoreElements()) return peer;
        String value=values.nextElement();
        if (values.hasMoreElements()) return peer;
        var visitor=literal(value);
        return visitor==null ? peer : visitor;
    }

    private static final class Visitor {
        long last,logged;
        double tokens;
        Visitor(long now,int rate) {
            last=now;
            logged=now-TimeUnit.MINUTES.toNanos(1);
            tokens=2.0*rate;
        }
    }

    synchronized boolean allow(InetAddress ip,long now) {
        if (rate==0 && log==null) return true;
        var visitor=visitors.computeIfAbsent(ip,key->new Visitor(now,rate));
        if (visitors.size()>MAX_VISITORS) visitors.pollFirstEntry();
        if (log!=null && now-visitor.logged>=TimeUnit.MINUTES.toNanos(1)) {
            visitor.logged=now;
            log.visitor(ip);
        }
        if (rate==0) return true;
        visitor.tokens=Math.min(rate*2.0,visitor.tokens+Math.max(0L,now-visitor.last)*(rate/1e9));
        visitor.last=now;
        if (visitor.tokens<1) return false;
        visitor.tokens--;
        return true;
    }

    @Override public void init(FilterConfig config) {}
    @Override public void destroy() {}
    @Override public void doFilter(ServletRequest request,ServletResponse response,FilterChain chain)
            throws IOException,ServletException {
        var http=(HttpServletRequest)request;
        String remote=http.getRemoteAddr();
        int scope=remote.indexOf('%');
        InetAddress peer=literal(scope<0 ? remote : remote.substring(0,scope));
        if (peer==null) {
            chain.doFilter(request,response);
            return;
        }
        InetAddress visitor=resolve(http,peer);
        if (!allow(visitor,System.nanoTime())) {
            var reply=(HttpServletResponse)response;
            reply.setHeader("Retry-After","1");
            reply.setHeader("Cache-Control","no-store");
            reply.sendError(429);
            return;
        }
        chain.doFilter(new HttpServletRequestWrapper(http) {
            @Override public String getRemoteAddr(){return visitor.getHostAddress();}
            @Override public String getRemoteHost(){return getRemoteAddr();}
        },response);
    }
}
