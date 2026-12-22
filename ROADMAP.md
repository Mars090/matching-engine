# Roadmap

- [x] Limit orders with price-time priority
- [x] Cancel by order id, and reject duplicate ids
- [ ] Market and immediate-or-cancel orders
- [ ] Fill-or-kill and post-only orders
- [ ] Amend an order: a smaller quantity keeps its place in the queue, any other change loses it
- [ ] Randomised test that compares the book with a slow, obvious reference version
- [ ] Depth snapshot of the top N price levels
- [ ] Command line runner that reads orders from a text file and prints trades
- [ ] Nasdaq ITCH 5.0 parser for add, execute, cancel, delete and replace messages
- [ ] Replay an ITCH file and rebuild the book for one symbol
- [ ] Benchmark: throughput, and p50, p99 and p99.9 latency
- [ ] Replace the per-price queues with linked lists so a cancel takes constant time, with before and after numbers
- [ ] Cut allocation on the hot path, with before and after numbers
- [ ] Write up the design and the benchmark results
