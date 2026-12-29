package io.github.mars090.engine;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Optional;

/**
 * The Nasdaq TotalView-ITCH 5.0 messages that change the order book. Prices are ticks of $0.0001. Only an add names the
 * stock, so the others have to be matched to it by {@code locate}, the number Nasdaq gives each stock for the day.
 */
public sealed interface ItchMessage {

    int locate();

    record Add(int locate, long id, Side side, long quantity, String stock, long price) implements ItchMessage {}

    /** {@code quantity} is what traded, not what is left. */
    record Execute(int locate, long id, long quantity) implements ItchMessage {}

    /** {@code quantity} is what was taken off the order, not what is left. */
    record Cancel(int locate, long id, long quantity) implements ItchMessage {}

    record Delete(int locate, long id) implements ItchMessage {}

    /** The new order has the same side and stock as the old one, so the message leaves them out. */
    record Replace(int locate, long oldId, long newId, long quantity, long price) implements ItchMessage {}

    /**
     * Reads one message, without the two length bytes before it in a file. Leaves the buffer's position alone.
     *
     * @return the message, or empty if it is a type that doesn't change the book
     * @throws IllegalArgumentException if the message is empty, the wrong length for its type, or has a bad side
     */
    static Optional<ItchMessage> parse(ByteBuffer message) {
        ByteBuffer m = message.slice(); // a slice is always big-endian, which is what ITCH uses
        if (!m.hasRemaining()) {
            throw new IllegalArgumentException("empty ITCH message");
        }
        char type = (char) m.get(0);
        int length = switch (type) {
            case 'A', 'C' -> 36;
            case 'F' -> 40;
            case 'E' -> 31;
            case 'X' -> 23;
            case 'D' -> 19;
            case 'U' -> 35;
            default -> 0;
        };
        if (length == 0) {
            return Optional.empty();
        }
        if (m.remaining() != length) {
            throw new IllegalArgumentException(
                    "ITCH message " + type + " should be " + length + " bytes, got " + m.remaining());
        }

        int locate = Short.toUnsignedInt(m.getShort(1));
        long id = m.getLong(11);
        return Optional.of(switch (type) {
            case 'A', 'F' -> new Add(locate, id, side(m.get(19)), uint(m, 20), stock(m), uint(m, 32));
            case 'E', 'C' -> new Execute(locate, id, uint(m, 19));
            case 'X' -> new Cancel(locate, id, uint(m, 19));
            case 'D' -> new Delete(locate, id);
            case 'U' -> new Replace(locate, id, m.getLong(19), uint(m, 27), uint(m, 31));
            default -> throw new AssertionError(type);
        });
    }

    private static long uint(ByteBuffer m, int offset) {
        return Integer.toUnsignedLong(m.getInt(offset));
    }

    private static Side side(byte code) {
        return switch (code) {
            case 'B' -> Side.BUY;
            case 'S' -> Side.SELL;
            default -> throw new IllegalArgumentException("ITCH side must be B or S, got byte " + code);
        };
    }

    private static String stock(ByteBuffer m) {
        byte[] name = new byte[8];
        m.get(24, name);
        return new String(name, StandardCharsets.US_ASCII).stripTrailing();
    }
}
