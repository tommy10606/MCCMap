package org.dynmap.web;

import org.dynmap.DynmapCore;
import org.dynmap.Log;

import javax.servlet.*;
import javax.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.util.HashSet;
import java.util.Set;

public class BanIPFilter implements Filter {
    private DynmapCore core;
    private Set<String> banned_ips = null;
    private HashSet<String> banned_ips_notified = new HashSet<String>();
    private long last_loaded = 0;
    private static final long BANNED_RELOAD_INTERVAL = 15000;	/* Every 15 seconds */

    public BanIPFilter(DynmapCore core) {
        this.core = core;
    }

    @Override
    public void init(FilterConfig filterConfig) throws ServletException { }

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain) throws IOException, ServletException {
        HttpServletResponse resp = (HttpServletResponse)response;
        String ipaddr = request.getRemoteAddr();
        if (isIpBanned(ipaddr)) {
            resp.sendError(403);
        } else {
            chain.doFilter(request, response);
        }
    }

    private void loadBannedIPs() {
        banned_ips_notified.clear();
        banned_ips = new HashSet<>();
        for (String banned : core.getIPBans()) {
            var ip = ReverseProxyFilter.literal(banned);
            banned_ips.add(ip == null ? banned : ip.getHostAddress());
        }
    }

    /* Return true if address is banned */
    public synchronized boolean isIpBanned(String ipaddr) {
        long t = System.currentTimeMillis();
        if((t < last_loaded) || ((t-last_loaded) > BANNED_RELOAD_INTERVAL)) {
            loadBannedIPs();
            last_loaded = t;
        }
        var ip = ReverseProxyFilter.literal(ipaddr);
        String key = ip == null ? ipaddr : ip.getHostAddress();
        if (!banned_ips.contains(key)) return false;
        if (banned_ips_notified.add(key)) Log.info("Rejected connection by banned IP address - " + key);
        return true;
    }

    @Override
    public void destroy() { }
}
