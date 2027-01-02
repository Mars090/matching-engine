package io.github.mars090.engine;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.NavigableMap;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.TreeMap;

/** Limit order book for one symbol. Prices are integer ticks. Not thread-safe. */
public final class OrderBook {

    private static final class Order {
        final long id;
        final Side side;
        final long price;
        long remaining;
        Queue queue;
        Order previous;
        Order next;
        Order nextInBucket;

        Order(long id, Side side, long price, long remaining) {
            this.id = id;
            this.side = side;
            this.price = price;
            this.remaining = remaining;
        }
    }

    /** The orders at one price, oldest first. The links are in the orders, so removing one needs no search. */
    private static final class Queue {
        Order first;
        Order last;

        void add(Order order) {
            order.queue = this;
            order.previous = last;
            if (last == null) {
                first = order;
            } else {
                last.next = order;
            }
            last = order;
        }

        void remove(Order order) {
            if (order.previous == null) {
                first = order.next;
            } else {
                order.previous.next = order.next;
            }
            if (order.next == null) {
                last = order.previous;
            } else {
                order.next.previous = order.previous;
            }
        }

        boolean isEmpty() {
            return first == null;
        }
    }

    /**
     * Finds resting orders by id. A HashMap would allocate a Long and a node for each order, so this is a hash table
     * with long keys, and the orders in a bucket link to each other.
     */
    private static final class OrderIndex {
        private Order[] buckets = new Order[16];
        private int size;

        Order get(long id) {
            Order order = buckets[bucket(id)];
            while (order != null && order.id != id) {
                order = order.nextInBucket;
            }
            return order;
        }

        /** The id must not be in the index already. */
        void add(Order order) {
            if (size == buckets.length) {
                grow();
            }
            link(order);
            size++;
        }

        /** Returns the removed order, or null if there is none with this id. */
        Order remove(long id) {
            int bucket = bucket(id);
            Order previous = null;
            Order order = buckets[bucket];
            while (order != null && order.id != id) {
                previous = order;
                order = order.nextInBucket;
            }
            if (order == null) {
                return null;
            }
            if (previous == null) {
                buckets[bucket] = order.nextInBucket;
            } else {
                previous.nextInBucket = order.nextInBucket;
            }
            size--;
            return order;
        }

        private void grow() {
            Order[] old = buckets;
            buckets = new Order[old.length * 2];
            for (Order order : old) {
                while (order != null) {
                    Order next = order.nextInBucket;
                    link(order);
                    order = next;
                }
            }
        }

        private void link(Order order) {
            int bucket = bucket(order.id);
            order.nextInBucket = buckets[bucket];
            buckets[bucket] = order;
        }

        private int bucket(long id) {
            // multiplying by a large odd number and keeping the top bits spreads out ids that follow a pattern
            return (int) ((id * 0x9E3779B97F4A7C15L) >>> (Long.numberOfLeadingZeros(buckets.length) + 1));
        }
    }

    private final TreeMap<Long, Queue> bids = new TreeMap<>(Comparator.reverseOrder());
    private final TreeMap<Long, Queue> asks = new TreeMap<>();
    private final OrderIndex resting = new OrderIndex();

    /**
     * Matches a limit order against the other side, then rests whatever is left.
     *
     * @throws IllegalArgumentException if an order with this id is still in the book
     */
    public List<Trade> submit(long id, Side side, long price, long quantity) {
        return submit(id, side, price, quantity, true);
    }

    /**
     * Immediate-or-cancel: matches like a limit order, then drops whatever is left instead of resting it.
     *
     * @throws IllegalArgumentException if an order with this id is still in the book
     */
    public List<Trade> submitIoc(long id, Side side, long price, long quantity) {
        return submit(id, side, price, quantity, false);
    }

    /**
     * Trades at the best prices available until filled or the other side is empty. Never rests.
     *
     * @throws IllegalArgumentException if an order with this id is still in the book
     */
    public List<Trade> submitMarket(long id, Side side, long quantity) {
        // the worst legal price for each side, so the limit check never stops it
        return submitIoc(id, side, side == Side.BUY ? Long.MAX_VALUE : 1, quantity);
    }

    /**
     * Fill-or-kill: trades the whole quantity at this price or better, or does nothing and returns no trades.
     *
     * @throws IllegalArgumentException if an order with this id is still in the book
     */
    public List<Trade> submitFok(long id, Side side, long price, long quantity) {
        validate(id, price, quantity);
        return canFill(side, price, quantity) ? submitIoc(id, side, price, quantity) : List.of();
    }

    /**
     * Rests the whole order, or returns false and does nothing if any of it would trade straight away.
     *
     * @throws IllegalArgumentException if an order with this id is still in the book
     */
    public boolean submitPostOnly(long id, Side side, long price, long quantity) {
        validate(id, price, quantity);
        if (!crossing(side, price).isEmpty()) {
            return false;
        }
        submit(id, side, price, quantity);
        return true;
    }

    private boolean canFill(Side side, long price, long quantity) {
        // counts down from quantity because adding up the level sizes could overflow a long
        long needed = quantity;
        for (var queue : crossing(side, price).values()) {
            for (Order maker = queue.first; maker != null; maker = maker.next) {
                needed -= maker.remaining;
                if (needed <= 0) {
                    return true;
                }
            }
        }
        return false;
    }

    /** The levels an order at this price could trade with, best first. */
    private NavigableMap<Long, Queue> crossing(Side side, long price) {
        return levels(side == Side.BUY ? Side.SELL : Side.BUY).headMap(price, true);
    }

    private static void requirePositive(long price, long quantity) {
        if (price <= 0 || quantity <= 0) {
            throw new IllegalArgumentException("price and quantity must be positive");
        }
    }

    private void validate(long id, long price, long quantity) {
        requirePositive(price, quantity);
        if (resting.get(id) != null) {
            throw new IllegalArgumentException("order " + id + " is already in the book");
        }
    }

    private List<Trade> submit(long id, Side side, long price, long quantity, boolean restRemainder) {
        validate(id, price, quantity);
        // most orders don't trade, so the list is only created for the first trade
        List<Trade> trades = List.of();
        var opposite = levels(side == Side.BUY ? Side.SELL : Side.BUY);
        long remaining = quantity;

        while (remaining > 0 && !opposite.isEmpty()) {
            var best = opposite.firstEntry();
            long bestPrice = best.getKey();
            if (side == Side.BUY ? bestPrice > price : bestPrice < price) {
                break;
            }
            var queue = best.getValue();
            Order maker = queue.first;
            long filled = Math.min(remaining, maker.remaining);
            if (trades.isEmpty()) {
                trades = new ArrayList<>();
            }
            trades.add(new Trade(maker.id, id, bestPrice, filled));
            remaining -= filled;
            maker.remaining -= filled;
            if (maker.remaining == 0) {
                queue.remove(maker);
                resting.remove(maker.id);
                if (queue.isEmpty()) {
                    opposite.pollFirstEntry();
                }
            }
        }

        if (remaining > 0 && restRemainder) {
            rest(id, side, price, remaining);
        }
        return trades;
    }

    /** Adds an order to the back of its price level without matching it, even if it crosses the other side. */
    void rest(long id, Side side, long price, long quantity) {
        validate(id, price, quantity);
        Order order = new Order(id, side, price, quantity);
        levels(side).computeIfAbsent(price, p -> new Queue()).add(order);
        resting.add(order);
    }

    /** Takes quantity off a resting order, wherever it is in the queue, and removes the order once nothing is left. */
    void reduce(long id, long quantity) {
        Order order = find(id);
        if (quantity > order.remaining) {
            throw new IllegalArgumentException(
                    "order " + id + " has " + order.remaining + " left, cannot take off " + quantity);
        }
        order.remaining -= quantity;
        if (order.remaining == 0) {
            cancel(id);
        }
    }

    /** Swaps a resting order for a new one on the same side, at the back of the queue, without matching it. */
    void replace(long oldId, long newId, long price, long quantity) {
        // rests the new order first, so a bad replace can't lose the old one
        rest(newId, find(oldId).side, price, quantity);
        cancel(oldId);
    }

    private Order find(long id) {
        Order order = resting.get(id);
        if (order == null) {
            throw new IllegalArgumentException("order " + id + " is not in the book");
        }
        return order;
    }

    /** Removes a resting order. Returns false if it is not in the book, for example because it already filled. */
    public boolean cancel(long id) {
        Order order = resting.remove(id);
        if (order == null) {
            return false;
        }
        order.queue.remove(order);
        if (order.queue.isEmpty()) {
            levels(order.side).remove(order.price);
        }
        return true;
    }

    /**
     * Changes the price and unfilled quantity of a resting order. Lowering only the quantity keeps its place in the
     * queue. A new price or a larger quantity sends it in again as a limit order, so it can trade straight away.
     *
     * @return the trades it caused, or empty if the order is not in the book, for example because it already filled
     */
    public Optional<List<Trade>> amend(long id, long price, long quantity) {
        // checked before the cancel below, so a bad amend can't lose the order
        requirePositive(price, quantity);
        Order order = resting.get(id);
        if (order == null) {
            return Optional.empty();
        }
        if (price == order.price && quantity <= order.remaining) {
            order.remaining = quantity;
            return Optional.of(List.of());
        }
        cancel(id);
        return Optional.of(submit(id, order.side, price, quantity));
    }

    public OptionalLong bestPrice(Side side) {
        var levels = levels(side);
        return levels.isEmpty() ? OptionalLong.empty() : OptionalLong.of(levels.firstKey());
    }

    public long quantityAt(Side side, long price) {
        var queue = levels(side).get(price);
        return queue == null ? 0 : total(queue);
    }

    /**
     * The best {@code maxLevels} price levels on one side, best first, or fewer if the side has fewer. The list is a
     * copy, so later orders don't change it.
     *
     * @throws IllegalArgumentException if maxLevels is negative
     */
    public List<Level> depth(Side side, int maxLevels) {
        return levels(side).entrySet().stream()
                .limit(maxLevels)
                .map(e -> new Level(e.getKey(), total(e.getValue())))
                .toList();
    }

    private static long total(Queue queue) {
        long total = 0;
        for (Order order = queue.first; order != null; order = order.next) {
            total += order.remaining;
        }
        return total;
    }

    private TreeMap<Long, Queue> levels(Side side) {
        return side == Side.BUY ? bids : asks;
    }
}
