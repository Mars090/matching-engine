package io.github.mars090.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.ByteArrayInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.time.LocalTime;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

class ItchReplayTest {

    private static final int AAPL = 1;
    private static final int MSFT = 2;

    private final ByteBuffer file = ByteBuffer.allocate(4096);
    private LocalTime time = LocalTime.of(9, 30);

    /** Writes the length and the fields every message starts with. */
    private ByteBuffer message(char type, int length, int locate, long id) {
        long nanos = time.toNanoOfDay();
        return file.putShort((short) length).put((byte) type).putShort((short) locate).putShort((short) 0)
                .putShort((short) (nanos >>> 32)).putInt((int) nanos).putLong(id);
    }

    private void add(int locate, long id, char side, int quantity, int price) {
        message('A', 36, locate, id).put((byte) side).putInt(quantity)
                .put((locate == AAPL ? "AAPL    " : "MSFT    ").getBytes()).putInt(price);
    }

    private void execute(int locate, long id, int quantity) {
        message('E', 31, locate, id).putInt(quantity).putLong(0);
    }

    private void cancel(int locate, long id, int quantity) {
        message('X', 23, locate, id).putInt(quantity);
    }

    private void delete(int locate, long id) {
        message('D', 19, locate, id);
    }

    private void replace(int locate, long oldId, long newId, int quantity, int price) {
        message('U', 35, locate, oldId).putLong(newId).putInt(quantity).putInt(price);
    }

    private OrderBook replay(int bytes) throws IOException {
        var in = new ByteArrayInputStream(Arrays.copyOf(file.array(), bytes));
        return ItchReplay.replay(in, "AAPL", LocalTime.of(10, 0));
    }

    private OrderBook replay() throws IOException {
        return replay(file.position());
    }

    @Test
    void appliesEveryMessageType() throws IOException {
        add(AAPL, 1, 'B', 100, 50);
        add(AAPL, 2, 'B', 100, 50);
        add(AAPL, 3, 'S', 100, 52);
        add(AAPL, 4, 'S', 100, 53);
        execute(AAPL, 1, 30);
        cancel(AAPL, 2, 20);
        delete(AAPL, 3);
        replace(AAPL, 4, 5, 60, 54);

        OrderBook book = replay();

        assertEquals(List.of(new Level(50, 150)), book.depth(Side.BUY, 9));
        assertEquals(List.of(new Level(54, 60)), book.depth(Side.SELL, 9));
    }

    @Test
    void executionHitsTheNamedOrderNotTheFrontOfTheQueue() throws IOException {
        add(AAPL, 1, 'S', 10, 50);
        add(AAPL, 2, 'S', 10, 50);
        execute(AAPL, 2, 10);

        assertEquals(List.of(new Trade(1, 9, 50, 10)), replay().submitMarket(9, Side.BUY, 20));
    }

    @Test
    void replacedOrderGoesToTheBackOfTheQueue() throws IOException {
        add(AAPL, 1, 'S', 10, 50);
        add(AAPL, 2, 'S', 10, 50);
        replace(AAPL, 1, 3, 10, 50);

        assertEquals(
                List.of(new Trade(2, 9, 50, 10), new Trade(3, 9, 50, 10)),
                replay().submitMarket(9, Side.BUY, 20));
    }

    @Test
    void crossedOrdersDoNotTradeUntilTheFileSaysSo() throws IOException {
        add(AAPL, 1, 'S', 10, 50);
        add(AAPL, 2, 'B', 10, 51);

        OrderBook book = replay();

        assertEquals(10, book.quantityAt(Side.SELL, 50));
        assertEquals(10, book.quantityAt(Side.BUY, 51));
    }

    @Test
    void otherStocksAndOtherMessageTypesAreIgnored() throws IOException {
        add(MSFT, 1, 'B', 10, 40);
        file.putShort((short) 12).put((byte) 'S').put(new byte[11]);
        add(AAPL, 2, 'B', 10, 50);
        execute(MSFT, 1, 10);
        add(MSFT, 3, 'B', 10, 60);

        assertEquals(List.of(new Level(50, 10)), replay().depth(Side.BUY, 9));
    }

    @Test
    void stopsAfterTheChosenTime() throws IOException {
        time = LocalTime.of(10, 0);
        add(AAPL, 1, 'B', 10, 50);
        time = time.plusNanos(1);
        add(AAPL, 2, 'B', 10, 51);

        assertEquals(List.of(new Level(50, 10)), replay().depth(Side.BUY, 9));
    }

    @Test
    void zeroLengthEndsTheFile() throws IOException {
        add(AAPL, 1, 'B', 10, 50);
        file.putShort((short) 0);
        add(AAPL, 2, 'B', 10, 51);

        assertEquals(List.of(new Level(50, 10)), replay().depth(Side.BUY, 9));
    }

    @Test
    void fileCutOffInsideAMessageIsRejected() {
        add(AAPL, 1, 'B', 10, 50);

        assertThrows(EOFException.class, () -> replay(file.position() - 1));
        assertThrows(EOFException.class, () -> replay(1));
    }

    @Test
    void messagesThatDoNotFitTheBookAreRejected() {
        add(AAPL, 1, 'B', 10, 50);
        int start = file.position();

        execute(AAPL, 1, 11);
        assertRejected("order 1 has 10 left, cannot take off 11");
        file.position(start);
        cancel(AAPL, 7, 1);
        assertRejected("order 7 is not in the book");
        file.position(start);
        delete(AAPL, 7);
        assertRejected("order 7 is not in the book");
        file.position(start);
        replace(AAPL, 7, 8, 10, 50);
        assertRejected("order 7 is not in the book");
        file.position(start);
        add(AAPL, 1, 'B', 10, 50);
        assertRejected("order 1 is already in the book");
    }

    @Test
    void stockWithNoOrdersIsRejected() {
        add(MSFT, 1, 'B', 10, 50);

        assertRejected("no orders for AAPL by 10:00");
    }

    private void assertRejected(String reason) {
        var e = assertThrows(IllegalArgumentException.class, this::replay);
        assertEquals(reason, e.getMessage());
    }
}
