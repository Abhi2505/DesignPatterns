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

## Project Structure
- `Main.java` — complete implementation, design notes, diagrams, demo, and interview follow-up questions

## Run
From this directory:

```bash
javac Main.java
java Main
```
