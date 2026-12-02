package com.attri.systemdesign.lld.irctc.exception;

/**
 * Base type for every error the booking platform raises deliberately.
 * Callers that only care about "the request was rejected" can catch this one type.
 */
public class IrctcException extends RuntimeException {

    public IrctcException(String message) {
        super(message);
    }
}
