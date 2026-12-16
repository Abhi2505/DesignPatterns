# Blinkit — Low Level Design

## Problem
Design a quick-commerce application with dark stores, inventory management, carts, orders, and delivery partners.

## Concepts Covered
- **Strategy Pattern** — selecting a delivery partner through a pluggable matching strategy.
- **State Machine** — managing the order lifecycle and validating allowed status transitions.
- **Facade Pattern** — exposing order-placement functionality through `BlinkitService`.
- **Observer Pattern** — decoupling order events from notification handlers using the `OrderObserver` interface.
- **Order Notifications** — registering observers such as `PushNotifier` and `ConsoleNotifier`; they are notified when an order is created and when its status changes.
- **Inventory reservation** — validating and reserving stock as part of order placement.
- **Thread safety** — protecting shared in-memory stock and partner data in the demo implementation.
- **Price snapshotting** — preserving order-item prices at checkout so later product-price changes do not alter an existing order.

## Observer Pattern: Order Notifications
The order notification flow is designed around the Observer Pattern:

1. Notification handlers implement the `OrderObserver` interface.
2. `BlinkitService` allows observers to be registered through `addOrderObserver(...)`.
3. When an order is created, the registered observers are attached to that order and notified of the initial `PLACED` status.
4. When the order status changes, the order notifies its registered observers with the previous and current status.
5. New notification channels can be added by implementing `OrderObserver`, without adding notification-specific logic to the order lifecycle.

The current demo includes `PushNotifier` and `ConsoleNotifier`. A production implementation could add adapters for SMS, email, or a push-notification provider.

## Project Structure
- `Main.java` — complete implementation, design notes, diagrams, demo, and interview follow-up questions.
- `README.md` — overview of the problem, design patterns, and notification flow.

## Run
From this directory:

```bash
javac Main.java
java Main
```

> **Note:** This is an in-memory LLD demonstration. The synchronization and notification implementations illustrate the design; a production system would typically use database transactions for inventory consistency and an asynchronous messaging/notification mechanism for reliable delivery.
