package io.github.mars090.engine;

import static io.github.mars090.engine.Side.BUY;
import static io.github.mars090.engine.Side.SELL;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import java.util.OptionalLong;
import org.junit.jupiter.api.Test;

class OrderBookTest {

    private final OrderBook book = new OrderBook();

    @Test
    void ordersThatDoNotCrossRest() {
        assertEquals(List.of(), book.submit(1, BUY, 99, 10));
        assertEquals(List.of(), book.submit(2, SELL, 101, 5));

        assertEquals(OptionalLong.of(99), book.bestPrice(BUY));
        assertEquals(OptionalLong.of(101), book.bestPrice(SELL));
        assertEquals(10, book.quantityAt(BUY, 99));
    }

    @Test
    void betterPriceFillsFirst() {
        book.submit(1, SELL, 102, 5);
        book.submit(2, SELL, 101, 5);

        assertEquals(
                List.of(new Trade(2, 3, 101, 5), new Trade(1, 3, 102, 3)),
                book.submit(3, BUY, 102, 8));
        assertEquals(2, book.quantityAt(SELL, 102));
    }

    @Test
    void highestBidFillsFirst() {
        book.submit(1, BUY, 98, 5);
        book.submit(2, BUY, 99, 5);

        assertEquals(List.of(new Trade(2, 3, 99, 5)), book.submit(3, SELL, 98, 5));
    }

    @Test
    void earlierOrderFillsFirstAtTheSamePrice() {
        book.submit(1, BUY, 100, 5);
        book.submit(2, BUY, 100, 5);

        assertEquals(
                List.of(new Trade(1, 3, 100, 5), new Trade(2, 3, 100, 1)),
                book.submit(3, SELL, 100, 6));
        assertEquals(4, book.quantityAt(BUY, 100));
    }

    @Test
    void partiallyFilledOrderKeepsItsPlaceInTheQueue() {
        book.submit(1, SELL, 100, 10);
        book.submit(2, SELL, 100, 10);
        book.submit(3, BUY, 100, 4);

        assertEquals(List.of(new Trade(1, 4, 100, 6)), book.submit(4, BUY, 100, 6));
    }

    @Test
    void tradesAtTheRestingPriceAndRestsTheRemainder() {
        book.submit(1, SELL, 100, 3);

        assertEquals(List.of(new Trade(1, 2, 100, 3)), book.submit(2, BUY, 105, 10));
        assertEquals(OptionalLong.empty(), book.bestPrice(SELL));
        assertEquals(7, book.quantityAt(BUY, 105));
    }

    @Test
    void rejectsNonPositivePriceOrQuantity() {
        assertThrows(IllegalArgumentException.class, () -> book.submit(1, BUY, 0, 1));
        assertThrows(IllegalArgumentException.class, () -> book.submit(1, BUY, 1, 0));
    }
}
