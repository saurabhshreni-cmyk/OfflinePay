package com.demo.upimesh.service;

/**
 * "I am settling this packet": stops two workers from doing the same work at once.
 * It is a help, not the guard. The unique packet hash in the ledger is the guard.
 */
public interface PacketClaims {
    /** True when this owner now holds the claim. */
    boolean claim(String packetHash, String owner);

    /** Give the claim back after a settlement that did not commit. Does nothing if someone else owns it. */
    void release(String packetHash, String owner);

    int size();

    void clear();
}
