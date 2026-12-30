import java.time.Duration;
import java.time.LocalDateTime;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/*
 * PARKING LOT - BEGINNER-FRIENDLY LOW LEVEL DESIGN
 *
 * Read in this order:
 *   1. Requirements and design notes below.
 *   2. Vehicle, ParkingSpot and ParkingTicket (domain objects).
 *   3. ParkingFeeStrategy (Strategy pattern).
 *   4. ParkingLot (coordinates park/unpark).
 *   5. Main (small runnable demo).
 *
 * Run: javac Main.java && java Main
 *
 * Scope: one lot, two vehicle categories, compatible spots, parking tickets,
 * entry time, exit fee, and spot reuse.
 *
 * Intentionally out of scope: floors, reservations, EV charging, payments,
 * lost-ticket recovery, persistence, and distributed coordination.
 *
 * Patterns:
 *   - Strategy: fee calculation is replaceable through ParkingFeeStrategy.
 *   - Facade/service role: ParkingLot coordinates spots and tickets.
 *
 * We do not force Singleton here. A system may have multiple parking lots;
 * direct construction also makes the class easier to test.
 */

enum VehicleType {
    TWO_WHEELER,
    FOUR_WHEELER
}

// Vehicle stores identity and category. It does not contain parking logic.
class Vehicle {
    private final String vehicleNumber;
    private final VehicleType type;

    Vehicle(String vehicleNumber, VehicleType type) {
        if (vehicleNumber == null || vehicleNumber.trim().isEmpty()) {
            throw new IllegalArgumentException("Vehicle number is required");
        }
        this.vehicleNumber = vehicleNumber.trim().toUpperCase();
        this.type = Objects.requireNonNull(type, "Vehicle type is required");
    }

    String getVehicleNumber() { return vehicleNumber; }
    VehicleType getType() { return type; }
}

// One physical space. null parkedVehicle means the spot is empty.
class ParkingSpot {
    private final String spotId;
    private final VehicleType supportedType;
    private Vehicle parkedVehicle;

    ParkingSpot(String spotId, VehicleType supportedType) {
        this.spotId = Objects.requireNonNull(spotId);
        this.supportedType = Objects.requireNonNull(supportedType);
    }

    boolean isAvailable() {
        return parkedVehicle == null;
    }

    boolean canFit(Vehicle vehicle) {
        return isAvailable() && supportedType == vehicle.getType();
    }

    // ParkingLot selects the spot; ParkingSpot protects its occupancy rule.
    void park(Vehicle vehicle) {
        if (!canFit(vehicle)) {
            throw new IllegalStateException("Spot " + spotId + " cannot fit this vehicle");
        }
        parkedVehicle = vehicle;
    }

    void vacate() {
        if (isAvailable()) {
            throw new IllegalStateException("Spot " + spotId + " is already empty");
        }
        parkedVehicle = null;
    }

    String getSpotId() { return spotId; }
    VehicleType getSupportedType() { return supportedType; }
    Vehicle getParkedVehicle() { return parkedVehicle; }
}

// Immutable proof of one parking session: who parked, where, and when.
class ParkingTicket {
    private final String ticketId;
    private final String vehicleNumber;
    private final VehicleType vehicleType;
    private final String spotId;
    private final LocalDateTime entryTime;

    ParkingTicket(String ticketId, Vehicle vehicle, String spotId, LocalDateTime entryTime) {
        this.ticketId = ticketId;
        this.vehicleNumber = vehicle.getVehicleNumber();
        this.vehicleType = vehicle.getType();
        this.spotId = spotId;
        this.entryTime = entryTime;
    }

    String getTicketId() { return ticketId; }
    String getVehicleNumber() { return vehicleNumber; }
    VehicleType getVehicleType() { return vehicleType; }
    String getSpotId() { return spotId; }
    LocalDateTime getEntryTime() { return entryTime; }

    @Override
    public String toString() {
        return "ParkingTicket{" +
                "ticketId='" + ticketId + '\'' +
                ", vehicleNumber='" + vehicleNumber + '\'' +
                ", vehicleType=" + vehicleType +
                ", spotId='" + spotId + '\'' +
                ", entryTime=" + entryTime +
                '}';
    }
}

// STRATEGY PATTERN: the lot asks for a fee without knowing the pricing formula.
interface ParkingFeeStrategy {
    long calculateFee(ParkingTicket ticket, LocalDateTime exitTime);
}

// Simple rule: different hourly rates by vehicle category; every started hour is charged.
class HourlyParkingFeeStrategy implements ParkingFeeStrategy {
    private final Map<VehicleType, Long> hourlyRates = new EnumMap<>(VehicleType.class);

    HourlyParkingFeeStrategy(long twoWheelerRate, long fourWheelerRate) {
        if (twoWheelerRate < 0 || fourWheelerRate < 0) {
            throw new IllegalArgumentException("Hourly rates cannot be negative");
        }
        hourlyRates.put(VehicleType.TWO_WHEELER, twoWheelerRate);
        hourlyRates.put(VehicleType.FOUR_WHEELER, fourWheelerRate);
    }

    @Override
    public long calculateFee(ParkingTicket ticket, LocalDateTime exitTime) {
        Objects.requireNonNull(ticket, "Ticket is required");
        Objects.requireNonNull(exitTime, "Exit time is required");
        if (exitTime.isBefore(ticket.getEntryTime())) {
            throw new IllegalArgumentException("Exit time cannot be before entry time");
        }

        long seconds = Duration.between(ticket.getEntryTime(), exitTime).getSeconds();
        long billedHours = Math.max(1, (seconds + 3599) / 3600); // round up, minimum one hour
        return billedHours * hourlyRates.get(ticket.getVehicleType());
    }
}

class ParkingFullException extends RuntimeException {
    ParkingFullException(String message) { super(message); }
}

class InvalidTicketException extends RuntimeException {
    InvalidTicketException(String message) { super(message); }
}

/*
 * ParkingLot owns all spots and active parking sessions.
 *
 * activeTicketsById: ticket ID -> ticket (fast exit lookup)
 * activeTicketIdByVehicle: vehicle number -> ticket ID (reject duplicate parking)
 *
 * LinkedHashMap preserves creation order, so we allocate the first compatible free spot.
 * synchronized protects the check-and-claim operation within one JVM and one ParkingLot object.
 */
class ParkingLot {
    private final Map<String, ParkingSpot> spots = new LinkedHashMap<>();
    private final Map<String, ParkingTicket> activeTicketsById = new LinkedHashMap<>();
    private final Map<String, String> activeTicketIdByVehicle = new LinkedHashMap<>();
    private int nextTicketNumber = 1;

    ParkingLot(int twoWheelerSpotCount, int fourWheelerSpotCount) {
        if (twoWheelerSpotCount < 0 || fourWheelerSpotCount < 0) {
            throw new IllegalArgumentException("Spot counts cannot be negative");
        }
        if (twoWheelerSpotCount + fourWheelerSpotCount == 0) {
            throw new IllegalArgumentException("Parking lot must have at least one spot");
        }

        for (int i = 1; i <= twoWheelerSpotCount; i++) {
            addSpot(new ParkingSpot("T-" + i, VehicleType.TWO_WHEELER));
        }
        for (int i = 1; i <= fourWheelerSpotCount; i++) {
            addSpot(new ParkingSpot("F-" + i, VehicleType.FOUR_WHEELER));
        }
    }

    private void addSpot(ParkingSpot spot) {
        spots.put(spot.getSpotId(), spot);
    }

    // Find a compatible spot, occupy it, and issue a ticket.
    synchronized ParkingTicket park(Vehicle vehicle) {
        Objects.requireNonNull(vehicle, "Vehicle is required");
        String vehicleNumber = vehicle.getVehicleNumber();

        if (activeTicketIdByVehicle.containsKey(vehicleNumber)) {
            throw new IllegalArgumentException("Vehicle is already parked: " + vehicleNumber);
        }

        ParkingSpot availableSpot = findAvailableSpot(vehicle);
        if (availableSpot == null) {
            throw new ParkingFullException("No available " + vehicle.getType() + " spot");
        }

        availableSpot.park(vehicle);
        String ticketId = "TICKET-" + nextTicketNumber++;
        ParkingTicket ticket = new ParkingTicket(
                ticketId, vehicle, availableSpot.getSpotId(), LocalDateTime.now());

        activeTicketsById.put(ticketId, ticket);
        activeTicketIdByVehicle.put(vehicleNumber, ticketId);
        return ticket;
    }

    // Current simple allocation rule: first available spot of the matching category.
    private ParkingSpot findAvailableSpot(Vehicle vehicle) {
        for (ParkingSpot spot : spots.values()) {
            if (spot.canFit(vehicle)) return spot;
        }
        return null;
    }

    /*
     * Validate ticket -> calculate fee -> free spot -> invalidate ticket.
     * If validation or fee calculation fails, the spot remains occupied.
     */
    synchronized long unpark(String ticketId, ParkingFeeStrategy feeStrategy) {
        if (ticketId == null || ticketId.trim().isEmpty()) {
            throw new InvalidTicketException("Ticket ID is required");
        }
        Objects.requireNonNull(feeStrategy, "Fee strategy is required");

        ParkingTicket ticket = activeTicketsById.get(ticketId);
        if (ticket == null) {
            throw new InvalidTicketException("Ticket is invalid or already used: " + ticketId);
        }

        ParkingSpot spot = spots.get(ticket.getSpotId());
        if (spot == null || spot.isAvailable()
                || !spot.getParkedVehicle().getVehicleNumber().equals(ticket.getVehicleNumber())) {
            throw new IllegalStateException("Parking state does not match ticket " + ticketId);
        }

        long fee = feeStrategy.calculateFee(ticket, LocalDateTime.now());

        spot.vacate();
        activeTicketsById.remove(ticketId);
        activeTicketIdByVehicle.remove(ticket.getVehicleNumber());

        System.out.println("Vehicle " + ticket.getVehicleNumber()
                + " left spot " + ticket.getSpotId() + ". Parking fee = Rs. " + fee);
        return fee;
    }

    synchronized int getAvailableSpotCount(VehicleType type) {
        int count = 0;
        for (ParkingSpot spot : spots.values()) {
            if (spot.getSupportedType() == type && spot.isAvailable()) count++;
        }
        return count;
    }
}

public class Main {
    public static void main(String[] args) {
        ParkingLot parkingLot = new ParkingLot(2, 1); // 2 bike spots, 1 car spot
        ParkingFeeStrategy feeStrategy = new HourlyParkingFeeStrategy(20, 50);

        Vehicle bike = new Vehicle("KA-01-AA-1111", VehicleType.TWO_WHEELER);
        Vehicle car = new Vehicle("KA-03-BB-2222", VehicleType.FOUR_WHEELER);

        System.out.println("Available bike spots: "
                + parkingLot.getAvailableSpotCount(VehicleType.TWO_WHEELER));
        System.out.println("Available car spots: "
                + parkingLot.getAvailableSpotCount(VehicleType.FOUR_WHEELER));

        ParkingTicket bikeTicket = parkingLot.park(bike);
        ParkingTicket carTicket = parkingLot.park(car);
        System.out.println("\nBike ticket: " + bikeTicket);
        System.out.println("Car ticket:  " + carTicket);

        // The only car spot is occupied, so this car must be rejected.
        try {
            parkingLot.park(new Vehicle("KA-05-CC-3333", VehicleType.FOUR_WHEELER));
        } catch (ParkingFullException ex) {
            System.out.println("\nExpected rejection: " + ex.getMessage());
        }

        parkingLot.unpark(bikeTicket.getTicketId(), feeStrategy);
        System.out.println("\nAvailable bike spots after exit: "
                + parkingLot.getAvailableSpotCount(VehicleType.TWO_WHEELER));

        // A successfully used ticket cannot be used to free a spot a second time.
        try {
            parkingLot.unpark(bikeTicket.getTicketId(), feeStrategy);
        } catch (InvalidTicketException ex) {
            System.out.println("Expected rejection: " + ex.getMessage());
        }

        ParkingTicket anotherBikeTicket =
                parkingLot.park(new Vehicle("KA-09-DD-4444", VehicleType.TWO_WHEELER));
        System.out.println("New bike ticket: " + anotherBikeTicket);
    }
}
