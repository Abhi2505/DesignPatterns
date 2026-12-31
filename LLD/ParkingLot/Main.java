import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;

/*
 * PARKING LOT - MULTI-FLOOR, INTERVIEW-ORIENTED LOW LEVEL DESIGN
 *
 * Read the classes in this order:
 *   1. SpotSize and VehicleType: define compatibility.
 *   2. Vehicle: represents the vehicle entering the lot.
 *   3. ParkingSpot: owns the atomic occupied/free state.
 *   4. Ticket: records one parking session.
 *   5. ParkingException hierarchy: clear domain failures and HTTP status.
 *   6. SpotStrategy / SmallestFitNearestStrategy: allocation policy.
 *   7. ParkingFeeStrategy / HourlyParkingFeeStrategy: pricing policy.
 *   8. ParkingLot: coordinates entry, exit, tickets, and spot allocation.
 *   9. Main: runnable example, including concurrent entry attempts.
 *
 * Scope:
 *   - Multiple floors and entry/exit gates.
 *   - Bikes, cars, and trucks; small, medium, and large spots.
 *   - Allocation priority: smallest compatible size first, then nearest floor
 *     to the entry gate among spots of that preferred size, then spot ID.
 *   - Multiple entry threads in ONE JVM.
 *   - Hourly pricing by vehicle type; every started hour is charged.
 *   - Invalid input, full lot, duplicate vehicle, and invalid/reused ticket errors.
 *
 * Important production boundary:
 *   AtomicReference.compareAndSet() protects a spot only inside this JVM.
 *   If multiple application servers share the parking lot, move the final
 *   claim to a database transaction/conditional UPDATE (or equivalent shared
 *   atomic coordinator). A Java lock/CAS in one server cannot protect another.
 *
 * Run:
 *   javac Main.java
 *   java Main
 */

// Spot capacity is ordered from smallest to largest.
enum SpotSize {
    SMALL,
    MEDIUM,
    LARGE
}

/*
 * VehicleType owns the compatibility rule and hourly rate.
 * The fits list is deliberately ordered smallest-first. Adding another
 * vehicle category is normally one enum entry plus its rate and fit order.
 *
 * Rates are in paise to avoid floating-point money calculations.
 */
enum VehicleType {
    BIKE(List.of(SpotSize.SMALL, SpotSize.MEDIUM, SpotSize.LARGE), 2_000L),
    CAR(List.of(SpotSize.MEDIUM, SpotSize.LARGE), 5_000L),
    TRUCK(List.of(SpotSize.LARGE), 10_000L);

    private final List<SpotSize> compatibleSpotSizes;
    private final long ratePerHourPaise;

    VehicleType(List<SpotSize> compatibleSpotSizes, long ratePerHourPaise) {
        this.compatibleSpotSizes = compatibleSpotSizes;
        this.ratePerHourPaise = ratePerHourPaise;
    }

    boolean canFitIn(SpotSize spotSize) {
        return compatibleSpotSizes.contains(spotSize);
    }

    // Lower index means a better/smaller fit for this vehicle.
    int fitPreference(SpotSize spotSize) {
        return compatibleSpotSizes.indexOf(spotSize);
    }

    long getRatePerHourPaise() {
        return ratePerHourPaise;
    }
}

// Vehicle contains identity and type; it does not decide where to park.
class Vehicle {
    private final String plateNumber;
    private final VehicleType type;

    Vehicle(String plateNumber, VehicleType type) {
        if (plateNumber == null || plateNumber.isBlank()) {
            throw new InvalidInputException("Vehicle plate number is required");
        }
        this.plateNumber = plateNumber.trim().toUpperCase();
        this.type = Objects.requireNonNull(type, "Vehicle type is required");
    }

    String getPlateNumber() {
        return plateNumber;
    }

    VehicleType getType() {
        return type;
    }
}

/*
 * One physical spot on one floor.
 *
 * AtomicReference makes the transition FREE -> OCCUPIED atomic. If two gates
 * race for this same spot, only one compareAndSet(null, vehicle) succeeds.
 * The losing request must try another spot.
 */
class ParkingSpot {
    private final String id;
    private final int floorNumber;
    private final SpotSize size;
    private final AtomicReference<Vehicle> parkedVehicle = new AtomicReference<>();

    ParkingSpot(String id, int floorNumber, SpotSize size) {
        if (id == null || id.isBlank()) {
            throw new InvalidInputException("Spot ID is required");
        }
        if (floorNumber < 0) {
            throw new InvalidInputException("Floor number cannot be negative");
        }
        this.id = id;
        this.floorNumber = floorNumber;
        this.size = Objects.requireNonNull(size, "Spot size is required");
    }

    String getId() {
        return id;
    }

    int getFloorNumber() {
        return floorNumber;
    }

    SpotSize getSize() {
        return size;
    }

    boolean isFree() {
        return parkedVehicle.get() == null;
    }

    boolean canFit(Vehicle vehicle) {
        return vehicle != null && vehicle.getType().canFitIn(size);
    }

    // Atomic claim: exactly one concurrent caller can change null to a vehicle.
    boolean tryPark(Vehicle vehicle) {
        return canFit(vehicle) && parkedVehicle.compareAndSet(null, vehicle);
    }

    // Release only if this ticket's vehicle is actually occupying the spot.
    boolean tryFree(String expectedPlateNumber) {
        Vehicle current = parkedVehicle.get();
        return current != null
                && current.getPlateNumber().equals(expectedPlateNumber)
                && parkedVehicle.compareAndSet(current, null);
    }
}

// Immutable record of one parking session.
class Ticket {
    private final String id;
    private final String plateNumber;
    private final VehicleType vehicleType;
    private final ParkingSpot spot;
    private final long entryMinute;

    Ticket(String id, Vehicle vehicle, ParkingSpot spot, long entryMinute) {
        this.id = Objects.requireNonNull(id);
        this.plateNumber = vehicle.getPlateNumber();
        this.vehicleType = vehicle.getType();
        this.spot = Objects.requireNonNull(spot);
        this.entryMinute = entryMinute;
    }

    String getId() {
        return id;
    }

    String getPlateNumber() {
        return plateNumber;
    }

    VehicleType getVehicleType() {
        return vehicleType;
    }

    ParkingSpot getSpot() {
        return spot;
    }

    long getEntryMinute() {
        return entryMinute;
    }
}

/*
 * One base exception lets an API/controller map domain failures consistently.
 * The HTTP status is metadata; this standalone example does not implement
 * Spring controllers or exception handlers.
 */
abstract class ParkingException extends RuntimeException {
    private final int httpStatus;

    ParkingException(int httpStatus, String message) {
        super(message);
        this.httpStatus = httpStatus;
    }

    int getHttpStatus() {
        return httpStatus;
    }
}

class InvalidInputException extends ParkingException {
    InvalidInputException(String message) {
        super(400, message);
    }
}

class TicketNotFoundException extends ParkingException {
    TicketNotFoundException(String ticketId) {
        super(404, "No active ticket found: " + ticketId);
    }
}

class ParkingConflictException extends ParkingException {
    ParkingConflictException(String message) {
        super(409, message);
    }
}

class ParkingLotFullException extends ParkingException {
    ParkingLotFullException(VehicleType type) {
        super(409, "No available spot for vehicle type: " + type);
    }
}

/*
 * Strategy pattern: ParkingLot does not know the allocation algorithm.
 * entryFloor represents the floor of the gate handling this vehicle.
 */
interface SpotStrategy {
    Optional<ParkingSpot> pick(
            List<ParkingSpot> freeCompatibleSpots,
            VehicleType vehicleType,
            int entryFloor);
}

/*
 * Policy:
 *   1. Prefer the smallest spot size that can fit the vehicle.
 *   2. Among spots of that preferred size, choose the nearest floor.
 *   3. Break ties by spot ID for deterministic behavior.
 *
 * Example: a car prefers MEDIUM over LARGE even if a LARGE spot is closer.
 * If no MEDIUM spot is free, it can use a LARGE spot.
 */
class SmallestFitNearestStrategy implements SpotStrategy {
    @Override
    public Optional<ParkingSpot> pick(
            List<ParkingSpot> freeCompatibleSpots,
            VehicleType vehicleType,
            int entryFloor) {

        return freeCompatibleSpots.stream()
                .min(Comparator
                        .comparingInt((ParkingSpot spot) ->
                                vehicleType.fitPreference(spot.getSize()))
                        .thenComparingInt(spot ->
                                Math.abs(spot.getFloorNumber() - entryFloor))
                        .thenComparing(ParkingSpot::getId));
    }
}

// Strategy pattern: fee policy can be changed without modifying ParkingLot.
interface ParkingFeeStrategy {
    long calculateFeePaise(Ticket ticket, long exitMinute);
}

/*
 * Any started hour is billed as a full hour, with a minimum of one hour.
 * Examples: 1 minute -> 1 hour; 60 minutes -> 1 hour; 61 minutes -> 2 hours.
 */
class HourlyParkingFeeStrategy implements ParkingFeeStrategy {
    @Override
    public long calculateFeePaise(Ticket ticket, long exitMinute) {
        Objects.requireNonNull(ticket, "Ticket is required");
        if (exitMinute < ticket.getEntryMinute()) {
            throw new InvalidInputException("Exit time cannot be before entry time");
        }

        long parkedMinutes = exitMinute - ticket.getEntryMinute();
        long billedHours = Math.max(1L, (parkedMinutes + 59L) / 60L);
        return Math.multiplyExact(
                billedHours, ticket.getVehicleType().getRatePerHourPaise());
    }
}

/*
 * ParkingLot coordinates the use cases; it does not own the fit or pricing
 * algorithms. ConcurrentHashMap is used for shared ticket/vehicle lookups.
 *
 * Multiple entry gates can call park() concurrently. Spot ownership is decided
 * by ParkingSpot.tryPark(), not by the earlier isFree() snapshot.
 */
class ParkingLot {
    private final List<ParkingSpot> spots;
    private final SpotStrategy spotStrategy;
    private final Map<String, Ticket> openTickets = new ConcurrentHashMap<>();
    private final Map<String, String> activeTicketByPlate = new ConcurrentHashMap<>();

    ParkingLot(List<ParkingSpot> spots, SpotStrategy spotStrategy) {
        if (spots == null || spots.isEmpty()) {
            throw new InvalidInputException("Parking lot needs at least one spot");
        }
        this.spots = List.copyOf(spots);
        this.spotStrategy = Objects.requireNonNull(spotStrategy);

        // Spot IDs must be unique; duplicate IDs make ticket-to-spot tracking unsafe.
        long uniqueIds = this.spots.stream().map(ParkingSpot::getId).distinct().count();
        if (uniqueIds != this.spots.size()) {
            throw new InvalidInputException("Parking spot IDs must be unique");
        }
    }

    /*
     * entryFloor is supplied by the entry gate. We first reserve the plate in
     * the active map to prevent the same vehicle being parked twice, even when
     * two different entry gates receive that vehicle at nearly the same time.
     *
     * The spot list is only a snapshot. tryPark() is the actual atomic claim.
     * If another thread wins the race, loop and select another available spot.
     */
    Ticket park(Vehicle vehicle, int entryFloor, long entryMinute) {
        Objects.requireNonNull(vehicle, "Vehicle is required");
        if (entryFloor < 0 || entryMinute < 0) {
            throw new InvalidInputException("Entry floor and time must be non-negative");
        }

        String plate = vehicle.getPlateNumber();
        String reservationMarker = "PENDING-" + UUID.randomUUID();
        String existing = activeTicketByPlate.putIfAbsent(plate, reservationMarker);
        if (existing != null) {
            throw new ParkingConflictException("Vehicle is already entering or parked: " + plate);
        }

        boolean ticketCreated = false;
        try {
            while (true) {
                List<ParkingSpot> freeCompatibleSpots = new ArrayList<>();
                for (ParkingSpot spot : spots) {
                    if (spot.isFree() && spot.canFit(vehicle)) {
                        freeCompatibleSpots.add(spot);
                    }
                }

                ParkingSpot selectedSpot = spotStrategy
                        .pick(freeCompatibleSpots, vehicle.getType(), entryFloor)
                        .orElseThrow(() -> new ParkingLotFullException(vehicle.getType()));

                // The CAS, not the earlier free check, decides who owns the spot.
                if (!selectedSpot.tryPark(vehicle)) {
                    continue; // another gate won this spot; recalculate candidates
                }

                Ticket ticket = new Ticket(
                        UUID.randomUUID().toString(), vehicle, selectedSpot, entryMinute);

                openTickets.put(ticket.getId(), ticket);
                activeTicketByPlate.replace(plate, reservationMarker, ticket.getId());
                ticketCreated = true;
                return ticket;
            }
        } finally {
            // If no spot was claimed / ticket was not created, release the plate reservation.
            if (!ticketCreated) {
                activeTicketByPlate.remove(plate, reservationMarker);
            }
        }
    }

    /*
     * Calculate first, then atomically remove the ticket. If two exit gates
     * process the same ticket, only one remove(ticketId, ticket) succeeds.
     * The winning request frees the exact spot held by that ticket.
     */
    long exit(String ticketId, long exitMinute, ParkingFeeStrategy feeStrategy) {
        if (ticketId == null || ticketId.isBlank()) {
            throw new InvalidInputException("Ticket ID is required");
        }
        Objects.requireNonNull(feeStrategy, "Fee strategy is required");

        Ticket ticket = openTickets.get(ticketId);
        if (ticket == null) {
            throw new TicketNotFoundException(ticketId);
        }

        long feePaise = feeStrategy.calculateFeePaise(ticket, exitMinute);

        if (!openTickets.remove(ticketId, ticket)) {
            throw new TicketNotFoundException(ticketId);
        }

        boolean released = ticket.getSpot().tryFree(ticket.getPlateNumber());
        if (!released) {
            // This indicates corrupted/inconsistent in-memory state and needs investigation.
            throw new IllegalStateException("Ticket and spot occupancy do not match: " + ticketId);
        }

        activeTicketByPlate.remove(ticket.getPlateNumber(), ticketId);
        return feePaise;
    }

    long freeSpots(SpotSize size) {
        return spots.stream()
                .filter(spot -> spot.getSize() == size && spot.isFree())
                .count();
    }

    long freeSpotsFor(VehicleType vehicleType) {
        return spots.stream()
                .filter(spot -> spot.isFree() && vehicleType.canFitIn(spot.getSize()))
                .count();
    }
}

public class Main {
    public static void main(String[] args) throws InterruptedException {
        ParkingLot lot = new ParkingLot(
                List.of(
                        new ParkingSpot("F0-S1", 0, SpotSize.SMALL),
                        new ParkingSpot("F0-M1", 0, SpotSize.MEDIUM),
                        new ParkingSpot("F1-M1", 1, SpotSize.MEDIUM),
                        new ParkingSpot("F1-L1", 1, SpotSize.LARGE),
                        new ParkingSpot("F2-L1", 2, SpotSize.LARGE)),
                new SmallestFitNearestStrategy());

        ParkingFeeStrategy feeStrategy = new HourlyParkingFeeStrategy();

        Ticket bike = lot.park(new Vehicle("KA01AB1234", VehicleType.BIKE), 0, 0);
        Ticket car = lot.park(new Vehicle("KA02CD5678", VehicleType.CAR), 0, 0);
        Ticket truck = lot.park(new Vehicle("KA03EF9012", VehicleType.TRUCK), 1, 5);

        System.out.println("Bike -> " + bike.getSpot().getId());
        System.out.println("Car -> " + car.getSpot().getId());
        System.out.println("Truck -> " + truck.getSpot().getId());
        System.out.println("Free medium spots -> " + lot.freeSpots(SpotSize.MEDIUM));

        // 130 minutes means 3 started hours, billed at the car's hourly rate.
        long carFeePaise = lot.exit(car.getId(), 130, feeStrategy);
        System.out.println("Car fee -> " + carFeePaise + " paise");

        try {
            lot.exit(car.getId(), 150, feeStrategy); // same ticket cannot be used twice
        } catch (ParkingException exception) {
            System.out.println("Expected error " + exception.getHttpStatus()
                    + ": " + exception.getMessage());
        }

        demonstrateConcurrentLastSpotRace();
    }

    /*
     * Two entry gates (threads) race for one small spot.
     * The AtomicReference CAS means exactly one request can claim it.
     */
    private static void demonstrateConcurrentLastSpotRace() throws InterruptedException {
        ParkingLot oneSpotLot = new ParkingLot(
                List.of(new ParkingSpot("F0-SINGLE", 0, SpotSize.SMALL)),
                new SmallestFitNearestStrategy());

        Runnable gateA = () -> tryPark(oneSpotLot, "KA10AA0001");
        Runnable gateB = () -> tryPark(oneSpotLot, "KA10BB0002");

        Thread firstGate = new Thread(gateA, "Entry-Gate-A");
        Thread secondGate = new Thread(gateB, "Entry-Gate-B");

        firstGate.start();
        secondGate.start();
        firstGate.join();
        secondGate.join();
    }

    private static void tryPark(ParkingLot lot, String plate) {
        try {
            Ticket ticket = lot.park(
                    new Vehicle(plate, VehicleType.BIKE), 0, 200);
            System.out.println(Thread.currentThread().getName()
                    + " parked " + plate + " in " + ticket.getSpot().getId());
        } catch (ParkingLotFullException exception) {
            System.out.println(Thread.currentThread().getName()
                    + " could not park " + plate + ": lot full");
        }
    }
}
