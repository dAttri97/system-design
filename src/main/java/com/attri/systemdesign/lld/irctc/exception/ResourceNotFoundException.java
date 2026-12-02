package com.attri.systemdesign.lld.irctc.exception;

/** A referenced entity does not exist. */
public class ResourceNotFoundException extends IrctcException {

    public ResourceNotFoundException(String type, String id) {
        super(type + " " + id + " was not found");
    }
}
