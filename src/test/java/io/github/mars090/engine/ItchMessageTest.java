package io.github.mars090.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.ByteBuffer;
import java.util.HexFormat;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class ItchMessageTest {

    // stock locate 258, tracking number 7, timestamp 1, order id 72623859790382856
    private static final String HEADER = "0102 0007 000000000001 0102030405060708";
    private static final long ID = 0x0102030405060708L;
    private static final String AAPL = "4141504c20202020";

    private static ByteBuffer message(char type, String hex) {
        byte[] body = HexFormat.of().parseHex(hex.replace(" ", ""));
        return ByteBuffer.allocate(body.length + 1).put((byte) type).put(body).flip();
    }

    private static void assertParses(ItchMessage expected, char type, String hex) {
        assertEquals(Optional.of(expected), ItchMessage.parse(message(type, hex)));
    }

    @Test
    void add() {
        // 0x0016e360 is 1500000, so $150.00
        assertParses(
                new ItchMessage.Add(258, ID, Side.BUY, 100, "AAPL", 1_500_000),
                'A', HEADER + "42 00000064" + AAPL + "0016e360");
    }

    @Test
    void addWithMarketParticipant() {
        assertParses(
                new ItchMessage.Add(258, ID, Side.SELL, 100, "AAPL", 1_500_000),
                'F', HEADER + "53 00000064" + AAPL + "0016e360 4e534451");
    }

    @Test
    void execute() {
        assertParses(new ItchMessage.Execute(258, ID, 30), 'E', HEADER + "0000001e 0000000000000009");
    }

    @Test
    void executeAtAnotherPrice() {
        assertParses(
                new ItchMessage.Execute(258, ID, 30), 'C', HEADER + "0000001e 0000000000000009 59 0016e360");
    }

    @Test
    void cancel() {
        assertParses(new ItchMessage.Cancel(258, ID, 30), 'X', HEADER + "0000001e");
    }

    @Test
    void delete() {
        assertParses(new ItchMessage.Delete(258, ID), 'D', HEADER);
    }

    @Test
    void replace() {
        assertParses(
                new ItchMessage.Replace(258, ID, 9, 50, 1_500_000),
                'U', HEADER + "0000000000000009 00000032 0016e360");
    }

    @Test
    void locateAndQuantityAreUnsigned() {
        assertParses(
                new ItchMessage.Cancel(65535, 1, 4_294_967_295L),
                'X', "ffff 0000 000000000000 0000000000000001 ffffffff");
    }

    @Test
    void readsFromTheBufferPositionAndLeavesItThere() {
        ByteBuffer delete = message('D', HEADER);
        ByteBuffer file = ByteBuffer.allocate(30).position(2).put(delete).flip().position(2);

        assertEquals(Optional.of(new ItchMessage.Delete(258, ID)), ItchMessage.parse(file));
        assertEquals(2, file.position());
    }

    @Test
    void otherTypesAreSkipped() {
        assertEquals(Optional.empty(), ItchMessage.parse(message('S', "0000 0000 000000000001 4f")));
    }

    @Test
    void emptyMessageIsRejected() {
        assertRejected("empty ITCH message", ByteBuffer.allocate(0));
    }

    @Test
    void wrongLengthIsRejected() {
        assertRejected("ITCH message D should be 19 bytes, got 18", message('D', HEADER).limit(18));
        assertRejected("ITCH message D should be 19 bytes, got 20", message('D', HEADER + "00"));
    }

    @Test
    void badSideIsRejected() {
        assertRejected(
                "ITCH side must be B or S, got byte 0",
                message('A', HEADER + "00 00000064" + AAPL + "0016e360"));
    }

    private static void assertRejected(String reason, ByteBuffer message) {
        var e = assertThrows(IllegalArgumentException.class, () -> ItchMessage.parse(message));
        assertEquals(reason, e.getMessage());
    }
}
