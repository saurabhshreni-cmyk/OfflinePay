package com.demo.upimesh.config;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Counter inside this process. Used by default, and as the stand-in when Redis does not answer. */
public class MemoryRequestCounter implements RequestCounter {
    private static final int MAX_TRACKED_CLIENTS = 10_000;

    private final Map<String, long[]> windows = new ConcurrentHashMap<>();

    @Override
    public long increment(String client, long minute) {
        if (windows.size() > MAX_TRACKED_CLIENTS) windows.entrySet().removeIf(e -> e.getValue()[0] < minute);
        long[] window = windows.compute(client, (key, current) ->
                current == null || current[0] != minute ? new long[] {minute, 1}
                        : new long[] {minute, current[1] + 1});
        return window[1];
    }
}
