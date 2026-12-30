package org.dynmap.web.https;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import java.util.regex.Pattern;

/** Never pass the original throwable or a raw HTTP response to the server logger. */
public final class CertificateFailure {
    private CertificateFailure() {}
    private static final Pattern SENSITIVE = Pattern.compile(
        "(?i)-----BEGIN|-----END|authorization|bearer\\s|password\\s*[:=]|secret\\b|(?:token|api[-_ ]?key|private[-_ ]?key)\\s*[:=]|https?://\\S*[@?]");
    private static final Pattern OPAQUE = Pattern.compile("[a-zA-Z0-9_+~=-]{20,}(?:/[a-zA-Z0-9_+~=-]+)*");

    private static String message(Throwable error) {
        String text=error.getMessage();
        if(text==null || text.isBlank())return "";
        if(SENSITIVE.matcher(text).find())return ": [sensitive message withheld]";
        text=OPAQUE.matcher(text).replaceAll("[redacted]").replaceAll("[\\p{Cntrl}\\p{Zl}\\p{Zp}]"," ");
        return ": "+text.substring(0,Math.min(700,text.length()));
    }

    public static String describe(Throwable error) {
        var out=new StringBuilder();
        Set<Throwable> seen=Collections.newSetFromMap(new IdentityHashMap<>());
        for(Throwable cause=error;cause!=null && seen.size()<16 && seen.add(cause);cause=cause.getCause()) {
            if(!out.isEmpty())out.append(" | caused by ");
            out.append(cause.getClass().getName()).append(message(cause));
        }
        return out.toString();
    }
}
