package com.demo.upimesh.config;

/** Counts calls per client and minute for the rate limit. */
public interface RequestCounter {
    /** Adds one and returns the number of calls this client has made in this minute. */
    long increment(String client, long minute);
}
