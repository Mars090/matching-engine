# Matching engine

A limit order book and matching engine in Java 21. It takes buy and sell orders for one symbol, matches them by price and then by arrival time, and reports the trades.

I'm building this in stages. Limit orders and cancels work today. Next come more order types, a replay of Nasdaq ITCH market data, and latency and throughput benchmarks. [ROADMAP.md](ROADMAP.md) has the full list.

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
```

Order 2 fills first because it has the lower price. The 80 left on order 1 stays in the book until the cancel removes it.

## How it works

- Each side is a `TreeMap` from price to a FIFO queue of orders, with the best price first.
- A trade happens at the resting order's price, so an aggressive buyer can pay less than their limit.
- Prices are whole ticks stored in a `long`. Floating point can't represent 100.10 exactly, and rounding error could split one price into two levels.
- A `HashMap` from order id to resting order lets a cancel go straight to the right price level. It then scans that level's queue for the order.
- Submitting an id that is still in the book throws an exception before any matching happens. An id can be used again once its order has filled or been cancelled.
- The book is single-threaded, which keeps the order of events deterministic.

## Build

Needs JDK 21 and Maven.

```
mvn verify
```
