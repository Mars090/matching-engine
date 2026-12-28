package io.github.mars090.engine;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** Sends the orders in a text file to an empty book, one per line, and prints each trade. */
public final class OrderFileRunner {

    private OrderFileRunner() {}

    public static void main(String[] args) {
        if (args.length != 1) {
            System.err.println("usage: OrderFileRunner <file>");
            System.exit(2);
        }
        try (var in = Files.newBufferedReader(Path.of(args[0]))) {
            run(in, System.out);
        } catch (IOException e) {
            System.err.println("cannot read file: " + e);
            System.exit(1);
        } catch (IllegalArgumentException e) {
            System.err.println(e.getMessage());
            System.exit(1);
        }
    }

    /** @throws IllegalArgumentException naming the first bad line, after the lines before it have run */
    static void run(BufferedReader in, PrintStream out) throws IOException {
        OrderBook book = new OrderBook();
        String line;
        for (int number = 1; (line = in.readLine()) != null; number++) {
            line = line.strip();
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            try {
                apply(book, line.split("\\s+")).forEach(out::println);
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("line " + number + ": " + e.getMessage(), e);
            }
        }
    }

    private static List<Trade> apply(OrderBook book, String[] f) {
        int expected = switch (f[0]) {
            case "limit", "ioc", "fok", "post-only" -> 5;
            case "market", "amend" -> 4;
            case "cancel" -> 2;
            default -> throw new IllegalArgumentException("unknown order type " + f[0]);
        };
        if (f.length != expected) {
            throw new IllegalArgumentException(
                    f[0] + " takes " + (expected - 1) + " value(s), got " + (f.length - 1));
        }

        long id = number(f[1]);
        return switch (f[0]) {
            case "limit" -> book.submit(id, side(f[2]), number(f[3]), number(f[4]));
            case "ioc" -> book.submitIoc(id, side(f[2]), number(f[3]), number(f[4]));
            case "fok" -> book.submitFok(id, side(f[2]), number(f[3]), number(f[4]));
            case "market" -> book.submitMarket(id, side(f[2]), number(f[3]));
            case "amend" -> book.amend(id, number(f[2]), number(f[3])).orElse(List.of());
            case "post-only" -> {
                book.submitPostOnly(id, side(f[2]), number(f[3]), number(f[4]));
                yield List.of();
            }
            case "cancel" -> {
                book.cancel(id);
                yield List.of();
            }
            default -> throw new AssertionError(f[0]);
        };
    }

    private static Side side(String text) {
        return switch (text) {
            case "buy" -> Side.BUY;
            case "sell" -> Side.SELL;
            default -> throw new IllegalArgumentException("side must be buy or sell, got " + text);
        };
    }

    private static long number(String text) {
        try {
            return Long.parseLong(text);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("not a whole number: " + text, e);
        }
    }
}
