package kmap;

import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/**
 * Thread-safe, memory-bounded fixed-window rate limiter keyed by client IP or identifier.
 */
public class RateLimiter {
    private static final int MAX_BUCKETS = 10_000;

    private final int maxRequests;
    private final long windowMs;
    private final LongSupplier clock;
    private final ConcurrentHashMap<String, Bucket> buckets = new ConcurrentHashMap<>();

    private record Bucket(long windowStart, int count) {}

    public RateLimiter(int maxRequests, long windowMs) {
        this(maxRequests, windowMs, System::currentTimeMillis);
    }

    RateLimiter(int maxRequests, long windowMs, LongSupplier clock) {
        this.maxRequests = maxRequests;
        this.windowMs = windowMs;
        this.clock = clock;
    }

    public boolean tryAcquire(String key) {
        if (key == null || key.isEmpty()) {
            key = "unknown";
        }
        long now = clock.getAsLong();
        if (buckets.size() >= MAX_BUCKETS) {
            evictExpired(now);
        }
        final boolean[] allowed = {false};
        buckets.compute(key, (k, existing) -> {
            if (existing == null || now - existing.windowStart() >= windowMs) {
                allowed[0] = true;
                return new Bucket(now, 1);
            }
            if (existing.count() < maxRequests) {
                allowed[0] = true;
                return new Bucket(existing.windowStart(), existing.count() + 1);
            }
            allowed[0] = false;
            return existing;
        });
        return allowed[0];
    }

    public boolean isRateLimited(String key) {
        if (key == null || key.isEmpty()) {
            key = "unknown";
        }
        Bucket b = buckets.get(key);
        if (b == null) {
            return false;
        }
        long now = clock.getAsLong();
        return (now - b.windowStart() < windowMs) && (b.count() >= maxRequests);
    }

    public void reset(String key) {
        if (key != null) {
            buckets.remove(key);
        }
    }

    void clear() {
        buckets.clear();
    }

    private void evictExpired(long now) {
        buckets.entrySet().removeIf(e -> now - e.getValue().windowStart() >= windowMs);
        if (buckets.size() >= MAX_BUCKETS) {
            buckets.clear();
        }
    }
}
