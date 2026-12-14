# Food Delivery System — Low Level Design

A Java, Swiggy-style food delivery LLD implementation.

## Functional requirements covered
- Search restaurants by partial, case-insensitive restaurant name or dish name, cuisine, or both.
- Place an order with one or more items from a single restaurant.
- Validate menu items and positive quantities.
- Snapshot item prices when an order is placed and calculate the total.
- Enforce the order lifecycle: `PLACED → ACCEPTED → PREPARING → OUT_FOR_DELIVERY → DELIVERED`.
- Allow cancellation only while an order is `PLACED` or `ACCEPTED`.
- Assign delivery agents using a replaceable strategy.
- Queue orders FIFO when no agent is available and assign the next waiting order when an agent is released.
- Notify observers whenever order status changes.
- Synchronize service operations to protect shared order, queue, and agent state.

## Design patterns and principles
- **Strategy:** `AssignmentStrategy` makes agent selection replaceable.
- **Observer:** `OrderObserver` supports multiple notification channels.
- **Service/Facade:** `OrderService` coordinates order lifecycle and agent assignment.
- **State-transition rule:** `OrderStatus.canMoveTo()` centralizes valid status changes.

## Run
The source is self-contained and uses only the Java standard library.

```bash
javac Main.java
java Main
```

## Out of scope
Payments, delivery distance/location, ratings, persistence, search ranking/pagination, and multi-restaurant carts.
