package com.demo.upimesh.kafka;

/** A message that can never settle, so trying again is useless. The reason is a short fixed code, never payment data. */
class BadPacketException extends Exception {
    private final String reason;

    BadPacketException(String reason) {
        super(reason);
        this.reason = reason;
    }

    String reason() { return reason; }
}
