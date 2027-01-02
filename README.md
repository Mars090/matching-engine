# Matching engine

A limit order book and matching engine in Java 21. It takes buy and sell orders for one symbol, matches them by price and then by arrival time, and reports the trades.

I'm building this in stages. Limit, market, immediate-or-cancel, fill-or-kill and post-only orders work today, and so do cancels, amendments and depth snapshots. It can also replay a Nasdaq ITCH 5.0 file and rebuild the book for one stock. There is a benchmark for throughput, latency and memory allocation. What's left is writing up the design and the results. [ROADMAP.md](ROADMAP.md) has the full list.

## Example

```java
OrderBook book = new OrderBook();
book.submit(1, Side.SELL, 10050, 100);
book.submit(2, Side.SELL, 10049, 40);

book.submit(3, Side.BUY, 10050, 60);
// Trade[makerId=2, takerId=3, price=10049, quantity=40]
// Trade[makerId=1, takerId=3, price=10050, quantity=20]

book.cancel(1); // true
book.cancel(2); // false, it already filled

book.submit(4, Side.SELL, 10051, 30);
book.submitIoc(5, Side.BUY, 10050, 10); // [], nothing for sale at 10050 or less
book.submitMarket(6, Side.BUY, 50);
// Trade[makerId=4, takerId=6, price=10051, quantity=30]

book.submit(7, Side.SELL, 10052, 20);
book.submitFok(8, Side.BUY, 10052, 25); // [], only 20 for sale so none of it trades
book.submitPostOnly(9, Side.BUY, 10052, 5); // false, it would trade with order 7
book.submitPostOnly(9, Side.BUY, 10051, 5); // true, it rests

book.amend(9, 10051, 3); // Optional[[]], smaller, so it keeps its place
book.amend(9, 10052, 3); // now it trades with order 7
// Optional[[Trade[makerId=7, takerId=9, price=10052, quantity=3]]]
book.amend(9, 10052, 1); // Optional.empty, it already filled

book.submit(10, Side.SELL, 10053, 5);
book.depth(Side.SELL, 2); // the best two sell prices
// [Level[price=10052, quantity=17], Level[price=10053, quantity=5]]
```

Order 2 fills first because it has the lower price. The 80 left on order 1 stays in the book until the cancel removes it. Order 6 asks for 50 but only 30 are for sale, so the other 20 are dropped.

## Run orders from a file

Build it first, then:

```
java -cp target/classes io.github.mars090.engine.OrderFileRunner examples/orders.txt
```

It prints one line per trade. For [examples/orders.txt](examples/orders.txt) that is:

```
Trade[makerId=2, takerId=3, price=10049, quantity=40]
Trade[makerId=1, takerId=3, price=10050, quantity=20]
Trade[makerId=1, takerId=4, price=10050, quantity=30]
Trade[makerId=5, takerId=7, price=10052, quantity=15]
```

Each line of the file is one of these. Blank lines and lines starting with `#` are skipped.

```
limit <id> <buy|sell> <price> <quantity>
ioc <id> <buy|sell> <price> <quantity>
fok <id> <buy|sell> <price> <quantity>
post-only <id> <buy|sell> <price> <quantity>
market <id> <buy|sell> <quantity>
amend <id> <price> <quantity>
cancel <id>
```

A line it can't use stops the run with an error giving the line number. Trades from earlier lines have already been printed by then. A rejected post-only order, or a cancel or amend for an order that isn't in the book, prints nothing.

## Replay a Nasdaq file

Nasdaq publishes some full days of its order feed at https://emi.nasdaq.com/ITCH/Nasdaq%20ITCH/. The files are several gigabytes each. Give the replay a file, a stock and a New York time, and it prints the best five prices on each side at that time:

```
java -cp target/classes io.github.mars090.engine.ItchReplay data/12302019.NASDAQ_ITCH50.gz AAPL 10:30
```

For Apple at 10:30 on 30 December 2019 that is:

```
BUY
Level[price=2863700, quantity=200]
Level[price=2863600, quantity=100]
Level[price=2863500, quantity=100]
Level[price=2863400, quantity=200]
Level[price=2863300, quantity=206]
SELL
Level[price=2864000, quantity=11832]
Level[price=2864100, quantity=252]
Level[price=2864200, quantity=317]
Level[price=2864400, quantity=237]
Level[price=2864500, quantity=17]
```

A tick is $0.0001 here, so the best buy price is $286.37. The file can be the `.gz` or unzipped. Hidden orders aren't in the feed, so they aren't in the book either.

## Benchmark

```
java -cp target/classes io.github.mars090.engine.Benchmark
```

It builds a list of 1,000,000 random limit orders and cancels, the same list every time, and plays it into a new book each time. After 20 plays to warm up the JVM, it does 10 for the throughput, 10 for the latency of each operation and one to count the bytes the book allocates. The first 10,000 operations are orders that fill the book. After that, cancels and new orders alternate. About 1 in 11 cancels arrives too late because the order has already filled.

The queue at each price used to be an `ArrayDeque`, which a cancel had to search. Changing it to a linked list gave these results on a shared 2-core cloud machine (Intel Xeon at 2.1 GHz, OpenJDK 21.0.13.1 on Linux):

| | `ArrayDeque` | Linked list |
|---|---|---|
| Operations per second | 4,404,557 | 6,556,429 |
| p50 | 179 ns | 145 ns |
| p99 | 757 ns | 605 ns |
| p99.9 | 3,363 ns | 1,103 ns |

Each figure is the median of five runs, alternating between the two versions because the machine's speed drifts. The `ArrayDeque` version reached about 5,900,000 operations per second on it earlier the same day, so only compare figures within the table. Each latency includes the cost of reading the clock. The next operation starts as soon as the last one finishes, so these are processing times and leave out any time an order would spend waiting in a queue.

After that I cut the memory the book allocates. A profile showed that about half of it was `Long` objects, mostly order ids boxed for the `HashMap` that finds an order by id. I replaced that map with a hash table that has `long` keys. An order that doesn't trade no longer creates an empty trade list either. Measured the same way on another shared 2-core cloud machine (Intel Xeon at 2.6 GHz, same JVM):

| | Before | After |
|---|---|---|
| Operations per second | 7,959,481 | 14,649,683 |
| Bytes allocated per operation | 118.5 | 43.7 |
| p50 | 136 ns | 91 ns |
| p99 | 575 ns | 357 ns |
| p99.9 | 1,054 ns | 649 ns |

What remains is mostly the order objects themselves and a boxed price for each order that rests.

## How it works

- Each side is a `TreeMap` from price to a FIFO queue of orders, with the best price first. The queue is a doubly linked list whose links are fields of the orders themselves.
- A trade happens at the resting order's price, so an aggressive buyer can pay less than their limit.
- An immediate-or-cancel order drops whatever it can't fill straight away. A market order is the same thing with the worst legal price as its limit, so both use the limit order matching code.
- A fill-or-kill order first counts what is for sale (or wanted) at its limit or better. If that covers the full quantity it matches as an immediate-or-cancel order. Otherwise it does nothing.
- A post-only order is rejected if it would trade on arrival. It is never moved to a different price.
- An amend sets the price and the unfilled quantity of a resting order. Lowering only the quantity keeps its place in the queue. A new price or a larger quantity cancels the order and submits it again under the same id, so it goes to the back and can trade on arrival. That includes orders that started as post-only, because the book doesn't remember how an order was submitted.
- A depth snapshot lists the best few prices on one side with the total quantity at each. It adds up the orders at those prices when asked, so it costs more when the queues are long. The list is a copy, so it doesn't change as the book does.
- Prices are whole ticks stored in a `long`. Floating point can't represent 100.10 exactly, and rounding error could split one price into two levels.
- A hash table from order id to resting order lets a cancel go straight to the order and unlink it from its queue, however long the queue is. Only a cancel that empties a price level has to look that price up in the `TreeMap`, to remove it.
- I wrote that hash table myself, because a `HashMap` allocates a `Long` and a node for every order. Orders in the same bucket link to each other through a field, as they do in the price queues. Unlike a `HashMap`, it has no protection against ids chosen to land in the same bucket, which would make lookups slow.
- Submitting an id that is still in the book throws an exception before any matching happens. An id can be used again once its order has filled or been cancelled.
- The ITCH parser (`ItchMessage.parse`) takes the bytes of one message and returns an add, execute, cancel, delete or replace, or nothing for message types that don't change the book. A message with the wrong length throws an exception, because it probably means the reader has lost its place in the file. It leaves out the timestamps and the prices on executions.
- The replay never matches orders itself. The file already says which orders traded, so each message only adds to, reduces or removes the order it names. A message for an order that isn't in the book, or that takes off more than is left, stops the replay with an error.
- The book is single-threaded, which keeps the order of events deterministic.

## Build

Needs JDK 21 and Maven.

```
mvn verify
```

This also runs the tests. One of them sends 200,000 random orders, cancels and amendments to the book and to a second version that keeps every order in one list and scans it each time. The two have to give the same trades and the same price levels after every step. The random seeds are fixed, so a failure happens again on the next run. If the two disagree, the message says at which seed and step.
