package io.github.mars090.engine;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.TreeMap;

/** Limit order book for one symbol. Prices are integer ticks. Not thread-safe. */
public final class OrderBook {

    private static final class Order {
        final long id;
        final Side side;
        final long price;
        long remaining;

        Order(long id, Side side, long price, long remaining) {
            this.id = id;
            this.side = side;
            this.price = price;
            this.remaining = remaining;
        }
    }

    private final TreeMap<Long, ArrayDeque<Order>> bids = new TreeMap<>(Comparator.reverseOrder());
    private final TreeMap<Long, ArrayDeque<Order>> asks = new TreeMap<>();
    private final Map<Long, Order> resting = new HashMap<>();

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

    private List<Trade> submit(long id, Side side, long price, long quantity, boolean restRemainder) {
        if (price <= 0 || quantity <= 0) {
            throw new IllegalArgumentException("price and quantity must be positive");
        }
        if (resting.containsKey(id)) {
            throw new IllegalArgumentException("order " + id + " is already in the book");
        }
        List<Trade> trades = new ArrayList<>();
        var opposite = levels(side == Side.BUY ? Side.SELL : Side.BUY);
        long remaining = quantity;

        while (remaining > 0 && !opposite.isEmpty()) {
            var best = opposite.firstEntry();
            long bestPrice = best.getKey();
            if (side == Side.BUY ? bestPrice > price : bestPrice < price) {
                break;
            }
            var queue = best.getValue();
            Order maker = queue.peek();
            long filled = Math.min(remaining, maker.remaining);
            trades.add(new Trade(maker.id, id, bestPrice, filled));
            remaining -= filled;
            maker.remaining -= filled;
            if (maker.remaining == 0) {
                queue.remove();
                resting.remove(maker.id);
                if (queue.isEmpty()) {
                    opposite.pollFirstEntry();
                }
            }
        }

        if (remaining > 0 && restRemainder) {
            Order order = new Order(id, side, price, remaining);
            levels(side).computeIfAbsent(price, p -> new ArrayDeque<>()).add(order);
            resting.put(id, order);
        }
        return trades;
    }

    /** Removes a resting order. Returns false if it is not in the book, for example because it already filled. */
    public boolean cancel(long id) {
        Order order = resting.remove(id);
        if (order == null) {
            return false;
        }
        var levels = levels(order.side);
        var queue = levels.get(order.price);
        // shortcut: scans the whole price level, switch to linked lists when cancels at deep levels get slow
        queue.remove(order);
        if (queue.isEmpty()) {
            levels.remove(order.price);
        }
        return true;
    }

    public OptionalLong bestPrice(Side side) {
        var levels = levels(side);
        return levels.isEmpty() ? OptionalLong.empty() : OptionalLong.of(levels.firstKey());
    }

    public long quantityAt(Side side, long price) {
        var queue = levels(side).get(price);
        return queue == null ? 0 : queue.stream().mapToLong(o -> o.remaining).sum();
    }

    private TreeMap<Long, ArrayDeque<Order>> levels(Side side) {
        return side == Side.BUY ? bids : asks;
    }
}
