package io.github.mars090.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.io.StringReader;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class OrderFileRunnerTest {

    private final ByteArrayOutputStream out = new ByteArrayOutputStream();

    private List<String> run(String orders) throws IOException {
        OrderFileRunner.run(new BufferedReader(new StringReader(orders)), new PrintStream(out, true));
        return out.toString().lines().toList();
    }

    @Test
    void runsEveryOrderType() throws IOException {
        var trades = run("""
                # comments and blank lines are skipped

                limit 1 sell 100 10
                  limit   2 buy 100 4
                fok 3 buy 100 7
                fok 4 buy 100 1
                ioc 5 buy 100 2
                amend 1 101 3
                post-only 6 buy 101 5
                market 7 buy 1
                post-only 8 buy 99 5
                cancel 1
                market 9 buy 1
                market 10 sell 5
                """);

        assertEquals(
                List.of(
                        new Trade(1, 2, 100, 4).toString(),
                        new Trade(1, 4, 100, 1).toString(),
                        new Trade(1, 5, 100, 2).toString(),
                        new Trade(1, 7, 101, 1).toString(),
                        new Trade(8, 10, 99, 5).toString()),
                trades);
    }

    @ParameterizedTest
    @CsvSource({
        "stop 3 buy 100 5, unknown order type stop",
        "limit 3 buy 100, 'limit takes 4 value(s), got 3'",
        "cancel 1 2, 'cancel takes 1 value(s), got 2'",
        "limit 3 hold 100 5, 'side must be buy or sell, got hold'",
        "limit 3 buy 100.5 5, not a whole number: 100.5",
        "limit 3 buy 100 0, price and quantity must be positive",
        "limit 1 buy 90 5, order 1 is already in the book",
    })
    void badLineStopsTheRunAndIsNamed(String badLine, String reason) {
        var e = assertThrows(
                IllegalArgumentException.class,
                () -> run("limit 1 sell 100 5\nmarket 2 buy 1\n" + badLine + "\nmarket 9 buy 1\n"));

        assertEquals("line 3: " + reason, e.getMessage());
        assertEquals(new Trade(1, 2, 100, 1) + System.lineSeparator(), out.toString());
    }
}
