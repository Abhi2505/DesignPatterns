# Food Delivery System — Low Level Design

A self-contained Java implementation of a Swiggy/Zomato-style food delivery workflow. This project is intended for **LLD and machine-coding interview practice**: it demonstrates the core domain model, order lifecycle, pluggable delivery-agent selection, FIFO waiting, and status notifications.

## 1. Problem statement

Design an in-memory food delivery system in which customers can discover restaurants, place orders from a single restaurant, and track the order until delivery. Restaurants accept and prepare orders. The system assigns an available delivery agent; if all agents are busy, accepted orders wait in first-in-first-out order. Customers and other interested parties receive notifications when an order status changes.

## 2. Functional requirements

1. Search restaurants by partial, case-insensitive restaurant name or dish name, optionally filtered by cuisine.
2. Place an order containing one or more menu items from **one restaurant**.
3. Validate that the restaurant and order lines are valid, each item belongs to the selected restaurant, and each quantity is positive.
4. Snapshot each item's unit price at checkout so later menu changes do not alter an existing order.
5. Calculate the order total from the saved order-line prices and quantities.
6. Enforce this lifecycle: `PLACED → ACCEPTED → PREPARING → OUT_FOR_DELIVERY → DELIVERED`.
7. Allow cancellation only from `PLACED` or `ACCEPTED`; cancellation is rejected once preparation begins.
8. Assign one available delivery agent using a replaceable assignment strategy.
9. If no agent is free, queue the accepted order FIFO and assign the next waiting order when an agent is released.
10. Notify registered observers whenever an order status changes.
11. Reject invalid operations with a clear exception or result.

## 3. Non-functional requirements and assumptions

- **Correctness:** invalid state transitions are rejected.
- **Concurrency (single JVM):** service operations are synchronized so two threads using the same `OrderService` instance cannot reserve the same agent through that service.
- **Extensibility:** assignment and notification behavior are represented by interfaces.
- **Scope:** this is an in-memory LLD exercise, not a production distributed system.

## 4. Main classes and responsibilities

| Class / interface | Responsibility |
|---|---|
| `MenuItem` | Represents a dish and its menu price. |
| `Restaurant` | Owns a menu and exposes basic menu/search information. |
| `RestaurantSearchService` | Searches registered restaurants by name, dish, and cuisine. |
| `OrderItem` | Stores a menu item, quantity, and unit-price snapshot at order time. |
| `Order` | Holds order lines, total, current status, and assigned agent. |
| `OrderStatus` | Defines the allowed order-state transitions. |
| `DeliveryAgent` | Tracks whether an agent is available and supports reserve/release. |
| `AssignmentStrategy` | Contract for choosing an available delivery agent. |
| `FirstAvailableAssignmentStrategy` | Picks the first available agent in the configured list. |
| `OrderObserver` | Contract for reacting to order status changes. |
| `ConsoleNotifier` | Demonstrates an observer by printing status updates. |
| `OrderService` | Coordinates checkout, lifecycle operations, assignment, queueing, and notifications. |

## 5. Design patterns used

- **Strategy:** `AssignmentStrategy` separates the rule for choosing an agent from `OrderService`. A nearest-agent or least-busy strategy can be added without changing the service.
- **Observer:** `OrderObserver` decouples order processing from notification channels. The demo uses `ConsoleNotifier`; SMS, push, or email can be separate implementations.
- **Facade / Service layer:** `OrderService` exposes the use cases (place, accept, prepare, pick up, deliver, cancel) and coordinates the domain objects.
- **State-transition rule:** `OrderStatus.canMoveTo()` centralizes the valid transitions. This is an enum-based state machine; it is not the full class-per-state State pattern.

## 6. Order flow walkthrough

1. Register restaurants and their menu items in `RestaurantSearchService`.
2. Search for a restaurant or dish.
3. Build the order lines. Each `OrderItem` snapshots the menu price.
4. Call `placeOrder()`. The service validates the restaurant and items, creates an order in `PLACED`, stores it, and notifies observers.
5. Call `acceptOrder()`. The order moves to `ACCEPTED`; the assignment strategy chooses a free agent. If none is available, the order joins the FIFO waiting queue.
6. Call `startPreparing()`, then `pickUp()`. Pickup is rejected until an agent has been assigned.
7. Call `deliver()`. The order becomes `DELIVERED`, the agent is released, and the next waiting order is offered an agent.
8. Alternatively, call `cancelOrder()` while the order is `PLACED` or `ACCEPTED`. The order is removed from the queue if waiting, and its assigned agent (if any) is released.

The `main()` method demonstrates restaurant search, two orders competing for one agent, FIFO assignment, a complete delivery, and invalid/cancelled operations.

## 7. Run locally

From the repository root:

```bash
cd LLD/FoodDelivery
javac Main.java
java Main
```

The example uses only the Java standard library.

## 8. Interview follow-up questions

These are natural extensions an interviewer may ask. The answers below distinguish what the current code does from what a production design would add.

### Q1. What happens if no delivery agent is available?

The current code adds the accepted order to an `ArrayDeque`. When an agent is released, the service polls the head of the queue and assigns that agent to the oldest waiting order.

### Q2. Can two concurrent orders get the same agent?

When both requests go through the **same** `OrderService` instance, its synchronized methods serialize the check-and-reserve workflow. `DeliveryAgent.reserve()` also checks availability before marking the agent busy. The service-level lock is the main coordination mechanism in this example.

### Q3. Is `synchronized` enough when the application runs on multiple servers?

No. Java intrinsic locks are local to one JVM. Two application instances have different locks and could both try to reserve the same agent. In a distributed implementation, persist agent availability and claim it atomically (for example, a conditional database update inside a transaction), or use another shared coordination mechanism. Do not rely on a local `synchronized` block or a stale cache for the final reservation decision.

### Q4. What if the restaurant rejects an order?

The current implementation does not model restaurant rejection. Add a `REJECTED` terminal status and a service operation that permits rejection only before preparation. If an agent was already assigned, release it; if the order was waiting, remove it from the queue. Notify observers after the state change.

### Q5. What if the customer double-clicks Place Order or retries after a timeout?

The current implementation does not implement idempotency. A production API should accept an idempotency key generated once per checkout attempt, store it with a unique database constraint, and return the original order for duplicate requests with the same key. Also validate that the same key is not reused with a different request payload.

### Q6. What if a notification provider throws an exception or is slow?

The code catches an individual observer's runtime exception so one failed listener does not stop the other listeners or interrupt the order operation. However, callbacks still execute while the service lock is held. At scale, persist an event in an outbox as part of the transaction and publish it asynchronously to a message broker; consumers can retry independently.

### Q7. What if the menu price changes after an item is added to the cart?

The order line snapshots the unit price when the order is created, so the order total is based on the checkout-time price rather than a later menu price. A real checkout should also revalidate current availability and pricing before confirming payment. For monetary calculations, prefer `BigDecimal` over `double`.

### Q8. How would you find the nearest delivery agent instead of the first available one?

Add a `NearestAgentAssignmentStrategy` that uses agent and restaurant/customer coordinates to rank available candidates. With many agents, use a geospatial index (such as H3, geohash, or a database spatial index) rather than scanning every agent. The final assignment still needs an atomic claim because an agent may become busy after being found.

### Q9. How would you support multiple restaurants in one cart?

The current design intentionally restricts an order to one restaurant. For multiple restaurants, split checkout into separate restaurant orders (often grouped under a parent order), each with its own preparation lifecycle, delivery assignment, fees, and potentially separate delivery tracking.

### Q10. How would you add payment, refunds, and cancellation rules?

Introduce a `PaymentStrategy` or payment interface and model payment states separately from order states. Define when payment is authorized/captured and what refund action is required for each cancellation stage. Payment calls must be idempotent and should not be performed while holding a broad in-memory service lock.

### Q11. What if an agent becomes unavailable after being selected?

The current in-memory strategy selects an agent and the service immediately reserves it while holding the service lock. In a distributed design, selection and reservation must be one atomic operation or a short-lived offer/claim workflow with expiry and retry if the agent declines or times out.

### Q12. How would you scale restaurant search?

The current search scans an in-memory list and each restaurant's menu. For a large catalog, use a search index (for example Elasticsearch/OpenSearch) with normalized restaurant, cuisine, and menu-item fields, plus pagination and ranking.

## 9. Limitations / intentionally out of scope

- No database persistence; data is lost when the process exits.
- No payment gateway, refund, coupon, tax, or delivery-fee calculation.
- No real coordinates, distance calculation, ETA, or geospatial agent index.
- No restaurant rejection, agent decline, offer timeout, or agent reassignment workflow.
- No idempotency key for duplicate checkout requests.
- No distributed locking or coordination across multiple application instances.
- No production message broker/outbox; notifications are synchronous demo callbacks.
- No search ranking, pagination, ratings, or multi-restaurant cart.

These are good interview discussion points; they should not be described as implemented features.
