package com.attri.systemdesign.lld.irctc.util;

import com.attri.systemdesign.lld.irctc.exception.InvalidRequestException;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Makes a write safe to retry (PRD: "idempotency everywhere on the write path").
 * <p>
 * {@code computeIfAbsent} on a {@link ConcurrentHashMap} is atomic per key, so a double-tapped
 * or network-retried request does not run the body twice - the second caller blocks and then
 * receives the first caller's result. A body that throws stores nothing, which is what we want:
 * a failed hold must remain retryable with the same key.
 * <p>
 * The database equivalent is a unique index on {@code idempotency_key} plus "insert the key, and
 * on conflict return the row that is already there".
 */
public final class IdempotencyStore {

    private final Map<String, Object> resultsByKey = new ConcurrentHashMap<>();

    /**
     * Runs {@code work} at most once for {@code key}.
     *
     * @param scope separates namespaces, so a rider may reuse one client-side key for hold and confirm
     */
    @SuppressWarnings("unchecked")
    public <T> T execute(String scope, String key, Supplier<T> work) {
        if (key == null || key.isBlank()) {
            throw new InvalidRequestException("An idempotency key is required for " + scope);
        }
        return (T) resultsByKey.computeIfAbsent(scope + ":" + key, ignored -> work.get());
    }
}
