package io.github.mars090.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.stream.LongStream;
import org.junit.jupiter.api.Test;

class BenchmarkTest {

    @Test
    void percentileIsTheNearestRank() {
        long[] sorted = LongStream.rangeClosed(1, 2_000).toArray();

        assertEquals(1_000, Benchmark.percentile(sorted, 500));
        assertEquals(1_980, Benchmark.percentile(sorted, 990));
        assertEquals(1_998, Benchmark.percentile(sorted, 999));
        assertEquals(7, Benchmark.percentile(new long[] {7}, 500));
    }

    @Test
    void operationsCancelEachOrderAtMostOnceAndTradeSomeOfThem() {
        OrderBook book = new OrderBook();
        var live = new HashSet<Long>();
        int cancels = 0;
        int cancelled = 0;
        for (var operation : Benchmark.operations(100_000)) {
            if (operation.isCancel()) {
                assertTrue(live.remove(operation.id()), "cancels an order that was sent and not yet cancelled");
                cancels++;
                cancelled += book.cancel(operation.id()) ? 1 : 0;
            } else {
                live.add(operation.id());
                Benchmark.apply(book, operation);
            }
        }

        assertEquals(45_000, cancels);
        // most cancels find their order, and the rest are too late because it traded
        assertTrue(cancelled > cancels / 2 && cancelled < cancels, cancelled + " of " + cancels);
    }
}
