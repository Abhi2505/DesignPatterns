# Parking Lot — Multi-Floor LLD (Interview-Oriented)

A Java machine-coding / low-level-design example for a mall or airport parking lot. A vehicle enters through one of several gates, receives the smallest compatible spot (lowest floor first among equally sized spots), gets a ticket, and pays an hourly fee when exiting.

This design focuses on the topics interviewers commonly explore: object modelling, spot compatibility, allocation strategy, concurrent gates, ticket lifecycle, exception handling, and the boundary between in-process concurrency and distributed systems.

## 1. Requirements clarification

A good interview starts with questions, not classes. State assumptions before coding.

| Ask the interviewer | Assumption in this version |
|---|---|
| How many floors? | Multiple floors; each spot stores its floor number. |
| Which spot sizes? | SMALL, MEDIUM, LARGE. |
| Which vehicle types? | BIKE, CAR, TRUCK. |
| What fits where? | Bike: small/medium/large; car: medium/large; truck: large only. |
| Which spot does a vehicle get? | Smallest compatible size first; lowest floor number next; spot ID breaks ties. |
| Can multiple gates operate simultaneously? | Yes. Multiple threads may call park/exit at the same time in one JVM. |
| How is parking charged? | Hourly rate depends on vehicle type; every started hour is charged, minimum one hour. |
| What if the lot is full or a ticket is invalid? | Throw a clear domain exception carrying an HTTP status. |
| Payments, reservations, valet? | Out of scope and not implemented. |
| Multiple application servers? | Discussed as a production extension; in-memory CAS is not distributed coordination. |

### Exact allocation interpretation

“Smallest that fits, then lowest floor” is implemented as:

1. Prefer the smallest compatible spot size.
2. Among spots of that size, choose the lowest floor number.
3. If still tied, choose the spot with the lexicographically smaller ID.
4. If no spot of the preferred size is free, try the next compatible size.

For example, a car prefers a MEDIUM spot over a LARGE spot, even if the large spot is on a closer floor. If all medium spots are occupied, it can use a large spot.

This is an explicit, simple policy choice. It does not depend on which entry gate the vehicle uses.

## 2. Core use cases

### Vehicle entry
1. Validate the vehicle and check whether an active ticket already exists for its plate.
2. Search the active tickets for a matching normalized vehicle number; reject duplicates.
3. Collect currently free spots that fit the vehicle.
4. Ask SpotStrategy to choose the best candidate.
5. Atomically claim the chosen spot using compare-and-set (CAS).
6. Create and return a ticket and store it in openTickets.

### Vehicle exit
1. Find the active ticket.
2. Calculate the fee using the pricing strategy.
3. Atomically remove the ticket from active tickets. Only one concurrent exit request can win.
4. Free the exact spot associated with the ticket.
5. Reject a second use of the same ticket.

## 3. Class responsibilities

| Class / enum | Responsibility |
|---|---|
| SpotSize | Ordered physical spot sizes: SMALL, MEDIUM, LARGE. |
| VehicleType | Vehicle category, compatible spot sizes, and hourly rate in paise. |
| Vehicle | Plate number and vehicle type. |
| ParkingSpot | Spot ID, floor, size, and atomic occupancy state. |
| Ticket | Immutable details of one parking session. |
| ParkingException | Base domain exception with HTTP status metadata. |
| InvalidInputException | Invalid plate, ticket input, floor, or time (400). |
| TicketNotFoundException | No active ticket exists (404). |
| ParkingConflictException | Duplicate active vehicle (409). |
| ParkingLotFullException | No compatible spot available (409). |
| SpotStrategy | Contract for selecting a spot. |
| SmallestFitLowestFloorStrategy | Smallest compatible size, then lowest floor. |
| ParkingFeeStrategy | Contract for fee calculation. |
| HourlyParkingFeeStrategy | Charges each started hour at the vehicle's rate. |
| ParkingLot | Coordinates allocation, active tickets, entry, exit, and availability. |
| Main | Demonstrates normal parking, exit, duplicate ticket rejection, and a concurrent last-spot race. |

### Relationship sketch

~~~text
ParkingLot
  ├── has many ParkingSpot
  ├── uses SpotStrategy
  ├── uses ParkingFeeStrategy (on exit)
  └── tracks active Ticket records (also used to check duplicate vehicle plates)

VehicleType
  ├── knows compatible SpotSize values
  └── knows hourly rate

Ticket
  ├── refers to one Vehicle (plate + type snapshot)
  └── refers to one ParkingSpot

ParkingSpot
  └── atomically holds zero or one Vehicle
~~~

A separate ParkingFloor class is not necessary for this compact version: each spot has a floor number and the lot searches across them. If floors gain their own behavior—availability boards, closures, access rules, or maintenance—introduce ParkingFloor to own its spots.

EntryGate and ExitGate are also omitted as classes. The floor number is passed into park(...). In a larger application, gate objects/controllers can call the parking service without owning allocation rules.

## 4. Important code decisions

### Why are SpotSize and VehicleType separate enums?
SpotSize describes the physical space, while VehicleType describes the vehicle and its compatibility requirements. Compatibility belongs in a clear rule between the two. This avoids confusing a vehicle category with a physical capacity.

### Why is the compatibility list ordered?
The list represents preference, not just a yes/no set:
- Bike: SMALL, then MEDIUM, then LARGE.
- Car: MEDIUM, then LARGE.
- Truck: LARGE.

The fit preference lets the strategy compare compatible sizes without hardcoding conditions for every vehicle type.

### Why use SpotStrategy?
Spot selection is a policy that may change: smallest-fit-lowest-floor, nearest entrance, EV charger first, or accessible spot first. Strategy makes it possible to replace the allocation algorithm without rewriting the park/unpark workflow.

### Why use AtomicReference in ParkingSpot?
A plain check-then-set is unsafe:

~~~java
if (spot.isFree()) {
    spot.park(vehicle);
}
~~~

Two threads can both observe the spot as free before either parks.

Instead, compareAndSet(null, vehicle) performs the check and state transition atomically. Only one thread can change the reference from null to its vehicle. A losing gate tries another candidate.

Important: isFree() is only used to build a candidate list. It is not the final ownership decision. tryPark() is the final atomic claim.

### Why use only openTickets for active parking records?
The simplified version keeps one map keyed by ticket ID. To check for a duplicate vehicle, park() searches the active ticket values for the same plate. This avoids maintaining a second map with duplicate information. Because the duplicate check and ticket creation must not race inside this single-JVM example, park() is synchronized. This is simpler but serializes entry operations. A production multi-server system should enforce one active ticket per vehicle in the shared database.

### Why use ConcurrentHashMap for active tickets?
Ticket lookups and removals can happen from multiple exit gates. Conditional removal is atomic, so only one concurrent exit can close a given active ticket.

### Why use UUID ticket IDs?
A process-local integer can collide after restart or across application servers. UUIDs are a simple choice for unique ticket identifiers. A production system could use database-generated IDs or ULIDs as well.

### Why do exceptions carry HTTP status codes?
The domain layer communicates the kind of failure: invalid input is 400, missing/closed ticket is 404, and state conflicts/full lot are 409. A Spring REST controller advice can map these exceptions to HTTP responses. This is a plain Java example; it does not include Spring controllers or RestControllerAdvice.

### Why store money as paise in a long?
Floating-point types such as double can introduce rounding errors. Use integer minor units or BigDecimal in production. Rates in VehicleType are paise per hour.

### Why not use Singleton?
A parking system can manage multiple physical lots. A global singleton makes testing and lifecycle management harder. Create the required ParkingLot instance and inject/pass it to the relevant service.

## 5. Concurrency: the interview-critical part

| Situation | Risk | Handling in this code | Important limitation |
|---|---|---|---|
| Two entry gates want the same spot | Both observe it as free | AtomicReference.compareAndSet lets only one claim it | CAS protects only this JVM |
| Entry and exit overlap | A spot is being freed while another request allocates | tryPark and tryFree perform atomic state transitions | Availability counts are snapshots |
| Duplicate requests for the same vehicle | Two active tickets for one plate | Synchronized park() checks openTickets before creating a ticket | This serializes entry calls in this single-JVM example |
| Same ticket reaches two exit gates | Two exits free/charge the same session | Conditional ticket removal lets only one request close it | Payment needs its own idempotency |
| Multiple application servers share one lot | Each server has its own in-memory CAS state | Move the final claim to shared authoritative storage | A local Java lock/CAS cannot coordinate servers |

### Why is park() synchronized in this simplified version?
We use only openTickets, so duplicate-vehicle detection requires checking ticket values before inserting a new ticket. Synchronizing park() makes that check-and-create sequence safe against concurrent park calls in this one JVM. The trade-off is that entry calls are serialized, even when they target different spots. A more scalable design can use a second plate-to-ticket index, or enforce uniqueness in a shared database in production.

### What if there are multiple servers?
The current code is an in-memory, single-process implementation. If Server A and Server B each have their own copy of ParkingSpot, each process can successfully CAS its own copy. That can allocate the same logical spot twice.

For a multi-server deployment, the database (or another shared coordinator) must decide who owns the spot. One possible SQL approach is:

~~~sql
UPDATE parking_spot
SET occupied_by = :plate,
    status = 'OCCUPIED'
WHERE spot_id = :spotId
  AND status = 'FREE';
~~~

If the update affects one row, the caller claimed the spot. If it affects zero rows, another request won or the spot was not free. Ticket creation and spot claim should be committed in the same database transaction.

A row lock (SELECT FOR UPDATE) is another option. A Redis lock may help coordinate work, but the database should still enforce authoritative state with constraints/conditional updates. A local synchronized block or CAS does not protect multiple servers.

## 6. Complexity

Let S be the total number of spots and T the number of active tickets.

| Operation | Complexity | Explanation |
|---|---:|---|
| Build free compatible candidates | O(S) | Scans all spots |
| Choose best candidate | O(S) | min is a linear reduction; it does not sort the list |
| Overall spot selection | O(S) | Candidate scan plus minimum selection |
| Ticket lookup | O(1) average | ConcurrentHashMap |
| Conditional ticket removal | O(1) average | ConcurrentHashMap |
| Count free spots | O(S) | Scans all spots |

For a very large lot, maintain ordered available-spot structures per size/floor to reduce search time. Treat those structures as an optimization; the final spot claim must remain atomic.

## 7. Run locally

From the repository root:

~~~bash
cd LLD/ParkingLot
javac Main.java
java Main
~~~

Only the Java standard library is used. The concurrent last-spot demonstration has nondeterministic thread ordering, but exactly one of its two requests should park successfully.

## 8. Interview questions and model answers

Try answering each question aloud before reading the suggested answer.

### Q1. How do you clarify the Parking Lot requirements?
**Answer:** Ask about floors, vehicle types, spot sizes, compatibility, allocation preference, number of gates, concurrency, fee rules, ticket lifecycle, persistence, and out-of-scope features such as reservations and payments. State assumptions before coding.

### Q2. Why are SpotSize and VehicleType separate enums?
**Answer:** SpotSize describes the physical space, while VehicleType describes the vehicle. Compatibility is a rule between the two. This avoids confusing vehicle category with physical capacity.

### Q3. How does a bike, car, and truck fit?
**Answer:** In this version, a bike can use small, medium, or large; a car can use medium or large; a truck can use large only. Compatibility is declared in VehicleType and can be changed if the interviewer specifies different rules.

### Q4. A car can use medium or large. Which does it get?
**Answer:** The strategy prefers the smallest compatible size, so medium is selected first. If all medium spots are occupied, it can use a large spot. Among spots of the selected size, it chooses the lowest floor number.

### Q5. Why does this strategy not need the entry gate or entry floor?
**Answer:** Our agreed rule is to choose the smallest compatible spot, then the lowest floor number, then the lowest spot ID. Since the rule does not depend on the vehicle's entry point, the strategy does not need gate information.

### Q6. Why extract SpotStrategy?
**Answer:** Allocation rules change independently from the park/unpark workflow. Strategy makes it possible to replace smallest-fit-lowest-floor with another policy, EV-first, or another policy without rewriting ParkingLot.

### Q7. Two gates see the same spot as free. How do you prevent double allocation?
**Answer:** A free check alone is not enough because both threads may observe the spot before either claims it. compareAndSet(null, vehicle) atomically changes the spot from free to occupied. Only one thread succeeds; the loser chooses another candidate.

### Q8. Why not just use a volatile boolean for spot availability?
**Answer:** volatile makes reads and writes visible across threads, but it does not make a compound check-then-set operation atomic. Two threads can both read true and then both write false. CAS combines the check and update into one atomic operation.

### Q9. Why not synchronize the whole park method?
**Answer:** It is correct within one JVM, but it serializes all park calls through that object. Per-spot CAS allows two threads to claim different spots concurrently. For a simple design, synchronized is a valid alternative; explain the throughput and simplicity trade-off.

### Q10. Does AtomicReference solve concurrency across multiple application servers?
**Answer:** No. Each JVM has its own AtomicReference. Two servers can each claim their local copy. For multiple servers, use a shared database transaction/conditional update or another shared atomic coordinator, with a database constraint as a final guard.

### Q11. What happens if the selected spot is claimed before this thread reaches tryPark()?
**Answer:** tryPark() returns false because CAS expected a null reference but found an occupied spot. The request recalculates the free candidate list and tries again. The earlier isFree() result is only a snapshot.

### Q12. Why is park() synchronized in this simplified version?
**Answer:** Because we use only openTickets, the code checks existing ticket values for the same plate before inserting a new ticket. Synchronizing park() prevents two concurrent entry requests from both passing that check in this single JVM. This is simple but serializes entry operations.

### Q13. What if the lot is full?
**Answer:** Throw ParkingLotFullException. The example maps it to HTTP 409 Conflict because the requested allocation cannot be completed in the current lot state. The API layer can translate the exception into a consistent error response.

### Q14. Why are exceptions associated with HTTP status codes?
**Answer:** It makes the intended API mapping explicit: invalid input is 400, missing/closed ticket is 404, and state conflicts/full lot are 409. In Spring, RestControllerAdvice can map these domain exceptions to response bodies. The core LLD should not depend on Spring.

### Q15. How do you prevent a ticket from being used twice?
**Answer:** On exit, retrieve the ticket and use conditional map removal. Only one exit request can successfully remove that exact ticket. A later request finds no active ticket and receives TicketNotFoundException. A persistent system should use an atomic ACTIVE-to-CLOSED status transition.

### Q16. What if two exit gates process the same ticket concurrently?
**Answer:** Both may initially read the ticket, but only one can successfully remove that exact ticket. The winner frees the spot. The loser gets a not-found/already-closed response and must not free the spot again.

### Q17. Why calculate the fee before removing the ticket?
**Answer:** If fee calculation fails because the exit time is invalid or the pricing strategy throws, the active ticket and occupied spot remain unchanged. Once calculation succeeds, conditional ticket removal chooses the one exit request allowed to complete.

### Q18. What if payment fails?
**Answer:** Payment is out of scope here. In a fuller design, fee calculation and payment should be separate. Model payment status, make payment calls idempotent, define whether the spot is released before or after successful payment, and provide an attendant/manual recovery path.

### Q19. How is the fee calculated?
**Answer:** The rate is selected by VehicleType. Duration is rounded up to the next started hour, with a minimum of one hour. For example, 61 minutes is billed as two hours. Rates are stored in paise as long values.

### Q20. Why use long paise instead of double?
**Answer:** Binary floating-point can represent some decimal fractions imprecisely. Integer minor units or BigDecimal are safer for money. The example uses long paise; production billing must also define taxes, discounts, and rounding.

### Q21. How would you add weekend or night pricing?
**Answer:** Add another ParkingFeeStrategy implementation and inject/select it based on the lot's pricing configuration. ParkingLot should not contain a growing chain of pricing-specific conditions.

### Q22. Why store the spot reference in Ticket?
**Answer:** It lets exit identify the exact spot associated with the parking session without scanning all spots. In a database-backed system, store stable spot and lot IDs rather than relying on an in-memory object reference.

### Q23. What if the application crashes after claiming the spot but before returning the ticket?
**Answer:** In-memory state is not crash-safe. In production, create the spot claim and ticket in one database transaction. Both should commit or roll back together. On restart, reconstruct availability from persisted active tickets/spot status.

### Q24. How would you design the database tables?
**Answer:** Start with parking_lot, parking_floor, parking_spot, vehicle, parking_ticket, and optionally payment. Add foreign keys and indexes. Enforce unique spot IDs, unique ticket IDs, one active ticket per spot, and one active ticket per vehicle using suitable constraints or transactional updates.

### Q25. How would you support reservations?
**Answer:** Add a Reservation entity with a spot, vehicle/request details, expiry time, and status. A reservation temporarily claims capacity. Define how expiry races with vehicle arrival and make reservation-to-ticket conversion atomic. Reservations are not implemented here.

### Q26. How would you add EV charging or accessible spots?
**Answer:** Add capabilities/attributes to spots and requirements to vehicles or parking requests. Use a strategy to select eligible spots. Add charger state and charging sessions if charging usage must be billed. Avoid subclasses unless the spot type has genuinely different behavior.

### Q27. How would you support multiple parking lots?
**Answer:** Give each lot a stable lot ID and make floors/spots belong to that lot. Route an entry request to the selected lot, then allocate only within that lot. Do not use a global singleton to represent every lot.

### Q28. How would you optimize allocation for a huge parking lot?
**Answer:** Maintain available spots in ordered sets or queues grouped by spot size and floor. This reduces repeated full scans. The data structure is an optimization only: a final atomic claim is still required, and stale candidates must be safely discarded.

### Q29. How would you test concurrent entry?
**Answer:** Create one free spot and start two threads behind a CountDownLatch so they race together. Assert that exactly one gets a ticket and the other receives a full-lot/conflict result. Repeat the test many times. Also test different spots to ensure independent claims can proceed concurrently.

### Q30. What is the difference between row-level locking and CAS?
**Answer:** CAS atomically changes an in-memory reference in one process. A database row lock coordinates transactions through the database and can protect shared data across application servers. They solve related race conditions at different scopes.

### Q31. Can Redis locking alone guarantee correct spot allocation?
**Answer:** A correctly designed distributed lock can coordinate clients, but lease expiry, network partitions, and stale lock holders need consideration. Keep the database as the authoritative state and enforce the spot claim with a transaction/conditional update or constraint. Redis can help, but should not be the only correctness guard.

### Q32. Why is the current freeSpots count not a reservation guarantee?
**Answer:** It is a snapshot. Another gate can claim a spot immediately after the count is returned. Availability is useful for display, but allocation must independently attempt an atomic claim.

### Q33. What would you change for physical nearest-spot selection?
**Answer:** Store coordinates or a distance from each gate to each spot, or model a route graph if walking paths matter. The strategy should compare actual distance. Floor difference is only a simplified proxy.

### Q34. Why is a separate ParkingFloor class optional here?
**Answer:** The current requirement only needs each spot's floor number to choose the lowest floor. If floors gain their own behavior—availability boards, closures, access rules, or maintenance—ParkingFloor should own and manage its spots.

### Q35. What are the limitations of this in-memory implementation?
**Answer:** It does not survive process restart, does not coordinate multiple JVMs, does not implement real payment, reservation, or lost-ticket flows, and uses a linear spot scan. It is a focused interview implementation, not a complete production parking platform.

## 9. Interview checklist

- [ ] Explain how requirements lead to classes and enums.
- [ ] Explain why SpotSize and VehicleType are different.
- [ ] Explain fit rules for bikes, cars, and trucks.
- [ ] Explain smallest-fit and lowest-floor priorities.
- [ ] Explain why spot allocation needs an atomic claim.
- [ ] Explain why volatile alone is not enough.
- [ ] Explain why local CAS/locks cannot coordinate multiple servers.
- [ ] Explain duplicate vehicle entry and duplicate ticket exit prevention.
- [ ] Explain started-hour billing and integer money.
- [ ] Explain domain exceptions and HTTP response mapping.
- [ ] Explain what must be persisted transactionally in production.
- [ ] Explain how to test the last-spot race.

## 10. A practical 30-minute interview plan

| Time | Focus |
|---|---|
| 0–5 minutes | Clarify floors, spot sizes, vehicle types, gates, pricing, and exclusions |
| 5–10 minutes | Identify entities, enums, responsibilities, and relationships |
| 10–18 minutes | Implement compatibility, spot strategy, ticket, and fee strategy |
| 18–24 minutes | Implement park/exit and explain concurrent gate handling |
| 24–30 minutes | Discuss multi-server persistence, failure cases, complexity, and tests |

**Interview advice:** Start with the agreed scope. Do not add payment, reservation, valet, or every possible design pattern when the interviewer has excluded them. Explain the atomicity boundary clearly: in-memory CAS is suitable for competing threads in one JVM; a shared database transaction is needed when multiple application servers own the same parking state.


## 11. Company-style concurrency interview drills

The most important follow-ups in a multi-gate parking lot are not just about choosing a data structure. Interviewers want to know exactly where the atomicity boundary is and what protects the system when requests arrive together.

| Interview scenario | What can go wrong? | This design / production answer | Why not the alternative? |
|---|---|---|---|
| Two cars at two entry gates want the same spot | Both read FREE and both attempt to park | In one JVM, `ParkingSpot.tryPark()` uses `compareAndSet(null, vehicle)`. Exactly one caller changes the spot state; the loser chooses again. | A `volatile` flag gives visibility, not atomic check-then-set. A single lock around the whole lot works but serializes unrelated spot allocations. |
| One entry gate and many spots; an exit happens at the same time | An exit frees a spot while entry is selecting a candidate | Entry still makes the final decision through the spot's CAS. Exit releases the exact occupied spot with a conditional CAS. | “Only one entry gate, so no locking” is incorrect: exit requests and other threads can still overlap. |
| Duplicate requests for the same vehicle | Two tickets could be created for one plate | Synchronized `park()` checks `openTickets` before creating a ticket. | A check followed by insert is a race unless protected; this version serializes entry calls. |
| Same ticket reaches two exit gates | Both requests could charge and free the same session | Conditional `openTickets.remove(ticketId, ticket)` allows only one exit request to close the ticket. | A separate `containsKey()` check followed by `remove()` is not atomic. |
| Gates run on several application servers | Each JVM has its own AtomicReference and can claim its local copy | Use a shared database transaction and conditional update for the authoritative spot row. Create the ticket in the same transaction. | A Java lock or CAS protects only one process. Redis can coordinate, but should not replace the database's authoritative constraint/update. |
| A read replica is behind the primary | A server sees a spot as free even though it was just claimed | Use the primary (or another strongly consistent authority) for the final reservation; treat replica availability as display-only. | A stale read must never be the final proof that a spot is available. |
| The interviewer asks for pessimistic locking | They want one transaction to serialize claims to a row | Use `SELECT ... FOR UPDATE`, validate the spot is free, update it, create the ticket, and commit. | This is correct but makes contenders wait. CAS/conditional update can offer more concurrency depending on the workload and database. |
| The interviewer asks for optimistic locking | They want conflicts detected at write time | Add a version column and update with `WHERE spot_id = ? AND version = ?`; treat zero updated rows as a conflict and re-read/revalidate if retrying. | A version check is not the same as a lock held throughout business processing. |

### Example: database-backed spot claim across servers

For a multi-server deployment, the final decision should be made by the shared database. A conditional update is one simple option:

```sql
UPDATE parking_spot
SET occupied_by = :plate,
    status = 'OCCUPIED'
WHERE spot_id = :spotId
  AND status = 'FREE';
```

- **One row updated:** this transaction claimed the spot.
- **Zero rows updated:** another request already claimed it, or it was not free.
- Insert the active ticket in the same transaction. If ticket creation fails, roll back the spot claim too.
- Add database constraints for invariants such as one active ticket per spot and one active ticket per vehicle. The exact constraint design depends on the database.

### Be precise when explaining “atomic”

There are three different scopes:

1. **One Java object / one JVM:** `AtomicReference.compareAndSet()` or a Java lock coordinates threads in that process.
2. **One shared relational database:** a transaction, row lock, conditional update, and constraints coordinate application servers that use that database.
3. **Multiple independent writable primaries:** if the same logical spot can be written independently on more than one primary, local row locks do not coordinate those primaries. Route each spot to one authoritative shard/primary, or introduce a distributed consistency/conflict-resolution design.

Do not say that “two primary databases always mean two shards.” Two primaries may be separate shards with disjoint data, or they may both accept writes to replicated copies of the same data. Those are different architectures.

### Interviewer follow-up: why not use only a distributed Redis lock?

A Redis lock can reduce contention or coordinate workers, but correctness must account for lock expiry, network delays, retries, and stale lock holders. Keep the database as the source of truth and make the spot claim conditional on its current state. If a lock is used, use a well-defined lease/ownership token and still enforce the database invariant.

### A concise answer to memorize

“In this simplified single-JVM version, I keep active tickets in one map and synchronize park() so duplicate vehicle checks and ticket creation cannot race. Each spot also uses compare-and-set for its FREE-to-OCCUPIED transition. For multiple application servers, these in-memory mechanisms are insufficient; I move the final claim and active-ticket uniqueness checks into a shared database transaction, with suitable database constraints.”
