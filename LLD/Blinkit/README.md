# Blinkit — Low Level Design

## Problem
Design a quick-commerce application with dark stores, inventory management, carts, orders, and delivery partners.

## Concepts Covered
- Strategy Pattern — selecting a delivery partner
- State Machine — order lifecycle and valid transitions
- Facade Pattern — `BlinkitService` as the entry point
- Inventory reservation — all-or-nothing stock deduction
- Thread safety — synchronized access to shared stock and partners
- Price snapshotting — order prices remain stable after checkout

## Order Notifications — Possible Observer Pattern Extension
The current `Main.java` explains the Observer pattern as an extension in follow-up question Q8, but does not yet implement notification observers.

A production-ready extension could introduce:
- `OrderObserver` — an interface for components interested in order events.
- `PushNotifier`, `SmsNotifier`, or `EmailNotifier` — separate notification handlers implementing that interface.
- Observer registration on the order or service, with notifications triggered when the order is created or its status changes.

This keeps notification channels separate from the order lifecycle. New channels can be added without putting provider-specific logic inside `Order` or `BlinkitService`.

## Project Structure
- `Main.java` — complete implementation, design notes, diagrams, demo, and interview follow-up questions
- `README.md` — overview of the design and its patterns

## Run
From this directory:

```bash
javac Main.java
java Main
```

## Implementation Note
This is an in-memory LLD demo. The `synchronized` methods illustrate thread safety within one JVM; a production multi-server system should use database transactions and atomic inventory updates for cross-instance consistency. Reliable customer notifications would typically be delivered asynchronously through a messaging system.
