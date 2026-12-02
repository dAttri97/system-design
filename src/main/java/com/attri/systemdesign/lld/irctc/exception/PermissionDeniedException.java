package com.attri.systemdesign.lld.irctc.exception;

/** A rider attempted an admin-only operation, or acted on someone else's booking. */
public class PermissionDeniedException extends IrctcException {

    public PermissionDeniedException(String message) {
        super(message);
    }
}
