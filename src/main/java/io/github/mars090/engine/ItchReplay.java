package io.github.mars090.engine;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.DateTimeException;
import java.time.LocalTime;
import java.util.zip.GZIPInputStream;

/** Rebuilds the book for one stock from a Nasdaq ITCH 5.0 file, and prints its best prices at a chosen time. */
public final class ItchReplay {

    private static final int LEVELS = 5;

    private ItchReplay() {}

    public static void main(String[] args) {
        if (args.length != 3) {
            System.err.println("usage: ItchReplay <file> <stock> <time, such as 10:30>");
            System.exit(2);
        }
        try (var file = Files.newInputStream(Path.of(args[0]));
                var in = args[0].endsWith(".gz") ? new GZIPInputStream(file, 1 << 16) : file) {
            OrderBook book = replay(in, args[1], LocalTime.parse(args[2]));
            for (Side side : Side.values()) {
                System.out.println(side);
                book.depth(side, LEVELS).forEach(System.out::println);
            }
        } catch (IOException e) {
            System.err.println("cannot read file: " + e);
            System.exit(1);
        } catch (IllegalArgumentException | DateTimeException e) {
            System.err.println(e.getMessage());
            System.exit(1);
        }
    }

    /**
     * Applies every message for the stock up to and including this time of day, in New York time.
     *
     * @throws IllegalArgumentException if a message is malformed or doesn't fit the book, or the stock had no orders
     */
    static OrderBook replay(InputStream file, String stock, LocalTime until) throws IOException {
        var in = new DataInputStream(new BufferedInputStream(file, 1 << 16));
        OrderBook book = new OrderBook();
        ByteBuffer message = ByteBuffer.allocate(0xffff); // the longest that a two-byte length allows
        int locate = -1;

        for (int high; (high = in.read()) != -1; ) {
            int length = high << 8 | in.readUnsignedByte();
            if (length == 0) {
                break; // marks the end of the session
            }
            in.readFully(message.array(), 0, length);
            var parsed = ItchMessage.parse(message.limit(length));
            if (parsed.isEmpty()) {
                continue;
            }
            // the timestamp is the six bytes from offset 5, in nanoseconds since midnight
            if ((message.getLong(3) & 0xffff_ffff_ffffL) > until.toNanoOfDay()) {
                break;
            }
            ItchMessage m = parsed.get();
            if (m instanceof ItchMessage.Add add && add.stock().equals(stock)) {
                locate = add.locate();
            }
            if (m.locate() == locate) {
                apply(book, m);
            }
        }
        if (locate == -1) {
            throw new IllegalArgumentException("no orders for " + stock + " by " + until);
        }
        return book;
    }

    private static void apply(OrderBook book, ItchMessage message) {
        switch (message) {
            case ItchMessage.Add m -> book.rest(m.id(), m.side(), m.price(), m.quantity());
            case ItchMessage.Execute m -> book.reduce(m.id(), m.quantity());
            case ItchMessage.Cancel m -> book.reduce(m.id(), m.quantity());
            case ItchMessage.Delete m -> {
                if (!book.cancel(m.id())) {
                    throw new IllegalArgumentException("order " + m.id() + " is not in the book");
                }
            }
            case ItchMessage.Replace m -> book.replace(m.oldId(), m.newId(), m.price(), m.quantity());
        }
    }
}
