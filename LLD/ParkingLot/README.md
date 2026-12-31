# Parking Lot — Low Level Design

A beginner-friendly Java implementation for LLD and machine-coding interview practice. It covers compatible spot allocation, ticket generation, parking fee calculation, exit validation, and spot reuse.

## 1. Problem statement

Design a parking lot that supports two vehicle categories: two-wheelers and four-wheelers. When a vehicle enters, find a compatible empty spot and issue a ticket. When it exits, validate the ticket, calculate the fee, and make the spot available again.

This is intentionally a small first version. It is easier to explain and extend than a design with many unnecessary classes.

## 2. Requirements

### Functional requirements

1. Create a parking lot with a configured number of two-wheeler and four-wheeler spots.
2. A vehicle can use only a spot of its category.
3. Reject a vehicle that is already parked.
4. Allocate the first available compatible spot.
5. Issue a ticket containing ticket ID, vehicle number, vehicle type, spot ID, and entry time.
6. On exit, validate the ticket, calculate the fee, free the spot, and invalidate the ticket.
7. Reject invalid or already-used tickets.
8. Allow a freed spot to be reused.

### Assumptions

- In-memory demo; data is lost when the process stops.
- Calls through the same ParkingLot instance are synchronized within one JVM.
- Fee is charged per started hour, with a minimum charge of one hour.
- The demo uses whole rupees (long) for simplicity. Production billing should define currency, tax, and rounding rules.

## 3. Identify classes from requirements

Extract nouns, then decide whether each needs its own data and responsibility.

| Candidate | Design choice | Responsibility |
|---|---|---|
| Vehicle | Class | Registration number and vehicle type |
| VehicleType | Enum | Two-wheeler and four-wheeler categories |
| ParkingSpot | Class | One physical spot and its current vehicle |
| ParkingTicket | Class | Parking session details and entry time |
| ParkingLot | Class | Owns spots and coordinates park/unpark |
| ParkingFeeStrategy | Interface | Contract for fee calculation |
| HourlyParkingFeeStrategy | Class | Calculates fee using hourly rates |
| ParkingFullException | Exception | No compatible spot is available |
| InvalidTicketException | Exception | Ticket is invalid or already used |

**Why no Bike and Car subclasses?** The current requirements only need a vehicle number and category. One Vehicle class plus VehicleType is simpler. Add subclasses only when categories have genuinely different data or behavior.

**Why no ParkingFloor?** The first version has one collection of spots. Add ParkingFloor when requirements include multiple floors or floor-level operations.

## 4. Class relationships

```text
              ParkingFeeStrategy
                       ^
                       |
           HourlyParkingFeeStrategy

Vehicle ----> ParkingTicket ----> ParkingSpot
                  ^
                  |
              ParkingLot
       (owns spots and active tickets)
```

- ParkingLot creates and owns ParkingSpot objects.
- ParkingSpot holds zero or one Vehicle.
- ParkingLot.park() creates a ParkingTicket after occupying a spot.
- ParkingLot.unpark() uses the ticket to find and release the spot.
- ParkingLot depends on the ParkingFeeStrategy interface, not one concrete pricing class.

## 5. Main flow

### A. Vehicle enters — park(vehicle)

1. Check that the vehicle is not already parked.
2. Find the first available spot whose supported type matches the vehicle.
3. If no compatible spot exists, throw ParkingFullException.
4. Occupy the spot.
5. Create a ticket with a unique ID, vehicle details, spot ID, and entry time.
6. Store the active ticket and return it.

### B. Vehicle exits — unpark(ticketId, feeStrategy)

1. Look up the ticket ID in the active-ticket map.
2. If it does not exist, reject it. This also prevents ticket reuse.
3. Find the spot recorded on the ticket and verify that it contains the same vehicle.
4. Ask the fee strategy to calculate the amount.
5. Vacate the spot and remove the ticket from active records.
6. Return the fee.

Fee calculation happens before releasing the spot. If fee calculation fails, the parking state remains unchanged.

## 6. Important design decisions

### Why does ParkingSpot store a Vehicle instead of an isEmpty boolean?

The vehicle reference already tells us whether the spot is occupied:
- parkedVehicle == null means empty.
- parkedVehicle != null means occupied.

Keeping both a boolean and a vehicle reference can create inconsistent states. Derive availability from the vehicle reference instead.

### Why does ParkingLot own the spots?

The lot allocates spots, tracks active tickets, and coordinates entry and exit. Keeping the spot collection inside ParkingLot makes ownership clear.

### Why does the ticket store spot ID and entry time?

The ticket connects the parking session to the exact spot and records when billing begins. On exit, the system can identify which spot to release and how long the vehicle stayed.

### Why use two maps?

- activeTicketsById provides O(1) average ticket lookup.
- activeTicketIdByVehicle provides O(1) average duplicate-vehicle validation.

A small demo could scan tickets instead, but maps make the intended lookups efficient and explicit.

### Why use ParkingFeeStrategy?

Different lots may use hourly, flat, weekend, or vehicle-specific pricing. ParkingLot should coordinate parking, not contain every pricing formula. Strategy lets us replace the fee rule without rewriting the parking workflow.

### Why not use Singleton for ParkingLot?

The domain may contain multiple parking locations, and Singleton introduces global state that makes testing and lifecycle management harder. Create a ParkingLot and pass it where needed. If an interviewer explicitly requires one process-wide instance, discuss a thread-safe Singleton as an implementation choice, not as a mandatory domain rule.

## 7. Design pattern: Strategy

**Problem:** Fee rules may change by vehicle type, duration, day, or parking policy. Putting every condition inside ParkingLot.unpark() makes the class harder to change.

**Solution:** ParkingFeeStrategy defines calculateFee(). HourlyParkingFeeStrategy is one implementation. ParkingLot receives the strategy and delegates fee calculation to it.

**Interview answer:** Strategy encapsulates a family of fee algorithms behind one interface. We can add weekend or flat-fee pricing without changing the parking workflow.

The first-available spot selection is deliberately a simple loop. If spot selection becomes complex (nearest lift, EV charger, accessible spot), introduce a separate SpotAllocationStrategy.

## 8. Complexity

Let S be the number of parking spots and T the number of active tickets.

| Operation | Complexity | Reason |
|---|---:|---|
| Find compatible free spot | O(S) | Scans spots in creation order |
| Park | O(S) | Spot scan dominates; map operations are O(1) average |
| Unpark by ticket ID | O(1) average | HashMap lookup and direct spot lookup |
| Check duplicate vehicle | O(1) average | HashMap lookup |
| Count available spots by type | O(S) | Scans all spots |

For a large lot, maintain available-spot collections per category to make allocation close to O(1), while handling concurrency and stale entries carefully.

## 9. Run locally

From the repository root:

```bash
cd LLD/ParkingLot
javac Main.java
java Main
```

Only the Java standard library is used.

## 10. Interview follow-up questions

### Q1. Why is ParkingLot not a Singleton?

The domain may contain multiple parking locations, and Singleton introduces global state that makes testing harder. Pass the required lot instance. If the interviewer explicitly requires one instance per process, explain a thread-safe Singleton, but do not add it without a requirement.

### Q2. How would you support multiple floors?

Introduce ParkingFloor. Each floor owns its spots and exposes available spots by vehicle type. ParkingLot owns a list of floors and asks each floor for a compatible spot. The ticket should store both floor ID and spot ID.

### Q3. How would you support SUVs, buses, and different spot sizes?

Replace the simple type match with a SpotSize/VehicleSize model and a compatibility rule such as spot.canFit(vehicle). For example, a large spot may fit a motorcycle or car, while a motorcycle-only spot cannot fit a car. Define clearly whether larger spots can be used by smaller vehicles.

### Q4. How would you find a spot near an elevator or entrance?

Introduce SpotAllocationStrategy, such as NearestEntranceStrategy or FirstAvailableStrategy. The strategy chooses among eligible spots. The final claim must still be atomic so two requests cannot reserve the same spot.

### Q5. What if two vehicles try to take the last spot at the same time?

In this example, park() is synchronized, so calls through the same ParkingLot instance execute one at a time in one JVM. The first request occupies the spot; the second sees no free spot. With multiple servers, synchronized is insufficient. Use a database transaction with a conditional update/row lock or another shared atomic reservation mechanism.

### Q6. What if a customer loses the ticket?

The current version rejects an unknown ticket. A real system could verify the vehicle registration, entry-camera record, or another proof of entry, then issue a controlled replacement ticket. Add an audit trail and require an authorized attendant; do not free a spot based only on an unverified vehicle number.

### Q7. How do you prevent a ticket from being used twice?

After successful exit, remove it from activeTicketsById. A second unpark request cannot find it and receives InvalidTicketException. In a persistent system, store ticket status (ACTIVE/CLOSED/LOST) and update it transactionally.

### Q8. How would you change pricing for weekends or night hours?

Add another ParkingFeeStrategy implementation, such as WeekendParkingFeeStrategy or TimeSlabParkingFeeStrategy. Inject the selected strategy. Avoid a large nested conditional inside ParkingLot.

### Q9. Should money be stored as double?

No. Floating-point arithmetic can introduce rounding errors. Use integer minor units (paise/cents) or BigDecimal, and define rounding and tax rules. This example uses whole rupees represented by long only to keep the first version easy to follow.

### Q10. What if payment fails during exit?

The demo calculates a fee but does not process payment. A real workflow should define whether the spot is released before or after payment, model payment status separately, make payment requests idempotent, and support attendant overrides.

### Q11. How would you avoid scanning all spots for every vehicle?

Maintain an available-spot collection per category (for example, a queue or ordered set). On park, remove the selected spot; on unpark, add it back. Protect updates so a spot cannot be allocated twice. The current O(S) scan is intentionally simpler for learning and small lots.

### Q12. How would you add reservations?

Introduce a reservation with expiry time and status. A reservation temporarily claims an eligible spot; expired reservations release it. Define whether reserved spots can be used by walk-ins and ensure expiry and arrival cannot race.

### Q13. How would you persist parking state?

Store spots, vehicles, tickets, and ticket status in a database. Use a transaction for spot allocation and ticket creation. Add unique constraints for active vehicle sessions and ticket IDs. On restart, rebuild availability from persisted active sessions rather than assuming every spot is empty.

## 11. Intentionally out of scope

- Multiple floors and parking locations.
- Spot reservations and expiry.
- EV charging and accessible/premium spots.
- Lost-ticket recovery and manual override.
- Payment gateway, receipts, tax, and refunds.
- Camera/ANPR integration and vehicle identity verification.
- Database persistence and distributed locking.
- Real-time display boards and notifications.

These are extension points for interview discussion; they are not implemented in this version.


---

## 12. Interview walkthrough: how to drive the discussion

Do not start by writing classes immediately. In an interview, first clarify the scope, state assumptions, identify the core use cases, and then design the smallest model that satisfies them.

### Step 1 — Clarify requirements

Ask the interviewer questions such as:

1. Is this one parking lot or a chain of parking lots?
2. Does the lot have multiple floors?
3. Which vehicle categories and spot sizes are supported?
4. Can a larger spot accommodate a smaller vehicle?
5. Is spot allocation first-available, nearest-to-entry, or based on another preference?
6. Do customers reserve spots in advance, or is it walk-in only?
7. Is payment part of this design? Which pricing rules apply?
8. Do we need multiple entry/exit gates and display boards?
9. Should the design support concurrent requests from multiple application servers?
10. Is persistence required, or is an in-memory machine-coding solution sufficient?

For this repository's first version, assume one lot, one process, two vehicle categories, first-compatible-spot allocation, ticket-based exit, and hourly pricing. Explicitly call out the omitted requirements instead of silently assuming they are implemented.

### Step 2 — Identify the main use cases

| Use case | Main responsibility |
|---|---|
| Park a vehicle | Find and claim a compatible spot; issue a ticket |
| Exit the lot | Validate ticket; calculate fee; release spot |
| Check availability | Count or list free spots by category/floor |
| Configure pricing | Select a fee policy |
| Handle a full lot | Reject parking cleanly |
| Handle invalid/reused ticket | Reject exit without changing occupancy |

### Step 3 — Explain the core entities

- **ParkingLot:** top-level coordinator; owns floors/spots and active sessions in the simple design.
- **ParkingFloor:** optional extension; groups spots and can expose floor-level availability.
- **ParkingSpot:** one physical space; knows its size/type and current occupancy.
- **Vehicle:** registration/identity and vehicle characteristics.
- **ParkingTicket:** one parking session, linking a vehicle to a spot and recording entry time.
- **ParkingFeeStrategy:** pricing contract; keeps pricing rules out of the lot workflow.
- **Payment:** optional separate concept for payment amount, status, method, and transaction reference.
- **EntryGate / ExitGate:** optional boundary objects for gate-specific operations; they should delegate core rules to services rather than duplicate them.

### Step 4 — Explain the important relationships

```text
ParkingLot
  ├── owns 1..* ParkingFloor (when multi-floor is required)
  │      └── owns 1..* ParkingSpot
  ├── coordinates active ParkingTicket sessions
  └── uses ParkingFeeStrategy

ParkingTicket
  ├── refers to one Vehicle
  └── refers to one ParkingSpot

ParkingSpot
  └── holds zero or one parked Vehicle
```

The current code deliberately skips ParkingFloor and Gate classes because its stated scope is a single-floor, in-memory exercise. Add them only when the requirements justify them.

### Step 5 — Describe the APIs before implementation

A reasonable service-level API for a larger version could be:

| API | Purpose |
|---|---|
| `park(vehicle, entryGateId)` | Allocate a spot and create a ticket |
| `unpark(ticketId, exitGateId)` | Validate the session, calculate fee, and close it |
| `getAvailability(floorId, vehicleType)` | Return available capacity |
| `getTicket(ticketId)` | Retrieve an active or historical ticket |
| `reserveSpot(request)` | Optional reservation flow |
| `calculateFee(ticketId, exitTime)` | Calculate the amount without completing exit |

These are design-level method ideas, not additional APIs implemented in Main.java.

---

## 13. Additional interview questions and model answers

The earlier questions cover the core design. The following questions help you handle deeper follow-ups. Try answering each one aloud before reading the suggested answer.

### Q14. What happens if two entry gates try to allocate the last available spot simultaneously?

**Answer:** The spot claim must be atomic. In the current in-memory example, `synchronized park()` serializes calls made through the same ParkingLot object in one JVM. In a multi-server deployment, that Java monitor is not shared. Use a database transaction with a row lock or conditional update, or another shared atomic reservation mechanism. Only the request that successfully claims the spot should receive a ticket.

### Q15. Is `synchronized` sufficient when the application runs on multiple servers?

**Answer:** No. Each server has its own JVM and its own object monitor. Server A can synchronize on its ParkingLot object while Server B synchronizes on a different object. Both may believe a spot is free. Shared state must be protected using a database transaction/constraint, distributed coordination, or a dedicated atomic allocation service.

### Q16. How would you model spot size and vehicle size?

**Answer:** Introduce ordered size concepts such as MOTORCYCLE, COMPACT, and LARGE. A compatibility rule answers whether a spot can fit a vehicle. Do not assume that enum equality is sufficient once a large spot may fit smaller vehicles. Also define allocation preference so smaller vehicles do not unnecessarily consume scarce large spots.

### Q17. Can one vehicle occupy more than one spot?

**Answer:** Usually one vehicle should have one active parking session, but oversized vehicles or special cases may require multiple adjacent spots. If supported, model a ticket/session as referencing a collection of spots and claim/release all of them atomically. Do not partially allocate two spots if the complete allocation cannot be made.

### Q18. How would you prevent a large vehicle from taking a spot needed by a smaller vehicle?

**Answer:** Define an allocation policy, not just a compatibility check. For example, prefer the smallest compatible spot first, preserving larger spots for vehicles that need them. This policy can be encapsulated in a SpotAllocationStrategy.

### Q19. What if the fee calculation succeeds but payment fails?

**Answer:** Fee calculation and payment are different responsibilities. Model a payment attempt with states such as PENDING, SUCCESS, and FAILED. Define whether the vehicle may exit before payment, whether an attendant can override, and how retries work. Make payment requests idempotent so retrying does not charge the customer twice. Do not mark a payment successful merely because a fee was calculated.

### Q20. What if the application crashes after occupying a spot but before returning the ticket?

**Answer:** In-memory state is not sufficient for a production system. Persist the spot claim and ticket creation in one database transaction so both commit or neither commits. Add a unique ticket ID and constraints that prevent multiple active sessions from claiming the same spot. A recovery process can reconcile persisted active sessions after restart.

### Q21. What if a customer sends the exit request twice?

**Answer:** Make exit idempotent. The first successful request closes the active ticket. A later request should return the already-closed result or a clear invalid/already-closed response without freeing the spot again or charging again. In a distributed API, use a ticket status transition guarded by a conditional update and, where needed, an idempotency key.

### Q22. How would you design the database tables?

**Answer:** A reasonable starting point is:
- `parking_lot(id, name)`
- `parking_floor(id, lot_id, floor_number)`
- `parking_spot(id, floor_id, spot_code, spot_size, status)`
- `vehicle(id, registration_number, vehicle_type)`
- `parking_ticket(id, vehicle_id, spot_id, entry_time, exit_time, status)`
- `payment(id, ticket_id, amount, status, provider_reference)`

Add appropriate foreign keys and indexes. Enforce one active ticket per spot and, if required, one active ticket per vehicle using database constraints or transactionally maintained state. The exact schema depends on the database and how active status is represented.

### Q23. How would you make ticket IDs unique across multiple servers?

**Answer:** A process-local integer is not safe across servers or restarts. Use a database-generated identity, UUID/ULID, or a distributed ID-generation scheme. The ID must be unique across the deployment, not merely inside one ParkingLot object.

### Q24. How would you support multiple parking lots in different locations?

**Answer:** Introduce ParkingLot as a first-class entity identified by lotId. Each lot owns its floors and spots. Requests must identify the lot, and allocation should happen only within that lot. Avoid a global Singleton that stores all parking state.

### Q25. How would you show live availability on a display board?

**Answer:** Maintain availability by lot, floor, and vehicle category. Update it when a spot is successfully claimed or released. For a simple system, query the database. For high traffic, publish occupancy events and maintain a cache/read model. Treat the display as eventually consistent; the actual spot claim must still be validated atomically.

### Q26. How would you add EV charging spots?

**Answer:** Model charging capability as a spot attribute or capability, and include vehicle charging requirements in compatibility. Add charger status and charging-session concepts if billing depends on energy usage. Avoid making every spot a special subclass if a few composable attributes are enough.

### Q27. How would you test the design?

**Answer:** Cover normal and boundary cases:
1. A compatible vehicle receives a free spot and ticket.
2. An incompatible vehicle cannot take that spot.
3. A full category rejects another vehicle.
4. A vehicle cannot be parked twice.
5. A valid ticket releases the correct spot.
6. An invalid or reused ticket does not release a spot.
7. A freed spot can be reused.
8. Fee calculation handles zero duration, partial hours, exact hours, and invalid exit times.
9. Concurrent attempts for the last spot result in only one successful allocation.
10. Fee or payment failure does not leave the system in an inconsistent state.

### Q28. What are the likely bottlenecks as the parking lot grows?

**Answer:** The linear scan in `findAvailableSpot()` is O(S), where S is the number of spots. Maintain an ordered collection of available spots by category/size/floor to reduce lookup cost. In a multi-server system, ensure the collection is only an optimization; the final claim must be validated against shared authoritative state. Availability counters and display boards can be cached, but should not decide the final allocation.

### Q29. Should the parking fee be calculated inside ParkingTicket?

**Answer:** No. A ticket records a parking session; it should not own pricing policy. The fee strategy calculates the amount from ticket details and exit time. This separation allows pricing changes without changing the ticket model.

### Q30. Why use composition instead of creating separate classes such as BikeSpot and CarSpot?

**Answer:** If spots differ only by supported size/type, one ParkingSpot class with attributes and a compatibility rule avoids duplicated code. Separate subclasses make sense only when a spot category has genuinely different behavior or data, such as a charging spot with charger operations.

---

## 14. Common interviewer evaluation checklist

Before saying the design is complete, verify that you can explain:

- [ ] Functional requirements and explicit assumptions.
- [ ] Core entities, responsibilities, and relationships.
- [ ] Entry and exit flows.
- [ ] Spot compatibility and allocation policy.
- [ ] Ticket lifecycle and duplicate-use prevention.
- [ ] Pricing strategy and money representation.
- [ ] Full-lot and invalid-ticket behavior.
- [ ] Same-JVM concurrency versus multi-server concurrency.
- [ ] Database transaction and uniqueness constraints.
- [ ] Extension points: floors, gates, reservations, EV charging, and payments.
- [ ] Complexity of allocation and ways to optimize it.
- [ ] Unit tests and concurrency tests.

## 15. A good 30-minute interview approach

| Time | What to do |
|---|---|
| 0–5 min | Clarify requirements, assumptions, and scope |
| 5–10 min | Identify entities, responsibilities, and relationships |
| 10–20 min | Implement core park/unpark flow and fee strategy |
| 20–25 min | Discuss concurrency, persistence, and failure cases |
| 25–30 min | Discuss extensibility, trade-offs, complexity, and tests |

**Interview tip:** Do not add every possible class at the beginning. Start with the smallest correct design, explain why it meets the agreed requirements, and introduce abstractions such as ParkingFloor, SpotAllocationStrategy, Payment, and Gate only when a requirement calls for them.
