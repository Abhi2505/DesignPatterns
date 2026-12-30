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
