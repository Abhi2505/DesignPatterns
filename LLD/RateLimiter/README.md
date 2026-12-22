# Rate Limiter — Low Level Design

A beginner-friendly, self-contained Java implementation of an API rate limiter. This example is intended for **LLD and machine-coding interview practice**. It explains why rate limiting is needed, how the main classes work, and how two algorithms can be swapped without changing the caller.

## 1. Problem statement

Imagine one customer repeatedly calls an API thousands of times. Those requests can consume server resources and slow down the application for everyone else.

A **rate limiter** controls how many requests a client can make during a period of time.

Example rule:

- Customer A can make at most 2 requests immediately.
- In the Token Bucket example, one new request token becomes available every second.
- If no token is available, the request is rejected and the caller is told approximately when to retry.

A client can be identified by a user ID, API key, tenant ID, or (with care) IP address.

## 2. Functional requirements

1. Decide whether an incoming request from a client should be allowed or rejected.
2. Maintain independent limits for different clients.
3. Support configurable limits and time windows.
4. Return the remaining allowance and an approximate retry delay when a request is rejected.
5. Allow the rate-limiting algorithm to be changed without changing the calling code.

## 3. Non-functional requirements and assumptions

- **Thread safety:** concurrent requests from the same client must not consume the same allowance twice.
- **Client isolation:** one client's requests must not consume another client's quota.
- **Memory:** Token Bucket stores a small amount of state per client. Sliding Window Log stores timestamps for accepted requests in the active window.
- **Time measurement:** \`System.nanoTime()\` is used for elapsed-time calculations because it is monotonic and is not affected by wall-clock corrections.
- **Scope:** this is an in-memory, single-JVM LLD exercise. It is not a distributed rate limiter.

## 4. Understand the algorithms with an analogy

### A. Token Bucket — a bucket containing tokens

Imagine every client has a bucket that can hold 3 tokens.

- The bucket starts full: 3 tokens.
- Every request needs 1 token.
- When a request arrives, remove 1 token and allow it.
- If the bucket is empty, reject the request.
- Tokens are added back gradually, for example 1 token every second.
- The bucket never stores more than its capacity.

Example with capacity 3 and refill rate 1 token/second:

| Request | Available tokens before request | Result |
|---|---:|---|
| 1 | 3 | Allowed; 2 left |
| 2 | 2 | Allowed; 1 left |
| 3 | 1 | Allowed; 0 left |
| 4 (immediately) | 0 | Rejected |
| After 1 second, next request | 1 | Allowed; 0 left |

**Why use it?** It allows a small burst when the bucket is full, while controlling the long-term request rate. It needs only the token count and last-refill time per client.

### B. Sliding Window Log — a list of request times

Imagine the rule is: at most 2 requests in any rolling 10-second period.

For each client, store the time of every accepted request.

When a new request arrives:

1. Remove timestamps older than the last 10 seconds.
2. Count the timestamps that remain.
3. If fewer than 2 remain, accept the request and save its timestamp.
4. Otherwise reject it. The oldest timestamp tells us when a slot will become free.

**Why use it?** It enforces an accurate rolling window and avoids the fixed-window boundary problem. The trade-off is memory: it stores one timestamp per accepted request in the active window.

## 5. Main classes and responsibilities

| Class / interface | Responsibility |
|---|---|
| \`RateLimiter\` | Common contract: \`allowRequest(clientId)\` |
| \`RateLimitDecision\` | Immutable result: allowed/rejected, remaining requests, retry delay |
| \`TokenBucketRateLimiter\` | Implements the Token Bucket algorithm |
| \`TokenBucketRateLimiter.Bucket\` | Holds one client's tokens and last-refill time |
| \`SlidingWindowLogRateLimiter\` | Implements the exact rolling-window log algorithm |
| \`SlidingWindowLogRateLimiter.WindowState\` | Holds one client's accepted request timestamps |
| \`Main\` | Demonstrates both algorithms and independent client limits |

## 6. Design patterns used

- **Strategy:** both algorithms implement \`RateLimiter\`. The caller depends on the interface, not a concrete algorithm. We can replace Token Bucket with Sliding Window Log without changing the caller.
- **Encapsulation:** each client's mutable state is kept inside its own \`Bucket\` or \`WindowState\`.
- **Factory (possible extension):** if the algorithm is selected from configuration, a \`RateLimiterFactory\` can create the required implementation. A factory is not needed for this small demo.

## 7. Request flow walkthrough

1. The caller invokes \`allowRequest("customer-101")\`.
2. The selected limiter looks up that client's state in a \`ConcurrentHashMap\`.
3. If this is the client's first request, its state is created.
4. The algorithm updates the client's state and decides whether to allow the request.
5. The method returns a \`RateLimitDecision\`.
6. In a REST API, the application can continue processing an allowed request. For a rejected request, it can return HTTP \`429 Too Many Requests\` and optionally a \`Retry-After\` header based on the returned delay.

The \`main()\` method demonstrates that a third immediate request is rejected when a Token Bucket starts with two tokens, that a token becomes available after waiting, and that another client has an independent bucket.

## 8. Run locally

From the repository root:

\`\`\`bash
cd LLD/RateLimiter
javac Main.java
java Main
\`\`\`

The example uses only the Java standard library.

## 9. Interview follow-up questions

### Q1. Why do we need a rate limiter?

To protect an application from excessive traffic, accidental request loops, abusive clients, and sudden bursts. It helps keep resources available for other clients.

### Q2. Why does each client need separate state?

If all clients share one counter or bucket, one busy client can consume the allowance and block everyone else. A map keyed by client ID gives each client independent state.

### Q3. Why use \`ConcurrentHashMap\`?

Multiple threads may create or look up client state at the same time. \`computeIfAbsent()\` safely creates one state object for a client without using a plain, unsafe \`HashMap\`.

### Q4. Is \`ConcurrentHashMap\` alone enough to make the algorithm thread-safe?

No. It makes map operations thread-safe, but it does not automatically make a multi-step operation on a bucket atomic. The bucket/window methods are synchronized so that checking the allowance and updating the state happen together for that client.

### Q5. Why synchronize each client's state instead of the entire limiter?

A single global lock would make requests from unrelated clients wait for one another. A lock inside each client's state allows different clients to be processed concurrently, while serializing operations for the same client.

### Q6. What is the difference between Token Bucket and Sliding Window Log?

Token Bucket allows controlled bursts and stores only a token count and timestamp per client. Sliding Window Log enforces an exact rolling request count, but stores each accepted request timestamp in the active window.

### Q7. Why use \`System.nanoTime()\`?

Wall-clock time can jump due to clock synchronization or manual changes. \`System.nanoTime()\` is designed for measuring elapsed time and is better for refill/window calculations. It is not a calendar timestamp.

### Q8. What happens if a client exceeds the limit?

The limiter returns a rejected decision. A REST API commonly maps this to HTTP \`429 Too Many Requests\`. It may also send a \`Retry-After\` header to tell the client when to try again.

### Q9. Is this implementation distributed?

No. Each application instance has its own in-memory map. If the application runs on three servers, a client could get a separate allowance on each server.

For a distributed limiter, move the shared state to Redis or another shared store and perform the check-and-update atomically (for example, with a Redis Lua script). A normal sequence of separate Redis \`GET\` and \`SET\` calls is not sufficient under concurrency.

### Q10. What if Redis is unavailable in a distributed implementation?

Choose a documented policy based on the endpoint:
- **Fail open:** allow the request to protect availability, accepting that the limit may be bypassed temporarily.
- **Fail closed:** reject the request to protect the backend, accepting reduced availability.

For sensitive endpoints such as login or payment protection, the choice may differ from a low-risk read API. Add timeouts, monitoring, and a clear fallback policy.

### Q11. How do we prevent the client-state map from growing forever?

This demo creates state lazily but does not remove inactive clients. A production in-memory implementation should expire inactive entries or use a cache with TTL and maximum size. A distributed implementation should also set an appropriate TTL on limiter keys.

### Q12. Can we add Fixed Window or Sliding Window Counter?

Yes. Create another class implementing \`RateLimiter\`. The controller/caller still invokes \`allowRequest()\` and does not need to know which algorithm is being used. Fixed Window is simple and memory efficient but can allow a burst at a window boundary. Sliding Window Counter reduces that boundary effect with a small amount of state, but is an approximation.

## 10. Limitations / intentionally out of scope

- No persistence; in-memory state is lost when the process restarts.
- No shared state across multiple application instances.
- No cleanup/TTL for inactive client entries in this demo.
- No API Gateway or Spring Boot filter/interceptor integration.
- No Redis Lua script or distributed atomic counter.
- No per-endpoint or per-tenant configuration; all clients use the same configured limit.
- No queueing: excess requests are rejected rather than delayed.
- No metrics, dashboards, or alerting.

These are useful interview extensions. Do not describe them as implemented in this example.


### Q13. Why not use a simple counter that resets every minute?

That is the Fixed Window algorithm. It is easy to implement, but it can allow a burst around the boundary. For example, a client could send 100 requests just before the minute changes and another 100 just after it changes. That is 200 requests in a very short time even though the configured limit is 100 per minute.

### Q14. What is the difference between Sliding Window Log and Sliding Window Counter?

Sliding Window Log stores the timestamp of every accepted request, so it can enforce the rolling limit precisely, but it uses more memory. Sliding Window Counter combines the current and previous fixed-window counts to estimate the rolling count. It uses less memory but is approximate.

### Q15. How would you connect this LLD to a Spring Boot API?

Call the limiter from a filter or interceptor before the controller/business logic runs. If the request is allowed, continue the filter chain. If rejected, return HTTP `429 Too Many Requests`; include a `Retry-After` header when a useful retry delay is available. Keep the rate-limiting decision separate from the business service.

### Q16. What should we use as the client ID?

Choose a stable identity that matches the product requirement: authenticated user ID, API key, tenant ID, or IP address. For authenticated APIs, user or API-key identity is usually more reliable than IP because many users can share one public IP. Validate and normalize the key, and avoid trusting a client-supplied identity without authentication.

### Q17. Should every API have the same rate limit?

Not necessarily. Login, payment, search, and read-only endpoints have different risk and resource costs. A production design can use a policy/configuration key such as (client ID, endpoint, plan) so each endpoint or customer tier can have a different limit.

### Q18. How would you test concurrency?

Start many threads using the same client ID and call `allowRequest()` at the same time. Assert that the number of allowed requests does not exceed the configured allowance for the tested interval. Also test different client IDs to confirm that one client's lock/state does not block or consume another client's quota. Use deterministic clock injection in a more testable production design rather than relying only on sleeps.

### Q19. What is the difference between rate limiting and throttling?

Rate limiting decides whether a request is allowed under a configured quota. Throttling often refers to slowing down or controlling the rate at which work is processed, for example by queueing or delaying requests. This example rejects excess requests; it does not queue them.

### Q20. What metrics would you monitor in production?

Track allowed and rejected request counts, rejection rate by endpoint/client tier, limiter decision latency, Redis latency/errors (for a distributed design), and the number of active limiter keys. Avoid using raw user IDs as metric labels because that can create very high metric cardinality.
