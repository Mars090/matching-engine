package io.github.mars090.engine;

import com.sun.management.ThreadMXBean;
import java.lang.management.ManagementFactory;
import java.util.Arrays;
import java.util.Random;

/** Times the book on a fixed list of random limit orders and cancels. */
public final class Benchmark {

    private static final int OPERATIONS = 1_000_000;
    private static final int WARMUP_ROUNDS = 10;
    private static final int ROUNDS = 10;
    private static final int MAX_LIVE = 10_000;
    private static final long MID_PRICE = 10_000;

    private static final ThreadMXBean THREADS = (ThreadMXBean) ManagementFactory.getThreadMXBean();

    record Operation(boolean isCancel, long id, Side side, long price, long quantity) {}

    private Benchmark() {}

    public static void main(String[] args) {
        Operation[] operations = operations(OPERATIONS);
        long[] latencies = new long[ROUNDS * OPERATIONS];

        for (int round = 0; round < WARMUP_ROUNDS; round++) {
            time(operations);
            timeEach(operations, latencies, 0);
        }

        // separate passes, because reading the clock around every operation would slow the throughput figure
        long elapsed = 0;
        for (int round = 0; round < ROUNDS; round++) {
            elapsed += time(operations);
        }
        for (int round = 0; round < ROUNDS; round++) {
            timeEach(operations, latencies, round * OPERATIONS);
        }
        long allocated = allocatedBytes(operations);
        Arrays.sort(latencies);

        System.out.printf("%s %s, %s %s%n",
                System.getProperty("java.vm.name"), System.getProperty("java.vm.version"),
                System.getProperty("os.name"), System.getProperty("os.arch"));
        System.out.printf("throughput  %,d operations/s%n", Math.round(1e9 * ROUNDS * OPERATIONS / elapsed));
        System.out.printf("allocation  %.1f bytes/operation%n", (double) allocated / OPERATIONS);
        System.out.printf("p50         %,d ns%n", percentile(latencies, 500));
        System.out.printf("p99         %,d ns%n", percentile(latencies, 990));
        System.out.printf("p99.9       %,d ns%n", percentile(latencies, 999));
    }

    /** Alternates a new order with a cancel of a random earlier one, which may have filled by then. */
    static Operation[] operations(int count) {
        Random random = new Random(1);
        Operation[] operations = new Operation[count];
        long[] live = new long[MAX_LIVE];
        long nextId = 1;
        int slot = 0;
        for (int i = 0; i < count; i++) {
            // fills the book first, then each cancel frees the slot that the next order takes
            if (i >= MAX_LIVE && (i - MAX_LIVE) % 2 == 0) {
                slot = random.nextInt(MAX_LIVE);
                operations[i] = new Operation(true, live[slot], null, 0, 0);
                continue;
            }
            Side side = random.nextBoolean() ? Side.BUY : Side.SELL;
            // from 5 ticks past the middle, which usually trades, to 94 ticks behind it
            long behind = random.nextInt(100) - 5;
            long price = side == Side.BUY ? MID_PRICE - behind : MID_PRICE + behind;
            operations[i] = new Operation(false, nextId, side, price, 1 + random.nextInt(100));
            live[i < MAX_LIVE ? i : slot] = nextId++;
        }
        return operations;
    }

    private static long time(Operation[] operations) {
        OrderBook book = new OrderBook();
        long start = System.nanoTime();
        for (Operation operation : operations) {
            apply(book, operation);
        }
        return System.nanoTime() - start;
    }

    private static void timeEach(Operation[] operations, long[] latencies, int offset) {
        OrderBook book = new OrderBook();
        for (int i = 0; i < operations.length; i++) {
            long start = System.nanoTime();
            apply(book, operations[i]);
            latencies[offset + i] = System.nanoTime() - start;
        }
    }

    /** How much memory the book allocates for these operations, leaving out the empty book itself. */
    static long allocatedBytes(Operation[] operations) {
        OrderBook book = new OrderBook();
        long start = THREADS.getCurrentThreadAllocatedBytes();
        for (Operation operation : operations) {
            apply(book, operation);
        }
        return THREADS.getCurrentThreadAllocatedBytes() - start;
    }

    static void apply(OrderBook book, Operation operation) {
        if (operation.isCancel()) {
            book.cancel(operation.id());
        } else {
            book.submit(operation.id(), operation.side(), operation.price(), operation.quantity());
        }
    }

    /** The smallest value that at least this many thousandths of the sorted values are at or below. */
    static long percentile(long[] sorted, int thousandths) {
        return sorted[(int) (((long) sorted.length * thousandths + 999) / 1000) - 1];
    }
}
