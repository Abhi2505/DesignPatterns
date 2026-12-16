import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

/*
 * FOOD DELIVERY (Swiggy-style) - LOW LEVEL DESIGN
 *
 * ============================== FUNCTIONAL REQUIREMENTS ==============================
 *  1. A restaurant has a menu of items, each with a name and a price.
 *  2. A customer can SEARCH for restaurants before ordering:
 *       - by restaurant name (partial, not case sensitive),
 *       - by a dish name (finds restaurants that serve it),
 *       - by cuisine (e.g. Italian, American),
 *       - or a combination (e.g. cuisine = Italian and keyword = "pizza").
 *     Search returns every matching restaurant; an empty keyword and no cuisine returns all.
 *  3. A customer can place an order with one or more items from ONE restaurant.
 *       - Every item must be on that restaurant's menu.
 *       - Quantity must be positive.
 *       - The price is locked in at order time (later menu price changes do not affect the order).
 *  4. The system calculates the order total (sum of price x quantity for every line).
 *  5. An order moves through a fixed lifecycle:
 *       PLACED -> ACCEPTED -> PREPARING -> OUT_FOR_DELIVERY -> DELIVERED
 *     Illegal jumps (e.g. DELIVERED -> PLACED, or skipping a step) are rejected.
 *  6. The restaurant can accept an order, and then start preparing it.
 *  7. When an order is accepted, a delivery agent is assigned automatically.
 *       - The way an agent is chosen must be replaceable (first available, nearest, least busy, ...).
 *       - An agent can handle only one order at a time.
 *       - If no agent is free, the order waits in a queue and gets the next free agent
 *         (first come, first served).
 *  8. The assigned agent picks up the food (an agent must be assigned first) and delivers it.
 *       After delivery the agent becomes free and is given to the longest-waiting order.
 *  9. A customer can cancel an order only before cooking starts (PLACED or ACCEPTED).
 *       Cancelling frees the agent (if any) and removes the order from the waiting queue.
 * 10. Interested parties (customer, restaurant, agent app) are notified on every status change.
 * 11. Invalid requests (unknown order id, empty order, item not on the menu, bad state change)
 *     fail with a clear error message.
 *
 * Non-functional requirements:
 *   - Thread-safe: two requests at the same time must not give the same agent to two orders.
 *   - Extensible: a new assignment rule or a new notification channel is a new class, not an edit.
 *
 * Out of scope / production limitations (useful interview discussion):
 *   payments, delivery location/distance, ratings, persistence, search ranking/sorting/pagination,
 *   multi-restaurant carts, idempotency, and distributed coordination across service instances.
 *   Synchronization here protects one OrderService instance in one JVM; it is NOT a distributed lock.
 * ====================================================================================
 *
 * Big picture:
 *   A customer places an Order at a Restaurant. The restaurant accepts it, prepares it,
 *   a DeliveryAgent picks it up and delivers it. If no agent is free, the order waits in a queue.
 *
 * Design patterns used (good to mention in an interview):
 *   - State rule     : OrderStatus.canMoveTo() controls the allowed lifecycle transitions.
 *   - Strategy       : AssignmentStrategy decides HOW an agent is picked (swap without touching OrderService).
 *   - Observer       : OrderObserver gets notified on every status change (console now, SMS/push later).
 *   - Facade/Service : OrderService is the single entry point; it coordinates everything else.
 *
 * Order lifecycle:
 *   PLACED -> ACCEPTED -> PREPARING -> OUT_FOR_DELIVERY -> DELIVERED
 *      \          \
 *       +----------+--> CANCELLED   (only allowed from PLACED or ACCEPTED)
 */

// ---------------------------------------------------------------------------------------------
// ORDER STATUS (enum with the rules for moving between statuses)
// ---------------------------------------------------------------------------------------------
enum OrderStatus {
    PLACED, ACCEPTED, PREPARING, OUT_FOR_DELIVERY, DELIVERED, CANCELLED;

    // allowed transitions, so an order can't jump from DELIVERED back to PLACED
    // Returns true only if moving from the CURRENT status (this) to 'next' is a legal step.
    boolean canMoveTo(OrderStatus next) {
        switch (this) {
            case PLACED:           return next == ACCEPTED || next == CANCELLED;
            case ACCEPTED:         return next == PREPARING || next == CANCELLED;
            case PREPARING:        return next == OUT_FOR_DELIVERY;   // can't cancel once food is being cooked
            case OUT_FOR_DELIVERY: return next == DELIVERED;
            default:               return false;   // DELIVERED and CANCELLED are final
        }
    }
}

// ---------------------------------------------------------------------------------------------
// MENU ITEM (one dish on a restaurant's menu)
// ---------------------------------------------------------------------------------------------
class MenuItem {
    private final String itemId, name;
    private final double price;

    // Creates a menu item. Fields are final, so an item never changes after it is created.
    MenuItem(String itemId, String name, double price) {
        this.itemId = itemId; this.name = name; this.price = price;
    }
    String getName()  { return name; }    // used in error messages
    double getPrice() { return price; }   // read by OrderItem to take a price snapshot
}

// ---------------------------------------------------------------------------------------------
// RESTAURANT (owns a menu)
// ---------------------------------------------------------------------------------------------
class Restaurant {
    private final String restaurantId, name, cuisine;
    private final List<MenuItem> menu = new ArrayList<>();

    // Creates a restaurant with a cuisine type (used by search) and an empty menu.
    Restaurant(String restaurantId, String name, String cuisine) {
        this.restaurantId = restaurantId; this.name = name; this.cuisine = cuisine;
    }
    // Adds a dish to this restaurant's menu.
    void addItem(MenuItem item)     { menu.add(item); }
    // True if the dish is on this menu. Used to reject orders for items the restaurant doesn't sell.
    // (Note: List.contains uses equals(); MenuItem doesn't override it, so this compares object identity.)
    boolean hasItem(MenuItem item)  { return menu.contains(item); }
    String getName()                { return name; }
    String getCuisine()             { return cuisine; }

    // True if any dish on the menu has this text in its name (case-insensitive). Used by search.
    boolean hasDishMatching(String keywordLowerCase) {
        return menu.stream().anyMatch(i -> i.getName().toLowerCase().contains(keywordLowerCase));
    }
}

// ---------------------------------------------------------------------------------------------
// RESTAURANT SEARCH (functional requirement 2)
// ---------------------------------------------------------------------------------------------
// Keeps the list of restaurants and answers search queries.
// synchronized because restaurants can be added while customers are searching (ArrayList is not thread-safe).
class RestaurantSearchService {
    private final List<Restaurant> restaurants = new ArrayList<>();

    // Makes a restaurant discoverable by search.
    synchronized void register(Restaurant restaurant) { restaurants.add(restaurant); }

    // keyword: matches the restaurant name OR any dish name (partial, case-insensitive); null/blank = no filter.
    // cuisine: exact match, case-insensitive; null = no filter.
    // Both given -> a restaurant must satisfy both. Neither given -> all restaurants are returned.
    synchronized List<Restaurant> search(String keyword, String cuisine) {
        String k = (keyword == null) ? "" : keyword.trim().toLowerCase();
        return restaurants.stream()
                .filter(r -> cuisine == null || r.getCuisine().equalsIgnoreCase(cuisine))
                .filter(r -> k.isEmpty() || r.getName().toLowerCase().contains(k) || r.hasDishMatching(k))
                .collect(Collectors.toList());
    }
}

// ---------------------------------------------------------------------------------------------
// ORDER ITEM (one line of an order)
// ---------------------------------------------------------------------------------------------
// one line of an order: item + quantity + the price at the time of ordering
class OrderItem {
    private final MenuItem item;
    private final int quantity;
    private final double unitPrice;

    // Validates the quantity and takes a snapshot of the price.
    OrderItem(MenuItem item, int quantity) {
        if (quantity <= 0) throw new IllegalArgumentException("Quantity must be positive");
        this.item = item;
        this.quantity = quantity;
        this.unitPrice = item.getPrice();      // price snapshot: later menu changes don't affect this order
    }
    MenuItem getItem() { return item; }        // used to check the item is on the restaurant's menu
    // Line total = price at order time x quantity.
    double total()     { return unitPrice * quantity; }
}

// ---------------------------------------------------------------------------------------------
// DELIVERY AGENT (the rider)
// ---------------------------------------------------------------------------------------------
class DeliveryAgent {
    private final String agentId;
    private boolean available = true;   // true = free to take a new order

    DeliveryAgent(String agentId) { this.agentId = agentId; }

    // The methods below are synchronized so two threads can't read/change 'available' at the same time.

    // Is this agent free right now?
    synchronized boolean isAvailable() { return available; }

    // Marks the agent busy. Throws if already busy, which stops a double assignment.
    synchronized void reserve() {
        if (!available) throw new IllegalStateException(agentId + " is already busy");
        available = false;
    }

    // Marks the agent free again (after delivery or cancellation).
    synchronized void release() { available = true; }

    String getAgentId() { return agentId; }
}

// ---------------------------------------------------------------------------------------------
// STRATEGY: how to choose a delivery agent
// ---------------------------------------------------------------------------------------------
// Strategy: how to pick an agent (the order is passed so a "nearest agent" strategy is possible)
interface AssignmentStrategy {
    // Returns the chosen agent, or Optional.empty() if nobody is free.
    // Optional avoids returning null and forces the caller to handle "no agent".
    Optional<DeliveryAgent> assign(Order order, List<DeliveryAgent> agents);
}

// Simplest strategy: pick the first agent in the list who is available.
// To add "nearest agent" or "least busy", write another class implementing AssignmentStrategy.
class FirstAvailableAssignmentStrategy implements AssignmentStrategy {
    @Override
    public Optional<DeliveryAgent> assign(Order order, List<DeliveryAgent> agents) {
        // stream the agents, keep the free ones, take the first (or empty if none)
        return agents.stream().filter(DeliveryAgent::isAvailable).findFirst();
    }
}

// ---------------------------------------------------------------------------------------------
// OBSERVER: who gets told when an order changes
// ---------------------------------------------------------------------------------------------
// Observer: who gets told when an order's status changes
interface OrderObserver {
    // Called by OrderService after every status change of an order.
    void onStatusChanged(Order order);
}

// One observer implementation: prints to the console.
// Others could send an SMS, a push notification, or update the UI, with no change to OrderService.
class ConsoleNotifier implements OrderObserver {
    @Override
    public void onStatusChanged(Order order) {
        System.out.println("[notify] " + order.getOrderId() + " is now " + order.getStatus());
    }
}

// ---------------------------------------------------------------------------------------------
// ORDER (the main entity; holds its own status)
// ---------------------------------------------------------------------------------------------
class Order {
    private final String orderId;
    private final Restaurant restaurant;
    private final List<OrderItem> items;
    private OrderStatus status = OrderStatus.PLACED;   // every order starts as PLACED
    private DeliveryAgent assignedAgent;               // null until an agent is assigned

    Order(String orderId, Restaurant restaurant, List<OrderItem> items) {
        this.orderId = orderId;
        this.restaurant = restaurant;
        // Copy the list so the caller cannot add/remove order lines after checkout.
        // OrderItem itself is immutable, so this is enough for this in-memory example.
        this.items = new ArrayList<>(items);
    }

    // Sum of all line totals (uses the price snapshots, not the live menu prices).
    double totalAmount() {
        return items.stream().mapToDouble(OrderItem::total).sum();
    }

    // Can this order be cancelled right now? Asks the status rules instead of hard-coding them here.
    boolean canCancel() { return status.canMoveTo(OrderStatus.CANCELLED); }

    // Moves to the next status, but only if the lifecycle rules allow it; otherwise throws.
    void moveTo(OrderStatus next) {
        if (!status.canMoveTo(next))
            throw new IllegalStateException("Order " + orderId + " cannot go from " + status + " to " + next);
        status = next;
    }

    String getOrderId()              { return orderId; }
    OrderStatus getStatus()          { return status; }
    DeliveryAgent getAssignedAgent() { return assignedAgent; }
    void setAssignedAgent(DeliveryAgent a) { this.assignedAgent = a; }
}

// ---------------------------------------------------------------------------------------------
// ORDER SERVICE (the single entry point that coordinates everything)
// ---------------------------------------------------------------------------------------------
//
// WHY 'synchronized' IS USED (thread safety):
//   Many customers/restaurants call this service at the same time from different threads.
//   The service shares mutable data: the orders map, the waiting queue and the agents' availability.
//   HashMap and ArrayDeque are not thread-safe, and "check if an agent is free, then reserve it" is a
//   check-then-act step. Without a lock, two threads could both see AGENT-1 as free and both assign it.
//   - On OrderService methods: one lock for this service instance, so each operation runs one at a time.
//     This is simple and correct inside one JVM. The cost: all orders handled by this instance are serialized.
//     It does NOT coordinate multiple application instances/servers; production needs a shared database
//     transaction/conditional update or another distributed coordination mechanism.
//   - On DeliveryAgent methods: protect the 'available' flag itself, and reserve() throws if the agent
//     is already busy, as a last safety net if an agent is ever used outside the service.
//   - Order and OrderStatus are NOT synchronized: they are only changed while the service lock is held.
//   - Trade-offs to mention: notifyObservers() runs inside the lock, so a slow observer blocks everyone.
//     For higher scale use ConcurrentHashMap, per-agent AtomicBoolean.compareAndSet, or per-order locks.
class OrderService {
    private final AssignmentStrategy strategy;                 // HOW agents are chosen (injected)
    private final List<DeliveryAgent> agents;                  // all delivery agents
    private final List<OrderObserver> observers = new ArrayList<>();   // who to notify on changes
    private final Map<String, Order> orders = new HashMap<>(); // lookup of orders by id
    private final Deque<Order> waitingForAgent = new ArrayDeque<>();   // FIFO queue of orders with no agent yet
    private final AtomicInteger seq = new AtomicInteger(1);    // thread-safe counter for order ids

    // The strategy is passed in (dependency injection), so it can be swapped without changing this class.
    OrderService(AssignmentStrategy strategy, List<DeliveryAgent> agents) {
        this.strategy = strategy;
        this.agents = agents;
    }

    // Registers someone who wants to hear about status changes.
    // Uses the same service lock as order operations so registration cannot race with notification.
    synchronized void addObserver(OrderObserver o) {
        if (o == null) throw new IllegalArgumentException("Observer cannot be null");
        observers.add(o);
    }

    // all public methods are synchronized so two threads can't grab the same agent

    // STEP 1: customer places an order.
    // Validates the request, creates the order (status PLACED), stores it and notifies observers.
    synchronized Order placeOrder(Restaurant restaurant, List<OrderItem> items) {
        if (restaurant == null || items == null || items.isEmpty())
            throw new IllegalArgumentException("Restaurant and at least one item are required");
        // every ordered item must actually be on this restaurant's menu
        for (OrderItem i : items)
            if (!restaurant.hasItem(i.getItem()))
                throw new IllegalArgumentException(i.getItem().getName() + " is not on " + restaurant.getName() + "'s menu");

        Order order = new Order("ORD-" + seq.getAndIncrement(), restaurant, items);   // ORD-1, ORD-2, ...
        orders.put(order.getOrderId(), order);
        notifyObservers(order);
        return order;
    }

    // STEP 2: restaurant accepts. Moves to ACCEPTED, then tries to find a delivery agent.
    synchronized void acceptOrder(String orderId) {
        Order order = find(orderId);
        changeStatus(order, OrderStatus.ACCEPTED);
        tryAssign(order);
    }

    // STEP 3: kitchen starts cooking (ACCEPTED -> PREPARING). From here the order can no longer be cancelled.
    synchronized void startPreparing(String orderId) {
        changeStatus(find(orderId), OrderStatus.PREPARING);
    }

    // STEP 4: agent picks up the food (PREPARING -> OUT_FOR_DELIVERY).
    // Requires an agent to be assigned first.
    synchronized void pickUp(String orderId) {
        Order order = find(orderId);
        if (order.getAssignedAgent() == null)
            throw new IllegalStateException("No delivery agent assigned to " + orderId + " yet");
        changeStatus(order, OrderStatus.OUT_FOR_DELIVERY);
    }

    // STEP 5: food delivered. Marks DELIVERED and frees the agent (who may go straight to a waiting order).
    synchronized void deliver(String orderId) {
        Order order = find(orderId);
        changeStatus(order, OrderStatus.DELIVERED);
        releaseAgent(order.getAssignedAgent());
    }

    // Cancels an order if the rules allow it. Returns true if cancelled, false if it is too late.
    // Cleans up: removes it from the waiting queue and frees its agent, if it had one.
    synchronized boolean cancelOrder(String orderId) {
        Order order = find(orderId);
        if (!order.canCancel()) return false;          // e.g. already PREPARING or DELIVERED
        changeStatus(order, OrderStatus.CANCELLED);
        waitingForAgent.remove(order);                 // in case it was waiting for an agent
        DeliveryAgent agent = order.getAssignedAgent();
        if (agent != null) {
            order.setAssignedAgent(null);
            releaseAgent(agent);                       // agent becomes free for the next waiting order
        }
        return true;
    }

    // Tries to give the order an agent using the strategy.
    // If someone is free: reserve them and attach to the order. Otherwise queue the order to wait.
    private void tryAssign(Order order) {
        Optional<DeliveryAgent> agent = strategy.assign(order, agents);
        if (agent.isPresent()) {
            agent.get().reserve();                     // mark busy (throws if somehow already taken)
            order.setAssignedAgent(agent.get());
            System.out.println("[assign] " + agent.get().getAgentId() + " -> " + order.getOrderId());
        } else {
            waitingForAgent.add(order);                // join the back of the queue
            System.out.println("[assign] no agent free, " + order.getOrderId() + " is waiting");
        }
    }

    // when an agent frees up, give them to the longest-waiting order
    // Frees the agent, then takes the head of the waiting queue (FIFO) and tries to assign it.
    private void releaseAgent(DeliveryAgent agent) {
        agent.release();
        Order next = waitingForAgent.poll();           // poll() returns null if the queue is empty
        if (next != null) tryAssign(next);
    }

    // Single place where a status changes: validate + update (Order.moveTo), then tell observers.
    private void changeStatus(Order order, OrderStatus next) {
        order.moveTo(next);
        notifyObservers(order);
    }

    // Tells every registered observer that this order changed.
    // Isolate failures: a broken SMS/push listener must not interrupt an order operation.
    // Note: callbacks still run under the OrderService lock in this simple design; production
    // systems usually publish an event to an outbox/message broker and notify asynchronously.
    private void notifyObservers(Order order) {
        for (OrderObserver o : observers) {
            try {
                o.onStatusChanged(order);
            } catch (RuntimeException e) {
                System.err.println("[notify-error] observer failed for " + order.getOrderId()
                        + ": " + e.getMessage());
            }
        }
    }

    // Looks up an order by id, or fails clearly if the id is unknown.
    private Order find(String orderId) {
        Order order = orders.get(orderId);
        if (order == null) throw new IllegalArgumentException("Unknown order: " + orderId);
        return order;
    }
}

// ---------------------------------------------------------------------------------------------
// DEMO
// ---------------------------------------------------------------------------------------------
public class Main {
    // helper for the demo: turns a list of restaurants into a list of names
    static List<String> names(List<Restaurant> list) {
        return list.stream().map(Restaurant::getName).collect(Collectors.toList());
    }

    public static void main(String[] args) {
        // set up a restaurant with two dishes
        Restaurant pizza = new Restaurant("R1", "Pizza Palace", "Italian");
        MenuItem margherita = new MenuItem("M1", "Margherita", 250);
        MenuItem garlicBread = new MenuItem("M2", "Garlic Bread", 120);
        pizza.addItem(margherita);
        pizza.addItem(garlicBread);

        // a second restaurant, so search has something to choose between
        Restaurant burger = new Restaurant("R2", "Burger Hub", "American");
        burger.addItem(new MenuItem("M3", "Cheese Burger", 180));

        // --- restaurant search (functional requirement 2) ---
        RestaurantSearchService search = new RestaurantSearchService();
        search.register(pizza);
        search.register(burger);
        System.out.println("search 'pizza'          -> " + names(search.search("pizza", null)));      // [Pizza Palace]
        System.out.println("search 'burger'         -> " + names(search.search("burger", null)));     // [Burger Hub] (name and dish)
        System.out.println("search cuisine Italian  -> " + names(search.search(null, "Italian")));   // [Pizza Palace]
        System.out.println("search all              -> " + names(search.search(null, null)));        // both
        System.out.println("search 'burger'+Italian -> " + names(search.search("burger", "Italian"))); // [] (both must match)
        System.out.println();

        // create the service with the "first available" strategy and one agent
        OrderService service = new OrderService(
                new FirstAvailableAssignmentStrategy(),
                Arrays.asList(new DeliveryAgent("AGENT-1")));      // only ONE agent, to show waiting
        service.addObserver(new ConsoleNotifier());                // print every status change

        // two customers place orders
        Order o1 = service.placeOrder(pizza,
                Arrays.asList(new OrderItem(margherita, 2), new OrderItem(garlicBread, 1)));
        Order o2 = service.placeOrder(pizza, Arrays.asList(new OrderItem(garlicBread, 3)));
        System.out.println("o1 total = " + o1.totalAmount());      // 620.0  (250*2 + 120*1)
        System.out.println("o2 total = " + o2.totalAmount());      // 360.0  (120*3)

        System.out.println("\n--- both orders get accepted, but there is only one agent ---");
        service.acceptOrder(o1.getOrderId());    // gets AGENT-1
        service.acceptOrder(o2.getOrderId());    // has to wait

        System.out.println("\n--- o1 goes through the full lifecycle ---");
        service.startPreparing(o1.getOrderId());
        service.pickUp(o1.getOrderId());
        service.deliver(o1.getOrderId());        // frees AGENT-1, who is handed to o2

        System.out.println("\n--- invalid actions are rejected ---");
        try {
            service.acceptOrder(o1.getOrderId());   // o1 is already DELIVERED -> illegal transition
        } catch (IllegalStateException e) {
            System.out.println("rejected: " + e.getMessage());
        }
        System.out.println("can cancel delivered o1? " + service.cancelOrder(o1.getOrderId()));   // false
        System.out.println("can cancel accepted o2?  " + service.cancelOrder(o2.getOrderId()));   // true
    }
}