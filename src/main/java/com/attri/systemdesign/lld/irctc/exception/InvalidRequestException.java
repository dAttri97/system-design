package com.attri.systemdesign.lld.irctc.exception;

/** The request was well-formed but violates a rule (unknown station pair, past departure, ...). */
public class InvalidRequestException extends IrctcException {

    public InvalidRequestException(String message) {
        super(message);
    }
}
