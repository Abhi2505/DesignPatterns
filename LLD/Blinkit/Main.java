import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/*
 ################################################################################################
 #                    BLINKIT (QUICK COMMERCE, 10-MINUTE DELIVERY) - LOW LEVEL DESIGN         #
 ################################################################################################

 HOW TO USE THIS FILE
   1. Read PART A (requirements)         -> what we are building.
   2. Read PART B (design)               -> the design built up in small steps, then diagrams.
   3. Read the code top to bottom        -> same order as PART B. Every class has comments.
   4. Read PART C (follow-up questions)  -> the questions an interviewer usually asks next.
   5. Run it:      javac Main.java && java Main

 ================================================================================================
 PART A - REQUIREMENTS
 ================================================================================================

 What is it?  A grocery app that delivers in about 10 minutes. The secret: instead of one big
 warehouse, the company has many small "DARK STORES" spread over the city. An order is served by
 the dark store nearest to the customer, and a delivery partner rides a short distance to the door.

 Functional requirements
   FR1.  Search products by name (e.g. "milk"). Only products IN STOCK at the customer's nearest
         dark store are shown, with the price.
   FR2.  Add products to a cart, remove them, change quantities.
   FR3.  Place an order from the cart:
           - pick the NEAREST dark store (within the service radius) that has ALL the items in stock
           - take the stock out of that store so nobody else can buy the same last item
           - price = sum of item prices + delivery fee (free above a minimum cart value)
   FR4.  A delivery partner is assigned to the order (the nearest free one).
         If nobody is free the order waits and is assigned as soon as a partner becomes free.
   FR5.  Order lifecycle:  PLACED -> PACKING -> OUT_FOR_DELIVERY -> DELIVERED.
   FR6.  Show an estimated delivery time (ETA) in minutes.
   FR7.  Cancel an order until it leaves the store. Cancelling puts the stock back and frees the partner.
   FR8.  Invalid actions are rejected with a clear message and nothing changes
         (empty cart, not serviceable, out of stock, illegal status jump, ...).

 Non-functional requirements
   NFR1. Correct stock: two customers can never buy the same last item, and stock never goes negative.
   NFR2. Fast: store selection and search must be quick (the whole promise is "10 minutes").
   NFR3. Easy to extend: a new way to pick delivery partners = one new class, nothing else changes.
   NFR4. Money must be exact: no floating point (prices are stored in paise).
   NFR5. Safe with many users at once: the shared state (stock, partners) is protected.
   NFR6. All rules work without a UI (Main is the only place that prints).

 Out of scope (to keep it basic): login, payments, coupons, live map tracking, ratings, a database,
 substitutions, scheduled delivery, returns. (Some are covered in the follow-up questions, PART C.)

 ================================================================================================
 PART B - DESIGN, STEP BY STEP
 ================================================================================================

 STEP 1. FIND THE NOUNS   (nouns in the requirements become classes)
         Customer, Product, DarkStore, Cart, Order, OrderItem, DeliveryPartner, Location.

 STEP 2. THE KEY IDEA: STOCK LIVES IN THE DARK STORE, NOT IN THE PRODUCT
         "Milk" is one Product, but every dark store has its own count of it.
              Koramangala store: Milk 10      Indiranagar store: Milk 3
         So DarkStore holds  Map<Product, quantity>.   This is what makes "nearest store that has
         everything" possible.

 STEP 3. PICK THE STORE  (the heart of the design)
         1. Sort stores by distance from the customer.
         2. Ignore stores outside the service radius (5 km).
         3. Take the first store that has EVERY item in the cart.
         Not found?  Two different messages:  "not serviceable here"  vs  "out of stock nearby".

 STEP 4. RESERVE STOCK ALL-OR-NOTHING
         placeOrder checks and removes the stock in one protected step (synchronized).
         It either takes ALL items or NONE, so stock never goes negative and a half-order never exists.
         Cancel does the reverse: put the same quantities back.

 STEP 5. SNAPSHOT THE PRICE
         OrderItem copies the unit price when the order is placed. If the price changes tomorrow,
         yesterday's order still shows what the customer really paid.

 STEP 6. ORDER LIFECYCLE = A SMALL STATE MACHINE
         OrderStatus.canMoveTo() lists the legal next states, so an order can never jump from
         DELIVERED back to PACKING.

 STEP 7. PICK A DELIVERY PARTNER = STRATEGY PATTERN
         interface AssignmentStrategy -> NearestPartnerStrategy picks the closest free partner.
         Later: "least busy", "highest rated", ... = new class, nothing else changes.
         If everyone is busy the order goes to a FIFO waiting queue.

 STEP 8. ONE ENTRY POINT:  BlinkitService (facade)
         search, placeOrder, startPacking, pickUp, deliver, cancel. All public methods are
         synchronized so two threads cannot grab the same stock or the same partner (NFR1, NFR5).

 STEP 9. NOTIFY CUSTOMERS = OBSERVER PATTERN
         OrderObserver defines the notification contract. PushNotifier and ConsoleNotifier
         subscribe to order events. Order notifies observers when it is created and whenever
         its status changes, without knowing the details of each notification channel.

 ------------------------------------------------------------------------------------------------
 CLASSES AT A GLANCE

     Class                    Responsibility (one sentence)                      Knows about
     ----------------------   ------------------------------------------------   -----------------
     Location                 A point on the map + distance to another point     -
     Product                  What is sold: id, name, price (paise)              -
     Customer                 Who orders: name + delivery location               Location
     DarkStore                A small warehouse: location + stock per product    Product, Location
     Cart                     Items a customer wants (product -> quantity)       Product, Customer
     OrderItem                One order line: product, quantity, price snapshot  Product
     OrderStatus              PLACED, PACKING, OUT_FOR_DELIVERY, DELIVERED,      -
                              CANCELLED + the allowed transitions
     Order                    The whole order and its current status             DarkStore, OrderItem
     DeliveryPartner          A rider: location + free / busy                    Location
     AssignmentStrategy       Interface: how to pick a rider                     DeliveryPartner
      +- NearestPartnerStrategy  (one rule)
     BlinkitService           The service: the only class Main talks to          everything above
     Main                     Demo (the only place that prints)                  BlinkitService

 ------------------------------------------------------------------------------------------------
 DIAGRAM 1 - CLASS DIAGRAM   (v = "has / owns",  ^ = "implements")

                                 +------------------------------------+
                                 |        the service (facade)        |
                                 |           BlinkitService           |
                                 |------------------------------------|
                                 | - stores : List<DarkStore>         |
                                 | - partners : List<DeliveryPartner> |
                                 | - orders : Map<id, Order>          |
                                 | - waitingForPartner : Queue        |
                                 | - strategy : AssignmentStrategy    |
                                 |------------------------------------|
                                 | + search()   + placeOrder()        |
                                 | + startPacking()   + pickUp()      |
                                 | + deliver()   + cancel()           |
                                 +------------------------------------+
                                                    |
                                                    |
                  +---------------------------------+------------------------------+
                  v has many                        v has many                     v has many
   +-----------------------------+    +---------------------------+    +-----------------------+
   |          DarkStore          |    |           Order           |    |    DeliveryPartner    |
   |-----------------------------|    |---------------------------|    |-----------------------|
   | - location : Location       |    | - orderId, customer       |    | - location            |
   | - stock : Map<Product, qty> |    | - store : DarkStore       |    | - available : boolean |
   |-----------------------------|    | - items : List<OrderItem> |    |-----------------------|
   | + canFulfil(items)          |    | - status : OrderStatus    |    | + reserve()           |
   | + reserve(items)            |    | - partner                 |    | + release()           |
   | + restock(items)            |    | - deliveryFee             |    +-----------------------+
   | + search(keyword)           |    |---------------------------|                |
   +-----------------------------+    | + moveTo(next)            |                | picks a partner via
                  |                   | + canCancel()             |                |
                  | stocks many       +---------------------------+                |
                  |                                 |                              |
                  |                                 | has many                     |
                  v                                 v                              v
   +-----------------------------+    +---------------------------+    +----------------------------+
   |           Product           |    |         OrderItem         |    |       <<interface>>        |
   |-----------------------------|    |---------------------------|    |     AssignmentStrategy     |
   | - id, name                  |    | - product, quantity       |    |----------------------------|
   | - price (paise)             |    | - unitPrice (snapshot)    |    | + assign(pickup, partners) |
   +-----------------------------+    +---------------------------+    +----------------------------+
                                                                                      ^
                                                                                      | implements
                                                                       +---------------------------+
                                                                       |   NearestPartnerStrategy  |
                                                                       |---------------------------|
                                                                       | nearest free partner wins |
                                                                       +---------------------------+

   Customer and Cart (not in the diagram above):
        Customer --has a--> Location          Cart --belongs to--> Customer
        Cart holds   Map<Product, quantity>   and is turned into an Order by placeOrder(cart)

 ------------------------------------------------------------------------------------------------
 DIAGRAM 2 - HOW THE STORE IS PICKED  (placeOrder, STEP 3)

     cart + customer location
              |
              v
     sort all dark stores by distance (nearest first)
              |
              v
     +--> next store ---- distance > 5 km? ----YES----> stop looking (all further stores are farther)
     |         |
     |         NO
     |         v
     |    has ALL items in stock? ----YES----> USE THIS STORE ---> reserve stock, create order
     |         |
     |         NO
     +---------+

     Nothing found:
         no store was within 5 km     -> "Not serviceable at your location"
         stores nearby but no stock   -> "Some items are out of stock nearby"

 ------------------------------------------------------------------------------------------------
 DIAGRAM 3 - ORDER LIFECYCLE   (rules live in OrderStatus.canMoveTo)

   +--------+  startPacking  +---------+  pickUp (needs partner)  +------------------+  deliver  +-----------+
   | PLACED |--------------->| PACKING |------------------------->| OUT_FOR_DELIVERY |---------->| DELIVERED |
   +--------+                +---------+                          +------------------+           +-----------+
       |                          |
       | cancel                   | cancel                 (no cancel once the rider has the bag)
       v                          v
   +-----------------------------------+
   |             CANCELLED             |     stock goes back to the store, partner is freed
   +-----------------------------------+

 ------------------------------------------------------------------------------------------------
 DIAGRAM 4 - WHAT HAPPENS WHEN YOU PLACE AN ORDER

   Customer        BlinkitService          DarkStore            Strategy         DeliveryPartner
      |                  |                     |                    |                   |
      |-- placeOrder --->|                     |                    |                   |
      |     (cart)       |-- canFulfil(items)? |                    |                   |
      |                  |   (nearest store    |                    |                   |
      |                  |    first)           |                    |                   |
      |                  |<-- yes -------------|                    |                   |
      |                  |-- reserve(items) -->|  stock -= qty      |                   |
      |                  |                     |                    |                   |
      |                  |-- new Order (price snapshot, fee) -----> saved in orders map  |
      |                  |-- assign(store location, partners) ----->|                   |
      |                  |<-- nearest free partner -----------------|                   |
      |                  |-- reserve() ------------------------------------------------>|
      |<-- Order, ETA ---|                     |                    |                   |
      |                  |                     |                    |                   |
      |   (no free partner? the order joins waitingForPartner and is assigned
      |    automatically when a delivery finishes: deliver() -> release() -> next waiting order)

 ------------------------------------------------------------------------------------------------
 DESIGN IDEAS USED
   - Strategy        : AssignmentStrategy (pick a rider in any way you like).
   - State rule      : OrderStatus.canMoveTo() controls the allowed lifecycle.
   - Facade          : BlinkitService is the single entry point.
   - Snapshot        : OrderItem keeps the price paid.
   - All-or-nothing  : stock is reserved for the whole cart or not at all.
   - synchronized    : protects stock and partners from two threads at once.

 Possible tables (if stored in a database):
     products(id,name,price)   dark_stores(id,name,lat,lng)   inventory(store_id,product_id,qty)
     orders(id,customer_id,store_id,partner_id,status,fee,total)   order_items(order_id,product_id,qty,unit_price)
     delivery_partners(id,name,lat,lng,available)

 ================================================================================================
 PART C - FOLLOW-UP QUESTIONS (and good short answers)
 ================================================================================================

 Q1.  Two customers press "buy" at the same time for the LAST packet of milk. What happens?
      Only one gets it. reserve() checks ALL items and deducts them inside one synchronized
      method, so the second customer sees stock = 0 and gets "out of stock".
      In a real system the stock is in a database: use one atomic statement
          UPDATE inventory SET qty = qty - :n WHERE store_id = :s AND product_id = :p AND qty >= :n
      (0 rows updated = out of stock), or a row lock / optimistic version column.

 Q2.  What if the customer's payment fails after we reserved the stock?
      Reserve the stock first with a time limit (for example 5 minutes). If payment succeeds, confirm
      the order. If it fails or the time runs out, call restock() so the items go back on the shelf.
      With many services this is the SAGA pattern: every step has an "undo" step.

 Q3.  How do you find the nearest dark store quickly with thousands of stores?
      Not by looping over all of them. Index stores by location: a GEOHASH or H3 hex grid (see the
      hex-agent-search demo) - look only in the customer's cell and its neighbours. The loop in this
      file is fine for a handful of stores and keeps the code easy to read.

 Q4.  Why is the distance a straight line? Real roads are not straight.
      Straight-line distance is a quick filter. For the real ETA call a maps/routing service
      (road distance + live traffic). The Location class hides this, so only distanceTo() changes.

 Q5.  How would you choose a better delivery partner than "nearest"?
      Add a new AssignmentStrategy: least recent deliveries (fairness), best rating, or a score such as
          score = distance + 2 * (orders already assigned today)
      Batching two orders going the same way is another strategy. BlinkitService does not change.

 Q6.  An item is out of stock. Can we deliver the rest?
      Today the whole order is rejected (simple and predictable). Options: (1) tell the customer which
      items are missing and let them remove them, (2) offer a substitute product (e.g. another milk brand),
      (3) split the order across two stores (more delivery cost, so usually not done).

 Q7.  How do you add coupons or discounts?
      A DiscountStrategy interface (flat amount, percentage, free delivery) applied when the price is
      calculated in placeOrder. The code for the new rule lives in its own class.

 Q8.  How do you notify the customer when the status changes?
      Observer pattern: OrderObserver defines a common notification contract. BlinkitService
      registers ConsoleNotifier and PushNotifier; each new Order subscribes to them and notifies
      them when it is created or its status changes. Add SmsNotifier or EmailNotifier by implementing
      OrderObserver, without adding channel-specific logic to Order.

 Q9.  The customer double-taps "Place order". Do we get two orders?
      Use an IDEMPOTENCY KEY: the app sends a unique id with each checkout. The server stores it and,
      if the same id comes again, returns the first order instead of creating another one.

 Q10. How would search work with millions of products?
      Use a search engine (Elasticsearch / OpenSearch): prefix and typo-tolerant matching, ranking,
      and a filter for "in stock at this dark store". The service only asks the index and shows the result.

 Q11. How do you keep stock numbers correct in the store?
      Every scan when stock arrives or is picked updates the inventory. Add a low-stock alert and an
      automatic re-order when a quantity falls below a threshold. Periodic stock counts fix drift.

 Q12. Surge pricing / peak hours?
      A PricingStrategy for the delivery fee: it looks at the time of day, demand and free partners.
      Same idea as the discount strategy: a new class, not an if-else in placeOrder.

 Q13. How do you scale this to a whole country?
      Shard by CITY (or even by dark store). An order only ever touches one store's stock and one city's
      partners, so cities do not need to talk to each other. Cache the catalog and read the stock
      from a fast store (Redis) with the database as the source of truth.

 Q14. How do you test this design?
      Everything is plain Java without a UI: create stores and partners, call placeOrder, and assert.
      Tests that matter most: last item (two orders, one wins), cancel puts stock back, illegal status
      jump is rejected, order waits when no partner is free and gets one when a delivery completes.
*/

// ================================================================================================
// PART 1: SMALL BUILDING BLOCKS
// ================================================================================================

// A point on a flat map. x and y are in KILOMETRES to keep the numbers easy to read.
// (Real apps use latitude/longitude and a maps service - see follow-up Q4.)
class Location {
    final double x, y;

    Location(double x, double y) { this.x = x; this.y = y; }

    // Straight-line distance in km.
    double distanceTo(Location other) { return Math.hypot(x - other.x, y - other.y); }
}

// Helper for money. All prices are PAISE (1 rupee = 100 paise) stored in a long (NFR4).
class Money {
    static long rs(double rupees) { return Math.round(rupees * 100); }          // 30.50 -> 3050

    static String show(long paise) {                                             // 3050 -> "30.50"
        return String.format("%d.%02d", paise / 100, Math.abs(paise % 100));
    }
}

// Something we sell. Immutable. Two products are equal when their ids match, so a Product can be
// used as a key in a Map (cart, stock).
class Product {
    private final String id, name;
    private final long price;          // paise

    Product(String id, String name, long price) { this.id = id; this.name = name; this.price = price; }

    String getId()   { return id; }
    String getName() { return name; }
    long getPrice()  { return price; }

    @Override public boolean equals(Object o) { return o instanceof Product && ((Product) o).id.equals(id); }
    @Override public int hashCode() { return id.hashCode(); }
    @Override public String toString() { return name; }
}

// The person ordering. Needs a location so we can find the nearest dark store.
class Customer {
    private final String name;
    private final Location location;

    Customer(String name, Location location) { this.name = name; this.location = location; }

    String getName()       { return name; }
    Location getLocation() { return location; }
}


// ================================================================================================
// PART 2: DARK STORE  (STEP 2: stock lives here, one count per product)
// ================================================================================================
class DarkStore {
    private final String name;
    private final Location location;
    private final Map<Product, Integer> stock = new LinkedHashMap<>();   // product -> quantity on the shelf

    DarkStore(String name, Location location) { this.name = name; this.location = location; }

    String getName()       { return name; }
    Location getLocation() { return location; }

    // Stock arrives (or is added at start-up).
    synchronized void addStock(Product p, int qty) { stock.merge(p, qty, Integer::sum); }

    synchronized int stockOf(Product p) { return stock.getOrDefault(p, 0); }

    // Does this store have at least the wanted quantity of EVERY product?
    synchronized boolean canFulfil(Map<Product, Integer> wanted) {
        for (Map.Entry<Product, Integer> e : wanted.entrySet())
            if (stockOf(e.getKey()) < e.getValue()) return false;
        return true;
    }

    // STEP 4: take the stock out, ALL-OR-NOTHING. First check everything, then deduct.
    // 'synchronized' means only one thread can be inside at a time, so two customers can never
    // both take the last item (NFR1).
    synchronized void reserve(Map<Product, Integer> wanted) {
        if (!canFulfil(wanted)) throw new IllegalStateException("Stock changed, some items are no longer available");
        for (Map.Entry<Product, Integer> e : wanted.entrySet())
            stock.put(e.getKey(), stock.get(e.getKey()) - e.getValue());
    }

    // The reverse of reserve: put the items back (used when an order is cancelled).
    synchronized void restock(Map<Product, Integer> items) {
        for (Map.Entry<Product, Integer> e : items.entrySet()) addStock(e.getKey(), e.getValue());
    }

    // FR1: products whose name contains the keyword AND that are in stock here.
    synchronized List<Product> search(String keyword) {
        List<Product> found = new ArrayList<>();
        String k = keyword.toLowerCase();
        for (Map.Entry<Product, Integer> e : stock.entrySet())
            if (e.getValue() > 0 && e.getKey().getName().toLowerCase().contains(k)) found.add(e.getKey());
        return found;
    }
}


// ================================================================================================
// PART 3: CART
// ================================================================================================

// What the customer wants to buy (FR2). It is only a wish list: stock is NOT reserved until placeOrder.
class Cart {
    private final Customer customer;
    private final Map<Product, Integer> items = new LinkedHashMap<>();

    Cart(Customer customer) { this.customer = customer; }

    // Adding the same product again increases the quantity.
    void add(Product p, int qty) {
        if (qty <= 0) throw new IllegalArgumentException("Quantity must be positive");
        items.merge(p, qty, Integer::sum);
    }

    void remove(Product p) { items.remove(p); }

    boolean isEmpty()                { return items.isEmpty(); }
    void clear()                     { items.clear(); }
    Customer getCustomer()           { return customer; }
    Map<Product, Integer> getItems() { return items; }
}


// ================================================================================================
// PART 4: ORDER  (STEP 5 price snapshot, STEP 6 lifecycle)
// ================================================================================================

// STEP 6: the allowed lifecycle. canMoveTo lists the legal next states.
enum OrderStatus {
    PLACED, PACKING, OUT_FOR_DELIVERY, DELIVERED, CANCELLED;

    boolean canMoveTo(OrderStatus next) {
        switch (this) {
            case PLACED:           return next == PACKING || next == CANCELLED;
            case PACKING:          return next == OUT_FOR_DELIVERY || next == CANCELLED;
            case OUT_FOR_DELIVERY: return next == DELIVERED;      // no cancel once the rider has the bag
            default:               return false;                  // DELIVERED and CANCELLED are final
        }
    }
}

// One line of an order. Copies the price at order time (STEP 5).
class OrderItem {
    private final Product product;
    private final int quantity;
    private final long unitPrice;        // paise, copied from the product at order time

    OrderItem(Product product, int quantity) {
        this.product = product;
        this.quantity = quantity;
        this.unitPrice = product.getPrice();
    }

    Product getProduct() { return product; }
    int getQuantity()    { return quantity; }
    long total()         { return unitPrice * quantity; }
}

// ================================================================================================
// PART 4A: ORDER NOTIFICATIONS (OBSERVER PATTERN)
// ================================================================================================

// Every notification channel implements this interface. Order does not know how a notification
// is delivered; it only publishes the event to its observers.
interface OrderObserver {
    void onOrderEvent(Order order, OrderStatus previousStatus, OrderStatus currentStatus);
}

class ConsoleNotifier implements OrderObserver {
    @Override
    public void onOrderEvent(Order order, OrderStatus previousStatus, OrderStatus currentStatus) {
        String event = previousStatus == null ? "created" : "status changed";
        System.out.println("[Console notification] Order " + order.getOrderId()
                + " " + event + ": " + currentStatus);
    }
}

class PushNotifier implements OrderObserver {
    @Override
    public void onOrderEvent(Order order, OrderStatus previousStatus, OrderStatus currentStatus) {
        String event = previousStatus == null ? "created" : "status changed";
        System.out.println("[Push notification] Customer "
                + order.getCustomer().getName() + " — order " + order.getOrderId()
                + " " + event + ": " + currentStatus);
    }
}


// ================================================================================================
// PART 4B: ORDER  (STEP 5 price snapshot, STEP 6 lifecycle)
// ================================================================================================
class Order {
    private final String orderId;
    private final Customer customer;
    private final DarkStore store;
    private final List<OrderItem> items;
    private final long deliveryFee;
    private OrderStatus status = OrderStatus.PLACED;
    private DeliveryPartner partner;         // null until one is assigned
    private final List<OrderObserver> observers = new ArrayList<>();

    Order(String orderId, Customer customer, DarkStore store, List<OrderItem> items, long deliveryFee) {
        this.orderId = orderId; this.customer = customer; this.store = store;
        this.items = items; this.deliveryFee = deliveryFee;
    }

    long subtotal()    { long sum = 0; for (OrderItem i : items) sum += i.total(); return sum; }
    long totalAmount() { return subtotal() + deliveryFee; }

    boolean canCancel() { return status.canMoveTo(OrderStatus.CANCELLED); }

    void addObserver(OrderObserver observer) {
        observers.add(Objects.requireNonNull(observer));
    }

    // Called once after the order is registered with the service.
    void notifyCreated() {
        notifyObservers(null, status);
    }

    void moveTo(OrderStatus next) {
        if (!status.canMoveTo(next))
            throw new IllegalStateException("Order " + orderId + " cannot go from " + status + " to " + next);
        OrderStatus previous = status;
        status = next;
        notifyObservers(previous, next);
    }

    private void notifyObservers(OrderStatus previous, OrderStatus current) {
        for (OrderObserver observer : observers) {
            try {
                observer.onOrderEvent(this, previous, current);
            } catch (RuntimeException ex) {
                // A notification failure should not undo a valid order-state transition.
                System.err.println("Notification failed for order " + orderId + ": " + ex.getMessage());
            }
        }
    }

    // The ordered quantities as a map, used to put stock back on cancel.
    Map<Product, Integer> itemQuantities() {
        Map<Product, Integer> m = new LinkedHashMap<>();
        for (OrderItem i : items) m.put(i.getProduct(), i.getQuantity());
        return m;
    }

    String getOrderId()          { return orderId; }
    Customer getCustomer()       { return customer; }
    DarkStore getStore()         { return store; }
    long getDeliveryFee()        { return deliveryFee; }
    OrderStatus getStatus()      { return status; }
    DeliveryPartner getPartner() { return partner; }
    void setPartner(DeliveryPartner p) { this.partner = p; }
}


// ================================================================================================
// PART 5: DELIVERY PARTNERS  (STEP 7: Strategy pattern)
// ================================================================================================
class DeliveryPartner {
    private final String name;
    private Location location;
    private boolean available = true;

    DeliveryPartner(String name, Location location) { this.name = name; this.location = location; }

    synchronized boolean isAvailable() { return available; }

    // Mark as busy. Throws if somebody else already took this partner.
    synchronized void reserve() {
        if (!available) throw new IllegalStateException(name + " is already busy");
        available = false;
    }
    synchronized void release(Location nowAt) { available = true; location = nowAt; }

    String getName()       { return name; }
    Location getLocation() { return location; }
}

// How to pick a delivery partner. 'pickup' is where the order is waiting (the dark store).
interface AssignmentStrategy {
    Optional<DeliveryPartner> assign(Location pickup, List<DeliveryPartner> partners);
}

// The free partner closest to the store wins.
class NearestPartnerStrategy implements AssignmentStrategy {
    @Override
    public Optional<DeliveryPartner> assign(Location pickup, List<DeliveryPartner> partners) {
        DeliveryPartner best = null;
        for (DeliveryPartner p : partners) {
            if (!p.isAvailable()) continue;
            if (best == null || p.getLocation().distanceTo(pickup) < best.getLocation().distanceTo(pickup))
                best = p;
        }
        return Optional.ofNullable(best);
    }
}


// ================================================================================================
// PART 6: BLINKIT SERVICE  (STEP 8: the only class Main talks to)
// ================================================================================================
class BlinkitService {
    private static final double SERVICE_RADIUS_KM = 5.0;            // we only deliver within 5 km of a dark store
    private static final long FREE_DELIVERY_ABOVE = Money.rs(199);  // cart value from which delivery is free
    private static final long DELIVERY_FEE = Money.rs(25);
    private static final int PACKING_MINUTES = 4;                   // time to pick and pack the order
    private static final int MINUTES_PER_KM = 3;                    // rider speed

    private final List<DarkStore> stores = new ArrayList<>();
    private final List<DeliveryPartner> partners = new ArrayList<>();
    private final AssignmentStrategy strategy;
    private final List<OrderObserver> orderObservers = new ArrayList<>();
    private final Map<String, Order> orders = new HashMap<>();
    private final Deque<Order> waitingForPartner = new ArrayDeque<>();   // FIFO: longest waiting first
    private final AtomicInteger seq = new AtomicInteger(1);

    BlinkitService(AssignmentStrategy strategy) { this.strategy = strategy; }

    void addStore(DarkStore s)           { stores.add(s); }
    void addPartner(DeliveryPartner p)   { partners.add(p); }

    // Register notification channels once; each newly created order subscribes to them.
    void addOrderObserver(OrderObserver observer) {
        orderObservers.add(Objects.requireNonNull(observer));
    }

    // ---- FR1: SEARCH ------------------------------------------------------------------------
    // Searches only in the customer's nearest serviceable store, so we never show an item that
    // cannot be delivered.
    synchronized List<Product> search(Customer customer, String keyword) {
        DarkStore store = nearestStore(customer);
        return store.search(keyword);
    }

    // ---- FR3 + FR4: PLACE AN ORDER ------------------------------------------------------------
    synchronized Order placeOrder(Cart cart) {
        if (cart.isEmpty()) throw new IllegalArgumentException("Your cart is empty");

        // Step 3: nearest store that has everything.
        DarkStore store = selectStore(cart);

        // Step 4: take the stock out (all or nothing).
        store.reserve(cart.getItems());

        // Step 5: build the order lines (they copy today's prices).
        List<OrderItem> lines = new ArrayList<>();
        for (Map.Entry<Product, Integer> e : cart.getItems().entrySet())
            lines.add(new OrderItem(e.getKey(), e.getValue()));

        long subtotal = 0;
        for (OrderItem i : lines) subtotal += i.total();
        long fee = subtotal >= FREE_DELIVERY_ABOVE ? 0 : DELIVERY_FEE;

        Order order = new Order("BLK-" + seq.getAndIncrement(), cart.getCustomer(), store, lines, fee);
        for (OrderObserver observer : orderObservers) {
            order.addObserver(observer);
        }
        orders.put(order.getOrderId(), order);
        order.notifyCreated();  // Observer pattern: publish the initial PLACED event
        cart.clear();

        tryAssign(order);       // Step 7: find a rider, or wait in the queue
        return order;
    }

    // ---- FR5: LIFECYCLE -----------------------------------------------------------------------
    synchronized void startPacking(String orderId) {
        find(orderId).moveTo(OrderStatus.PACKING);
    }

    synchronized void pickUp(String orderId) {
        Order order = find(orderId);
        if (order.getPartner() == null)
            throw new IllegalStateException("No delivery partner assigned to " + orderId + " yet");
        order.moveTo(OrderStatus.OUT_FOR_DELIVERY);
    }

    synchronized void deliver(String orderId) {
        Order order = find(orderId);
        order.moveTo(OrderStatus.DELIVERED);
        // The rider is now standing at the customer's door and is free for the next order.
        releasePartner(order.getPartner(), order.getCustomer().getLocation());
    }

    // ---- FR7: CANCEL ---------------------------------------------------------------------------
    // Returns false if the order can no longer be cancelled.
    synchronized boolean cancel(String orderId) {
        Order order = find(orderId);
        if (!order.canCancel()) return false;

        order.moveTo(OrderStatus.CANCELLED);
        order.getStore().restock(order.itemQuantities());        // the items go back on the shelf
        waitingForPartner.remove(order);                         // it may have been waiting for a rider
        DeliveryPartner p = order.getPartner();
        if (p != null) {
            order.setPartner(null);
            releasePartner(p, p.getLocation());                  // free the rider, next waiting order gets him
        }
        return true;
    }

    // ---- FR6: ETA -------------------------------------------------------------------------------
    // packing time + riding time from the store to the customer.
    int etaMinutes(Order order) {
        double km = order.getStore().getLocation().distanceTo(order.getCustomer().getLocation());
        return PACKING_MINUTES + (int) Math.ceil(km * MINUTES_PER_KM);
    }

    // ---- helpers ---------------------------------------------------------------------------------

    // STEP 3 from the design: nearest store within the radius that has every item.
    private DarkStore selectStore(Cart cart) {
        boolean anyStoreInRadius = false;
        for (DarkStore s : storesNearestFirst(cart.getCustomer().getLocation())) {
            double km = s.getLocation().distanceTo(cart.getCustomer().getLocation());
            if (km > SERVICE_RADIUS_KM) break;                   // sorted, so every later store is even farther
            anyStoreInRadius = true;
            if (s.canFulfil(cart.getItems())) return s;
        }
        if (!anyStoreInRadius) throw new IllegalStateException("Not serviceable at your location");
        throw new IllegalStateException("Some items are out of stock nearby");
    }

    // The closest dark store that is within the radius (used by search).
    private DarkStore nearestStore(Customer customer) {
        List<DarkStore> sorted = storesNearestFirst(customer.getLocation());
        if (sorted.isEmpty() || sorted.get(0).getLocation().distanceTo(customer.getLocation()) > SERVICE_RADIUS_KM)
            throw new IllegalStateException("Not serviceable at your location");
        return sorted.get(0);
    }

    private List<DarkStore> storesNearestFirst(Location from) {
        List<DarkStore> sorted = new ArrayList<>(stores);
        sorted.sort(Comparator.comparingDouble(s -> s.getLocation().distanceTo(from)));
        return sorted;
    }

    // Ask the strategy for a rider. If nobody is free, the order waits in the queue.
    private void tryAssign(Order order) {
        Optional<DeliveryPartner> p = strategy.assign(order.getStore().getLocation(), partners);
        if (p.isPresent()) {
            p.get().reserve();
            order.setPartner(p.get());
        } else {
            waitingForPartner.add(order);
        }
    }

    // A rider became free: set him free and hand him to the longest-waiting order.
    private void releasePartner(DeliveryPartner p, Location nowAt) {
        p.release(nowAt);
        Order next = waitingForPartner.poll();
        if (next != null) tryAssign(next);
    }

    private Order find(String orderId) {
        Order o = orders.get(orderId);
        if (o == null) throw new IllegalArgumentException("Unknown order: " + orderId);
        return o;
    }
}


// ================================================================================================
// PART 7: DEMO  (the only place that prints)
// ================================================================================================
public class Main {
    // Runs an action and prints the rejection message if it throws (used for the "bad" cases).
    static void tryIt(String what, Runnable action) {
        try { action.run(); }
        catch (RuntimeException e) { System.out.println("rejected: " + what + " -> " + e.getMessage()); }
    }

    static void printOrder(BlinkitService app, Order o) {
        System.out.println(o.getOrderId() + " from " + o.getStore().getName()
                + " | subtotal " + Money.show(o.subtotal()) + " + delivery " + Money.show(o.getDeliveryFee())
                + " = " + Money.show(o.totalAmount())
                + " | ETA " + app.etaMinutes(o) + " min"
                + " | rider: " + (o.getPartner() == null ? "WAITING for a free rider" : o.getPartner().getName()));
    }

    public static void main(String[] args) {
        // ---- set up the city: 2 dark stores, 2 riders, 5 products ----
        BlinkitService app = new BlinkitService(new NearestPartnerStrategy());
        // Observer pattern: add notification channels without changing order lifecycle logic.
        app.addOrderObserver(new ConsoleNotifier());
        app.addOrderObserver(new PushNotifier());

        DarkStore koramangala = new DarkStore("Koramangala store", new Location(0, 0));
        DarkStore indiranagar = new DarkStore("Indiranagar store", new Location(4, 0));
        app.addStore(koramangala);
        app.addStore(indiranagar);

        Product milk  = new Product("P1", "Amul Milk 1L",    Money.rs(30));
        Product bread = new Product("P2", "Brown Bread",     Money.rs(45));
        Product eggs  = new Product("P3", "Eggs (12)",       Money.rs(90));
        Product chips = new Product("P4", "Lays Chips",      Money.rs(20));
        Product rice  = new Product("P5", "Basmati Rice 5kg", Money.rs(520));

        koramangala.addStock(milk, 10);  koramangala.addStock(bread, 5);  koramangala.addStock(eggs, 4);
        koramangala.addStock(chips, 20); koramangala.addStock(rice, 1);
        indiranagar.addStock(milk, 3);   indiranagar.addStock(eggs, 6);   indiranagar.addStock(chips, 8);

        app.addPartner(new DeliveryPartner("Ravi",  new Location(0.5, 0)));
        app.addPartner(new DeliveryPartner("Suresh", new Location(4, 0.5)));

        Customer asha  = new Customer("Asha",  new Location(1, 0));       // 1 km from Koramangala
        Customer rahul = new Customer("Rahul", new Location(4.5, 0.5));   // right next to Indiranagar
        Customer far   = new Customer("Meera", new Location(30, 30));     // outside every store's radius

        System.out.println("=== 1) search: Asha looks for 'milk' (nearest store = Koramangala) ===");
        for (Product p : app.search(asha, "milk"))
            System.out.println("   " + p + "  Rs " + Money.show(p.getPrice()) + "  (" + koramangala.stockOf(p) + " in stock)");

        System.out.println("\n=== 2) place an order: 2 milk + 1 bread = 105.00 (below 199, so delivery fee applies) ===");
        Cart cart = new Cart(asha);
        cart.add(milk, 2);
        cart.add(bread, 1);
        Order o1 = app.placeOrder(cart);
        printOrder(app, o1);
        System.out.println("milk left at Koramangala: " + koramangala.stockOf(milk) + " (was 10)");

        System.out.println("\n=== 3) a big cart gets free delivery: 1 rice 520.00 ===");
        Cart big = new Cart(asha);
        big.add(rice, 1);
        Order o2 = app.placeOrder(big);
        printOrder(app, o2);

        System.out.println("\n=== 4) the last item: rice is now sold out at Koramangala ===");
        Cart again = new Cart(asha);
        again.add(rice, 1);
        tryIt("buy the last rice again", () -> app.placeOrder(again));

        System.out.println("\n=== 5) no free rider: both riders are busy, so the next order waits ===");
        Cart c3 = new Cart(rahul);
        c3.add(chips, 3);
        Order o3 = app.placeOrder(c3);
        printOrder(app, o3);

        System.out.println("\n=== 6) o1 goes through its lifecycle; delivering frees a rider for the waiting order ===");
        app.startPacking(o1.getOrderId());
        app.pickUp(o1.getOrderId());
        app.deliver(o1.getOrderId());
        System.out.println(o1.getOrderId() + " is " + o1.getStatus());
        System.out.println(o3.getOrderId() + " now has rider: " + (o3.getPartner() == null ? "nobody" : o3.getPartner().getName()));

        System.out.println("\n=== 7) cancel puts the stock back (o2 = the rice order) ===");
        System.out.println("rice at Koramangala before cancel: " + koramangala.stockOf(rice));
        System.out.println("cancelled? " + app.cancel(o2.getOrderId()));
        System.out.println("rice at Koramangala after cancel:  " + koramangala.stockOf(rice));
        System.out.println("cancel the delivered o1? " + app.cancel(o1.getOrderId()) + "  (not allowed)");

        System.out.println("\n=== 8) invalid actions are rejected ===");
        tryIt("empty cart", () -> app.placeOrder(new Cart(asha)));
        Cart farCart = new Cart(far);
        farCart.add(milk, 1);
        tryIt("customer far away", () -> app.placeOrder(farCart));
        Cart tooMany = new Cart(rahul);
        tooMany.add(eggs, 20);
        tryIt("20 eggs (no store has that many)", () -> app.placeOrder(tooMany));
        tryIt("deliver an order that was never packed", () -> app.deliver(o3.getOrderId()));
        tryIt("search from far away", () -> app.search(far, "milk"));
    }
}
