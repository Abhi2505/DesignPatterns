import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/*
 * RATE LIMITER - LOW LEVEL DESIGN
 *
 * PROBLEM:
 *   Protect an API from a client sending too many requests in a short time.
 *   Example: one client can make at most 2 requests every 2 seconds.
 *
 * SIMPLE ANALOGY:
 *   Imagine a water bucket. A request needs one token from the bucket.
 *   If a token is available, the request is allowed and one token is removed.
 *   Tokens slowly come back. If the bucket is empty, the request is rejected.
 *
 * FUNCTIONAL REQUIREMENTS:
 *   1. Limit requests made by a client.
 *   2. Track every client independently (one client's traffic must not affect another).
 *   3. Allow or reject each incoming request.
 *   4. Support more than one rate-limiting algorithm.
 *   5. Tell the caller when a rejected request can be retried.
 *
 * NON-FUNCTIONAL REQUIREMENTS:
 *   - Thread-safe when many threads call the limiter at the same time.
 *   - Keep memory bounded for each client's active rate-limit state.
 *   - Make it easy to add a new algorithm without changing callers.
 *
 * DESIGN PATTERNS:
 *   - Strategy: RateLimiter is the common contract; TokenBucketRateLimiter and
 *     SlidingWindowLogRateLimiter are interchangeable algorithms.
 *   - Encapsulation: each client has its own private Bucket / WindowState.
 *
 * IMPORTANT SCOPE:
 *   This is an in-memory, single-JVM LLD example. Multiple application instances
 *   would each have their own counters. A distributed version needs shared state
 *   (for example Redis) and atomic updates.
 */

// The result returned for every request.
// Keeping this result in a separate class makes the caller independent of the algorithm.
// "remainingRequests" is the current allowance after this request.
// "retryAfterMillis" is 0 when allowed; otherwise it is an estimate of when to retry.
class RateLimitDecision {
    private final boolean allowed;
    private final int remainingRequests;
    private final long retryAfterMillis;

    RateLimitDecision(boolean allowed, int remainingRequests, long retryAfterMillis) {
        this.allowed = allowed;
        this.remainingRequests = remainingRequests;
        this.retryAfterMillis = retryAfterMillis;
    }

    boolean isAllowed() { return allowed; }
    int getRemainingRequests() { return remainingRequests; }
    long getRetryAfterMillis() { return retryAfterMillis; }

    @Override
    public String toString() {
        if (allowed) {
            return "ALLOWED (remaining=" + remainingRequests + ")";
        }
        return "REJECTED (retry after approximately " + retryAfterMillis + " ms)";
    }
}

// Every algorithm must answer the same question: can this client make a request now?
interface RateLimiter {
    RateLimitDecision allowRequest(String clientId);
}

// -------------------------------------------------------------------------------------
// TOKEN BUCKET ALGORITHM
// -------------------------------------------------------------------------------------
// Each client gets a bucket.
// capacity = maximum tokens the bucket can hold (also the maximum immediate burst).
// refillRatePerSecond = how many tokens come back every second.
//
// Example: capacity=3, refillRate=1.
// - Initially the client has 3 tokens.
// - First 3 requests are allowed immediately.
// - Then 1 token comes back every second.
class TokenBucketRateLimiter implements RateLimiter {
    private final int capacity;
    private final double refillRatePerSecond;
    private final Map<String, Bucket> buckets = new ConcurrentHashMap<>();

    TokenBucketRateLimiter(int capacity, double refillRatePerSecond) {
        if (capacity <= 0 || refillRatePerSecond <= 0) {
            throw new IllegalArgumentException("Capacity and refill rate must be positive");
        }
        this.capacity = capacity;
        this.refillRatePerSecond = refillRatePerSecond;
    }

    @Override
    public RateLimitDecision allowRequest(String clientId) {
        // A client ID is the key that separates one customer's quota from another.
        validateClientId(clientId);

        // Create a bucket only when this client makes its first request.
        Bucket bucket = buckets.computeIfAbsent(clientId, id -> new Bucket(capacity));
        // The bucket performs refill + check + consume together under its own lock.
        return bucket.tryConsume(refillRatePerSecond);
    }

    // One independent bucket per client.
    private static class Bucket {
        private final int capacity;
        private double tokens;
        private long lastRefillNanos;

        Bucket(int capacity) {
            this.capacity = capacity;
            this.tokens = capacity;              // start with a full bucket
            this.lastRefillNanos = System.nanoTime();
        }

        // Synchronization makes refill + check + consume one atomic operation for this client.
        synchronized RateLimitDecision tryConsume(double refillRatePerSecond) {
            refill(refillRatePerSecond);

            // One request costs exactly one token. Never decrement below zero.
            if (tokens >= 1.0) {
                tokens -= 1.0;
                return new RateLimitDecision(true, (int) Math.floor(tokens), 0);
            }

            // Time needed for the next full token to become available.
            double secondsToNextToken = (1.0 - tokens) / refillRatePerSecond;
            long retryAfterMillis = (long) Math.ceil(secondsToNextToken * 1000.0);
            return new RateLimitDecision(false, 0, Math.max(1, retryAfterMillis));
        }

        private void refill(double refillRatePerSecond) {
            long now = System.nanoTime();
            long elapsedNanos = now - lastRefillNanos;
            double elapsedSeconds = elapsedNanos / 1_000_000_000.0;

            // Refill based on elapsed time, but never let the bucket exceed its capacity.
            tokens = Math.min(capacity, tokens + elapsedSeconds * refillRatePerSecond);
            lastRefillNanos = now;
        }
    }

    private static void validateClientId(String clientId) {
        if (clientId == null || clientId.trim().isEmpty()) {
            throw new IllegalArgumentException("clientId is required");
        }
    }
}

// -------------------------------------------------------------------------------------
// SLIDING WINDOW LOG ALGORITHM
// -------------------------------------------------------------------------------------
// Keep the timestamps of this client's accepted requests.
// When a new request comes:
// 1. Remove timestamps that are outside the current time window.
// 2. If fewer than maxRequests remain, accept and record this request.
// 3. Otherwise reject it. The oldest timestamp tells us when to retry.
//
// This is accurate for a rolling window, but stores one timestamp per accepted request.
class SlidingWindowLogRateLimiter implements RateLimiter {
    private final int maxRequests;
    private final long windowNanos;
    private final Map<String, WindowState> windows = new ConcurrentHashMap<>();

    SlidingWindowLogRateLimiter(int maxRequests, long windowSize, TimeUnit unit) {
        if (maxRequests <= 0 || windowSize <= 0 || unit == null) {
            throw new IllegalArgumentException("Limit, window size and time unit must be valid");
        }
        this.maxRequests = maxRequests;
        this.windowNanos = unit.toNanos(windowSize);
    }

    @Override
    public RateLimitDecision allowRequest(String clientId) {
        if (clientId == null || clientId.trim().isEmpty()) {
            throw new IllegalArgumentException("clientId is required");
        }

        WindowState state = windows.computeIfAbsent(clientId, id -> new WindowState());
        return state.tryAddRequest(maxRequests, windowNanos);
    }

    // Each client has its own queue of accepted request timestamps.
    private static class WindowState {
        private final Deque<Long> requestTimes = new ArrayDeque<>();

        // Synchronize only this client's state. Different clients can proceed independently.
        synchronized RateLimitDecision tryAddRequest(int maxRequests, long windowNanos) {
            // Use a monotonic clock because we only care about elapsed time.
            long now = System.nanoTime();
            long windowStart = now - windowNanos;

            // Discard requests that are no longer inside the rolling window.
            while (!requestTimes.isEmpty() && requestTimes.peekFirst() <= windowStart) {
                requestTimes.pollFirst();
            }

            // There is still room in this rolling window: accept and record this request.
            if (requestTimes.size() < maxRequests) {
                requestTimes.addLast(now);
                return new RateLimitDecision(true, maxRequests - requestTimes.size(), 0);
            }

            // The limit is full. The oldest accepted request expires first,
            // so that timestamp determines the earliest time a new request can fit.
            long retryNanos = requestTimes.peekFirst() + windowNanos - now;
            long retryAfterMillis = (long) Math.ceil(retryNanos / 1_000_000.0);
            return new RateLimitDecision(false, 0, Math.max(1, retryAfterMillis));
        }
    }
}

// -------------------------------------------------------------------------------------
// DEMO
// -------------------------------------------------------------------------------------
public class Main {
    public static void main(String[] args) throws InterruptedException {
        String clientA = "customer-101";
        String clientB = "customer-202";

        System.out.println("========== TOKEN BUCKET DEMO ==========");

        // Each client can start with 2 tokens. One new token is added every second.
        RateLimiter tokenBucket = new TokenBucketRateLimiter(2, 1);

        System.out.println("Client A request 1: " + tokenBucket.allowRequest(clientA));
        System.out.println("Client A request 2: " + tokenBucket.allowRequest(clientA));
        System.out.println("Client A request 3: " + tokenBucket.allowRequest(clientA));

        // A different client has a separate bucket, so it is not blocked by Client A.
        System.out.println("Client B request 1: " + tokenBucket.allowRequest(clientB));

        System.out.println("Waiting a little over one second for a token to refill...");
        Thread.sleep(1100);
        System.out.println("Client A request after refill: " + tokenBucket.allowRequest(clientA));

        System.out.println();
        System.out.println("======= SLIDING WINDOW LOG DEMO =======");

        // Each client can make at most 2 requests in any rolling 2-second period.
        RateLimiter slidingWindow =
                new SlidingWindowLogRateLimiter(2, 2, TimeUnit.SECONDS);

        System.out.println("Client A request 1: " + slidingWindow.allowRequest(clientA));
        System.out.println("Client A request 2: " + slidingWindow.allowRequest(clientA));
        System.out.println("Client A request 3: " + slidingWindow.allowRequest(clientA));
        System.out.println("Client B request 1: " + slidingWindow.allowRequest(clientB));
    }
}
