package io.github.mars090.engine;

import static io.github.mars090.engine.Side.BUY;
import static io.github.mars090.engine.Side.SELL;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.function.LongUnaryOperator;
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

    @Test
    void cancelledOrderIsSkippedAndTheRestKeepTheirOrder() {
        book.submit(1, SELL, 100, 5);
        book.submit(2, SELL, 100, 5);
        book.submit(3, SELL, 100, 5);

        assertTrue(book.cancel(2));
        assertEquals(10, book.quantityAt(SELL, 100));
        assertEquals(
                List.of(new Trade(1, 4, 100, 5), new Trade(3, 4, 100, 5)),
                book.submit(4, BUY, 100, 10));
    }

    @Test
    void cancellingTheLastOrderAtAPriceRemovesTheLevel() {
        book.submit(1, BUY, 100, 5);
        book.submit(2, BUY, 99, 5);

        assertTrue(book.cancel(1));
        assertEquals(OptionalLong.of(99), book.bestPrice(BUY));
        assertEquals(List.of(new Trade(2, 3, 99, 5)), book.submit(3, SELL, 99, 5));
    }

    @Test
    void cancelRemovesWhatIsLeftOfAPartlyFilledOrder() {
        book.submit(1, SELL, 100, 10);
        book.submit(2, BUY, 100, 4);

        assertTrue(book.cancel(1));
        assertEquals(OptionalLong.empty(), book.bestPrice(SELL));
    }

    @Test
    void cancelReturnsFalseWhenTheOrderIsNotInTheBook() {
        book.submit(1, SELL, 100, 5);
        book.submit(2, BUY, 100, 5);
        book.submit(3, BUY, 90, 5);

        assertFalse(book.cancel(1), "filled while resting");
        assertFalse(book.cancel(2), "filled on arrival");
        assertFalse(book.cancel(99), "never submitted");
        assertTrue(book.cancel(3));
        assertFalse(book.cancel(3), "already cancelled");
    }

    @Test
    void duplicateIdIsRejectedBeforeAnythingTrades() {
        book.submit(1, BUY, 99, 5);
        book.submit(2, SELL, 101, 5);

        assertThrows(IllegalArgumentException.class, () -> book.submit(1, BUY, 101, 5));
        assertEquals(5, book.quantityAt(SELL, 101));
        assertEquals(5, book.quantityAt(BUY, 99));
    }

    @Test
    void idCanBeReusedOnceTheOrderHasLeftTheBook() {
        book.submit(1, BUY, 99, 5);
        book.cancel(1);
        book.submit(1, BUY, 98, 5);
        book.submit(2, SELL, 98, 5);
        book.submit(1, BUY, 97, 5);

        assertEquals(OptionalLong.of(97), book.bestPrice(BUY));
    }

    @Test
    void iocStopsAtItsLimitAndDropsTheRemainder() {
        book.submit(1, SELL, 100, 5);
        book.submit(2, SELL, 102, 5);

        assertEquals(List.of(new Trade(1, 3, 100, 5)), book.submitIoc(3, BUY, 101, 8));
        assertEquals(OptionalLong.empty(), book.bestPrice(BUY));
        assertEquals(5, book.quantityAt(SELL, 102));
        assertFalse(book.cancel(3));
    }

    @Test
    void iocThatDoesNotCrossLeavesTheBookUnchanged() {
        book.submit(1, SELL, 100, 5);

        assertEquals(List.of(), book.submitIoc(2, BUY, 99, 5));
        assertEquals(OptionalLong.empty(), book.bestPrice(BUY));
        assertEquals(5, book.quantityAt(SELL, 100));
    }

    @Test
    void marketBuyTakesEveryPriceAndDropsTheRemainder() {
        book.submit(1, SELL, 100, 5);
        book.submit(2, SELL, Long.MAX_VALUE, 5);

        assertEquals(
                List.of(new Trade(1, 3, 100, 5), new Trade(2, 3, Long.MAX_VALUE, 5)),
                book.submitMarket(3, BUY, 12));
        assertEquals(OptionalLong.empty(), book.bestPrice(SELL));
        assertEquals(OptionalLong.empty(), book.bestPrice(BUY));
    }

    @Test
    void marketSellTakesTheHighestBidFirst() {
        book.submit(1, BUY, 1, 5);
        book.submit(2, BUY, 99, 5);

        assertEquals(
                List.of(new Trade(2, 3, 99, 5), new Trade(1, 3, 1, 2)),
                book.submitMarket(3, SELL, 7));
        assertEquals(3, book.quantityAt(BUY, 1));
    }

    @Test
    void marketOrderOnAnEmptyBookDoesNothing() {
        assertEquals(List.of(), book.submitMarket(1, BUY, 5));
        assertEquals(List.of(), book.submitMarket(1, SELL, 5));
        assertEquals(OptionalLong.empty(), book.bestPrice(BUY));
        assertEquals(OptionalLong.empty(), book.bestPrice(SELL));
    }

    @Test
    void iocAndMarketOrdersAreValidatedLikeLimitOrders() {
        book.submit(1, SELL, 100, 5);

        assertThrows(IllegalArgumentException.class, () -> book.submitIoc(1, BUY, 100, 5));
        assertThrows(IllegalArgumentException.class, () -> book.submitMarket(1, BUY, 5));
        assertThrows(IllegalArgumentException.class, () -> book.submitMarket(2, BUY, 0));
        assertEquals(5, book.quantityAt(SELL, 100));
    }

    @Test
    void fokFillsCompletelyAcrossLevels() {
        book.submit(1, SELL, 100, 5);
        book.submit(2, SELL, 101, 5);

        assertEquals(
                List.of(new Trade(1, 3, 100, 5), new Trade(2, 3, 101, 5)),
                book.submitFok(3, BUY, 101, 10));
        assertEquals(OptionalLong.empty(), book.bestPrice(SELL));
    }

    @Test
    void fokThatCannotFillCompletelyLeavesTheBookUnchanged() {
        book.submit(1, BUY, 100, 5);
        book.submit(2, BUY, 99, 5);
        book.submit(3, BUY, 98, 5);

        assertEquals(List.of(), book.submitFok(4, SELL, 99, 11));
        assertEquals(5, book.quantityAt(BUY, 100));
        assertEquals(5, book.quantityAt(BUY, 99));
        assertEquals(OptionalLong.empty(), book.bestPrice(SELL));
    }

    @Test
    void fokCountsLevelsThatAddUpToMoreThanALong() {
        book.submit(1, SELL, 100, 1);
        book.submit(2, SELL, 101, Long.MAX_VALUE);

        assertEquals(
                List.of(new Trade(1, 3, 100, 1), new Trade(2, 3, 101, Long.MAX_VALUE - 1)),
                book.submitFok(3, BUY, 101, Long.MAX_VALUE));
        assertEquals(1, book.quantityAt(SELL, 101));
    }

    @Test
    void postOnlyRestsWhenItDoesNotCross() {
        book.submit(1, SELL, 101, 5);

        assertTrue(book.submitPostOnly(2, BUY, 100, 5));
        assertEquals(List.of(new Trade(2, 3, 100, 5)), book.submit(3, SELL, 100, 5));
    }

    @Test
    void postOnlyIsRejectedWhenItWouldTrade() {
        book.submit(1, SELL, 101, 5);
        book.submit(2, BUY, 99, 5);

        assertFalse(book.submitPostOnly(3, BUY, 101, 10));
        assertFalse(book.submitPostOnly(3, SELL, 98, 10));
        assertEquals(5, book.quantityAt(SELL, 101));
        assertEquals(5, book.quantityAt(BUY, 99));
        assertFalse(book.cancel(3));
    }

    @Test
    void fokAndPostOnlyOrdersAreValidatedEvenWhenTheyWouldDoNothing() {
        book.submit(1, SELL, 100, 5);

        assertThrows(IllegalArgumentException.class, () -> book.submitFok(1, BUY, 99, 5));
        assertThrows(IllegalArgumentException.class, () -> book.submitFok(2, BUY, 99, 0));
        assertThrows(IllegalArgumentException.class, () -> book.submitPostOnly(1, BUY, 100, 5));
        assertThrows(IllegalArgumentException.class, () -> book.submitPostOnly(2, BUY, 100, 0));
    }

    @Test
    void amendingToASmallerQuantityKeepsItsPlaceInTheQueue() {
        book.submit(1, SELL, 100, 10);
        book.submit(2, SELL, 100, 10);

        assertEquals(Optional.of(List.of()), book.amend(1, 100, 4));
        assertEquals(14, book.quantityAt(SELL, 100));
        assertEquals(
                List.of(new Trade(1, 3, 100, 4), new Trade(2, 3, 100, 1)),
                book.submit(3, BUY, 100, 5));
    }

    @Test
    void amendingToTheSamePriceAndQuantityKeepsItsPlaceInTheQueue() {
        book.submit(1, SELL, 100, 5);
        book.submit(2, SELL, 100, 5);
        book.amend(1, 100, 5);

        assertEquals(List.of(new Trade(1, 3, 100, 5)), book.submit(3, BUY, 100, 5));
    }

    @Test
    void amendingToALargerQuantityGoesToTheBackOfTheQueue() {
        book.submit(1, SELL, 100, 5);
        book.submit(2, SELL, 100, 5);

        assertEquals(Optional.of(List.of()), book.amend(1, 100, 6));
        assertEquals(
                List.of(new Trade(2, 3, 100, 5), new Trade(1, 3, 100, 6)),
                book.submit(3, BUY, 100, 11));
    }

    @Test
    void amendingThePriceGoesToTheBackOfTheNewLevel() {
        book.submit(1, BUY, 100, 5);
        book.submit(2, BUY, 99, 5);

        assertEquals(Optional.of(List.of()), book.amend(1, 99, 3));
        assertEquals(OptionalLong.of(99), book.bestPrice(BUY));
        assertEquals(
                List.of(new Trade(2, 3, 99, 5), new Trade(1, 3, 99, 3)),
                book.submit(3, SELL, 99, 8));
    }

    @Test
    void amendingThePriceAcrossTheSpreadTradesAndRestsTheRemainder() {
        book.submit(1, SELL, 101, 5);
        book.submit(2, BUY, 99, 8);

        assertEquals(Optional.of(List.of(new Trade(1, 2, 101, 5))), book.amend(2, 101, 8));
        assertEquals(OptionalLong.empty(), book.bestPrice(SELL));
        assertEquals(OptionalLong.of(101), book.bestPrice(BUY));
        assertEquals(3, book.quantityAt(BUY, 101));
    }

    @Test
    void amendSetsTheUnfilledQuantityOfAPartlyFilledOrder() {
        book.submit(1, SELL, 100, 10);
        book.submit(2, SELL, 100, 10);
        book.submit(3, BUY, 100, 4);

        book.amend(1, 100, 5);
        assertEquals(15, book.quantityAt(SELL, 100));
        assertEquals(List.of(new Trade(1, 4, 100, 5)), book.submit(4, BUY, 100, 5));
    }

    @Test
    void amendReturnsEmptyWhenTheOrderIsNotInTheBook() {
        book.submit(1, SELL, 100, 5);
        book.submit(2, BUY, 100, 5);

        assertEquals(Optional.empty(), book.amend(1, 100, 3));
        assertEquals(Optional.empty(), book.amend(99, 100, 3));
        assertEquals(OptionalLong.empty(), book.bestPrice(SELL));
    }

    @Test
    void invalidAmendLeavesTheOrderAlone() {
        book.submit(1, BUY, 100, 5);

        assertThrows(IllegalArgumentException.class, () -> book.amend(1, 0, 5));
        assertThrows(IllegalArgumentException.class, () -> book.amend(1, 100, 0));
        assertEquals(5, book.quantityAt(BUY, 100));
    }

    @Test
    void depthListsTheBestLevelsFirstOnEachSide() {
        book.submit(1, BUY, 98, 5);
        book.submit(2, BUY, 99, 4);
        book.submit(3, BUY, 99, 3);
        book.submit(4, BUY, 97, 6);
        book.submit(5, SELL, 102, 2);
        book.submit(6, SELL, 101, 1);

        assertEquals(List.of(new Level(99, 7), new Level(98, 5)), book.depth(BUY, 2));
        assertEquals(List.of(new Level(101, 1), new Level(102, 2)), book.depth(SELL, 10));
    }

    @Test
    void depthCanBeEmptyButNotNegative() {
        assertEquals(List.of(), book.depth(BUY, 5));
        book.submit(1, BUY, 99, 5);

        assertEquals(List.of(), book.depth(BUY, 0));
        assertThrows(IllegalArgumentException.class, () -> book.depth(BUY, -1));
    }

    @Test
    void depthIsNotChangedByLaterOrders() {
        book.submit(1, BUY, 99, 5);
        var before = book.depth(BUY, 1);
        book.submit(2, SELL, 99, 2);

        assertEquals(List.of(new Level(99, 5)), before);
        assertEquals(List.of(new Level(99, 3)), book.depth(BUY, 1));
    }

    @Test
    void findsOrdersByIdWhenTheBookHoldsThousands() {
        // ids that only differ in their high bits, which would all share a bucket without mixing
        LongUnaryOperator id = i -> (i - 5_000) << 40;
        for (long i = 0; i < 10_000; i++) {
            book.submit(id.applyAsLong(i), BUY, 100, 1);
        }
        for (long i = 0; i < 10_000; i += 2) {
            assertTrue(book.cancel(id.applyAsLong(i)));
        }

        assertEquals(5_000, book.quantityAt(BUY, 100));
        for (long i = 0; i < 10_000; i++) {
            assertEquals(i % 2 == 1, book.cancel(id.applyAsLong(i)), "order " + i);
        }
        assertEquals(OptionalLong.empty(), book.bestPrice(BUY));
    }
}
