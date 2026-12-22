package io.github.mars090.engine;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.OptionalLong;
import java.util.TreeMap;

/** Limit order book for one symbol. Prices are integer ticks. Not thread-safe. */
public final class OrderBook {

    private static final class Order {
        final long id;
        long remaining;

        Order(long id, long remaining) {
            this.id = id;
            this.remaining = remaining;
        }
    }

    private final TreeMap<Long, ArrayDeque<Order>> bids = new TreeMap<>(Comparator.reverseOrder());
    private final TreeMap<Long, ArrayDeque<Order>> asks = new TreeMap<>();

    /** Matches a limit order against the other side, then rests whatever is left. */
    public List<Trade> submit(long id, Side side, long price, long quantity) {
        if (price <= 0 || quantity <= 0) {
            throw new IllegalArgumentException("price and quantity must be positive");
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
                if (queue.isEmpty()) {
                    opposite.pollFirstEntry();
                }
            }
        }

        if (remaining > 0) {
            levels(side).computeIfAbsent(price, p -> new ArrayDeque<>()).add(new Order(id, remaining));
        }
        return trades;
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
