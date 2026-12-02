package com.attri.systemdesign.lld.irctc.exception;

/** The hold's TTL elapsed before {@code confirm} arrived; the seats are back in the pool. */
public class HoldExpiredException extends IrctcException {

    public HoldExpiredException(String message) {
        super(message);
    }
}
