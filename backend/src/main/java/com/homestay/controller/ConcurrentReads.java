package com.homestay.controller;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Supplier;

/**
 * Batch identical reads waiting behind a query. A caller never joins a query
 * which already started, so a read following a write still sees a fresh query.
 * No completed results are cached. Only use for responses shared by the whole key.
 */
final class ConcurrentReads<K,V> {
    private static final class Batch<V> {
        final CompletableFuture<V> result = new CompletableFuture<>();
        boolean started;
    }
    private final Map<K,Batch<V>> latest = new HashMap<>();

    V read(K key, Supplier<V> query) {
        Batch<V> previous, batch;
        boolean leader;
        synchronized (latest) {
            previous = latest.get(key);
            leader = previous == null || previous.started;
            batch = leader ? new Batch<>() : previous;
            if (leader) latest.put(key, batch);
        }
        if (!leader) {
            try { return batch.result.join(); }
            catch (CompletionException e) {
                if (e.getCause() instanceof RuntimeException cause) throw cause;
                throw e;
            }
        }
        try {
            if (previous != null) previous.result.handle((value, failure) -> null).join();
            synchronized (latest) { batch.started = true; }
            V value = query.get();
            batch.result.complete(value);
            return value;
        } catch (RuntimeException | Error e) {
            batch.result.completeExceptionally(e);
            throw e;
        } finally {
            synchronized (latest) { latest.remove(key, batch); }
        }
    }
}
