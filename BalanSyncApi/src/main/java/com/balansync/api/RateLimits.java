package com.balansync.api;

import java.util.LinkedHashMap;
import java.util.Locale;
import org.springframework.stereotype.Component;

/** Bounded, per-process limits for the single-instance deployment. Tokens remain database-backed. */
@Component
class RateLimits {
    private record Window(long expires,int count) { }
    private final LinkedHashMap<String,Window> windows=new LinkedHashMap<>();
    synchronized void check(String operation,String identifier) {
        consume("global:"+operation,60,60000);
        consume(operation+":"+AuthService.digest(identifier.trim().toLowerCase(Locale.ROOT)),10,300000);
    }
    private void consume(String key,int limit,long period) {
        long now=System.currentTimeMillis();
        windows.entrySet().removeIf(e->e.getValue().expires()<now);
        Window w=windows.get(key);
        if(w!=null && w.count()>=limit) throw new ApiErrors.Failure(429,"Too many attempts. Please wait a few minutes.");
        if(windows.size()>=4096 && w==null) throw new ApiErrors.Failure(429,"Please try again later.");
        windows.put(key,new Window(w==null?now+period:w.expires(),w==null?1:w.count()+1));
    }
}
