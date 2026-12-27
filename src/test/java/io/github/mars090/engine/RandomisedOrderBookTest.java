package io.github.mars090.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Random;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;

/** Sends the same random orders to the real book and to a slow, obvious one, and checks they always agree. */
class RandomisedOrderBookTest {

    private static final int RUNS = 200;
    private static final int STEPS = 1_000;
    // few prices and ids, so orders often cross, share a level, reuse an id or hit a cancel
    private static final int MAX_PRICE = 10;
    private static final int MAX_ID = 40;
    private static final int MAX_QUANTITY = 20;

    @Test
    void agreesWithTheReferenceBook() {
        for (int seed = 0; seed < RUNS; seed++) {
            Random random = new Random(seed);
            OrderBook book = new OrderBook();
            ReferenceBook reference = new ReferenceBook();
            for (int step = 0; step < STEPS; step++) {
                String where = "seed " + seed + ", step " + step;
                sendSameOrder(random, book, reference, where);
                assertSameLevels(reference, book, where);
            }
            // emptying both books shows whether the queues were in the same order
            for (Side side : Side.values()) {
                assertEquals(
                        reference.submit(0, side, side == Side.BUY ? MAX_PRICE : 1, Long.MAX_VALUE, false),
                        book.submitMarket(0, side, Long.MAX_VALUE),
                        "seed " + seed + ", emptying the book");
            }
        }
    }

    private static void sendSameOrder(Random random, OrderBook book, ReferenceBook reference, String where) {
        long id = 1 + random.nextInt(MAX_ID);
        Side side = random.nextBoolean() ? Side.BUY : Side.SELL;
        long price = 1 + random.nextInt(MAX_PRICE);
        long quantity = 1 + random.nextInt(MAX_QUANTITY);

        switch (random.nextInt(10)) {
            case 0, 1, 2 -> assertSame(where + ", limit",
                    () -> reference.submit(id, side, price, quantity, true),
                    () -> book.submit(id, side, price, quantity));
            case 3 -> assertSame(where + ", ioc",
                    () -> reference.submit(id, side, price, quantity, false),
                    () -> book.submitIoc(id, side, price, quantity));
            case 4 -> assertSame(where + ", market",
                    () -> reference.submit(id, side, side == Side.BUY ? MAX_PRICE : 1, quantity, false),
                    () -> book.submitMarket(id, side, quantity));
            case 5 -> assertSame(where + ", fok",
                    () -> reference.submitFok(id, side, price, quantity),
                    () -> book.submitFok(id, side, price, quantity));
            case 6 -> assertSame(where + ", post-only",
                    () -> reference.submitPostOnly(id, side, price, quantity),
                    () -> book.submitPostOnly(id, side, price, quantity));
            case 7 -> assertSame(where + ", cancel", () -> reference.cancel(id), () -> book.cancel(id));
            default -> assertSame(where + ", amend",
                    () -> reference.amend(id, price, quantity),
                    () -> book.amend(id, price, quantity));
        }
    }

    private static void assertSame(String where, Supplier<Object> expected, Supplier<Object> actual) {
        assertEquals(resultOf(expected), resultOf(actual), where);
    }

    private static Object resultOf(Supplier<Object> call) {
        try {
            return call.get();
        } catch (IllegalArgumentException e) {
            return "rejected";
        }
    }

    private static void assertSameLevels(ReferenceBook reference, OrderBook book, String where) {
        for (Side side : Side.values()) {
            assertEquals(reference.bestPrice(side), book.bestPrice(side), where);
            assertEquals(reference.depth(side, 3), book.depth(side, 3), where);
            for (long price = 1; price <= MAX_PRICE; price++) {
                assertEquals(reference.quantityAt(side, price), book.quantityAt(side, price), where);
            }
        }
    }

    /** Every resting order in one list, oldest first. Each question is answered by scanning the whole list. */
    private static final class ReferenceBook {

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

            boolean tradesWith(Side takerSide, long limit) {
                return side != takerSide && (takerSide == Side.BUY ? price <= limit : price >= limit);
            }
        }

        private final List<Order> orders = new ArrayList<>();

        List<Trade> submit(long id, Side side, long price, long quantity, boolean restRemainder) {
            rejectDuplicate(id);
            List<Trade> trades = new ArrayList<>();
            long remaining = quantity;
            while (remaining > 0) {
                Order maker = bestMaker(side, price);
                if (maker == null) {
                    break;
                }
                long filled = Math.min(remaining, maker.remaining);
                trades.add(new Trade(maker.id, id, maker.price, filled));
                remaining -= filled;
                maker.remaining -= filled;
                if (maker.remaining == 0) {
                    orders.remove(maker);
                }
            }
            if (remaining > 0 && restRemainder) {
                orders.add(new Order(id, side, price, remaining));
            }
            return trades;
        }

        List<Trade> submitFok(long id, Side side, long price, long quantity) {
            rejectDuplicate(id);
            long available = orders.stream().filter(o -> o.tradesWith(side, price)).mapToLong(o -> o.remaining).sum();
            return available >= quantity ? submit(id, side, price, quantity, false) : List.of();
        }

        boolean submitPostOnly(long id, Side side, long price, long quantity) {
            rejectDuplicate(id);
            return bestMaker(side, price) == null && submit(id, side, price, quantity, true).isEmpty();
        }

        boolean cancel(long id) {
            return orders.removeIf(o -> o.id == id);
        }

        Optional<List<Trade>> amend(long id, long price, long quantity) {
            Order order = orders.stream().filter(o -> o.id == id).findFirst().orElse(null);
            if (order == null) {
                return Optional.empty();
            }
            if (price == order.price && quantity <= order.remaining) {
                order.remaining = quantity;
                return Optional.of(List.of());
            }
            orders.remove(order);
            return Optional.of(submit(id, order.side, price, quantity, true));
        }

        OptionalLong bestPrice(Side side) {
            var prices = orders.stream().filter(o -> o.side == side).mapToLong(o -> o.price);
            return side == Side.BUY ? prices.max() : prices.min();
        }

        long quantityAt(Side side, long price) {
            return orders.stream()
                    .filter(o -> o.side == side && o.price == price)
                    .mapToLong(o -> o.remaining)
                    .sum();
        }

        List<Level> depth(Side side, int maxLevels) {
            Comparator<Long> bestFirst = side == Side.BUY ? Comparator.reverseOrder() : Comparator.naturalOrder();
            return orders.stream()
                    .filter(o -> o.side == side)
                    .map(o -> o.price)
                    .distinct()
                    .sorted(bestFirst)
                    .limit(maxLevels)
                    .map(price -> new Level(price, quantityAt(side, price)))
                    .toList();
        }

        private Order bestMaker(Side takerSide, long limit) {
            Order best = null;
            for (Order order : orders) {
                // only a strictly better price replaces the best so far, so the oldest order wins a tie
                if (order.tradesWith(takerSide, limit)
                        && (best == null || (takerSide == Side.BUY ? order.price < best.price : order.price > best.price))) {
                    best = order;
                }
            }
            return best;
        }

        private void rejectDuplicate(long id) {
            if (orders.stream().anyMatch(o -> o.id == id)) {
                throw new IllegalArgumentException("order " + id + " is already in the book");
            }
        }
    }
}
