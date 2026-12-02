package com.attri.systemdesign.lld.irctc.model;

import com.attri.systemdesign.lld.irctc.exception.InvalidRequestException;

/**
 * A stop on the network. The IR station code ({@code NDLS}, {@code BCT}) is the natural key, so
 * it is used as the id - routes and searches are expressed in codes, not surrogate ids.
 */
public record Station(String code, String name, String city) {

    public Station {
        if (code == null || code.isBlank()) {
            throw new InvalidRequestException("Station code is required");
        }
        code = code.toUpperCase();
    }

    @Override
    public String toString() {
        return name + " [" + code + "]";
    }
}
