package com.prowosma.backend.platform;

import org.springframework.stereotype.Component;

import javax.naming.directory.Attribute;
import javax.naming.directory.InitialDirContext;
import java.util.ArrayList;
import java.util.Hashtable;
import java.util.List;

/** Asks the server's own DNS resolver. Not exercised in the sandbox (no outside DNS); verified only through the interface in tests. */
@Component
public class JndiDnsTxtResolver implements DnsTxtResolver {
    @Override public List<String> txt(String name) {
        List<String> out = new ArrayList<>();
        try {
            Hashtable<String, String> env = new Hashtable<>();
            env.put("java.naming.factory.initial", "com.sun.jndi.dns.DnsContextFactory");
            env.put("com.sun.jndi.dns.timeout.initial", "3000"); env.put("com.sun.jndi.dns.timeout.retries", "1");
            var ctx = new InitialDirContext(env);
            try { Attribute a = ctx.getAttributes(name, new String[]{"TXT"}).get("TXT"); if (a != null) for (int i = 0; i < a.size(); i++) out.add(String.valueOf(a.get(i)).replace("\"", "").trim()); }
            finally { ctx.close(); }
        } catch (Exception e) { /* no record, or no DNS: reported as not verified */ }
        return out;
    }
}
