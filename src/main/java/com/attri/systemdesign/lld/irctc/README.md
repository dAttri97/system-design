# IRCTC-style train booking — in-memory design

Implementation of [IRCTC_PRD.md](IRCTC_PRD.md). No external dependencies; JDK 21 only.

```bash
./mvnw -q compile && java -cp target/classes com.attri.systemdesign.lld.irctc.IrctcSystemDemo
```

```bash
./mvnw -q -Dtest=IrctcSystemTest test
```

The first command walks through every requirement on a fixed clock; the second runs 20 tests,
including a 64-thread race for one seat, repeated five times.

## Layout

```
com.attri.systemdesign.lld.irctc
├── IrctcSystem              composition root — wires repositories into services
├── IrctcSystemDemo          runnable walk-through of every requirement
├── model/                   Train, Schedule, RouteStop, RouteSegment, TrainRun, RunKey,
│                            Seat, SeatState, Booking, SearchResult, Station, User
├── policy/                  SeatOccupancyPolicy strategy — whole-run (V1) vs segment-overlap
├── service/                 UserService, AdminService, SearchService, BookingService
├── repository/              interfaces + SeatInventory (the double-booking guard)
│   └── inmemory/            ConcurrentHashMap-backed implementations
├── exception/               IrctcException hierarchy
└── util/                    MutableClock (injectable time), IdempotencyStore
```

Services depend on repository *interfaces*, so replacing the in-memory store with JPA touches only
`IrctcSystem` and the `inmemory` package.

## The three-layer timetable

The PRD's central correction — a schedule is not a run — is the spine of the model.

| Layer | Holds | Why separate |
| --- | --- | --- |
| `Train` | number, name, seat layout | A property of the rake, not of a date |
| `Schedule` | ordered `RouteStop`s with **minute offsets**, days of week, validity range | Date-independent, so one row serves every date the train runs |
| `TrainRun` | schedule + `run_date` + status | What search filters on and what seat inventory hangs off |
| `SeatInventory` | one mutable `Seat` per number **per run** | Availability is a question about a date, never about a template |

Offsets rather than timestamps are what make a stop reusable; an overnight leg is just an offset
past 1440. `Schedule.runsOn(date)` is a pure function, so no year of empty run rows is needed to
answer a search — runs are materialised lazily, on the first write that needs one.

## Design decisions worth calling out

**Run ids are derivable, so search never writes.** `RunKey` renders a run as
`{scheduleId}#{runDate}`. Search can therefore name a run and report its availability for a date
that has no row behind it yet (availability there is simply the train's capacity); only
`hold`/`confirm`/`cancelRun` materialise the run and its inventory. That is what lets the read path
be served from a replica or cache per the PRD's NFR while the write path stays on the source of
truth — and it keeps browsing from littering the database with rows for dates nobody booked.

**`RouteSegment` is half-open over stop sequences, `[from, to)`.** The rider alighting at JHS and
the one boarding at JHS do not collide, so "can these two share a seat?" reduces to
`RouteSegment.overlaps`. Sub-route search (FR4) falls straight out of sequence comparison —
`seq(AGC) < seq(BPL)` on the same schedule — with no special case for "intermediate stop", and the
reverse direction correctly does not match, because that is a different schedule.

**Optimistic locking, exactly as the PRD specifies, with no locks at all.** A `Seat` is an
`AtomicReference<SeatState>`, where `SeatState` bundles status, owner, segment, TTL and `version`
into one immutable value. A hold is a compare-and-set: losing it means another rider won the race,
which is the in-memory form of a zero-row `UPDATE ... WHERE id = ? AND version = ?`. Bundling the
whole state into one value means there is no window where a seat is "booked by nobody". Contention
is **per seat**, so riders fighting over `S1-07` never block riders taking `S1-08` — the difference
between a train-wide bottleneck and a seat-wide one during a Tatkal rush.

> The PRD notes that under extreme contention a per-seat Redis lock beats repeated optimistic
> retries. That is a deployment change, not a design change: it slots in behind `SeatInventory`
> without touching the services.

**Multi-seat holds are compensated, not atomic.** A family of four issues four independent claims;
if the fourth fails, the first three are released and the whole request is rejected. The rider never
gets a partial family booking, and the alternative — a lock across the run — would reintroduce the
train-wide bottleneck to solve a microsecond-wide window.

**Hold expiry is evaluated on read, not by a sweeper.** `SeatState.isActiveAt(now)` treats a lapsed
hold as free, so a seat returns to the pool the instant its TTL passes whether or not any job runs
(FR8). `releaseExpiredHolds()` exists only to tidy booking *rows* so a rider's history says
`EXPIRED` instead of a stale `HELD` — availability never waits for it. `Seat.release` also only
releases a seat this booking still owns, so a sweeper running late cannot evict the rider who took
the seat in the meantime.

**A hold and a booking are one row, not two.** `Booking` carries the lifecycle
`HELD → CONFIRMED → CANCELLED`, plus `EXPIRED`. That keeps `/bookings/hold` and `/bookings/confirm`
operating on one identity, and leaves "what did this rider try to book?" answerable after an expiry.
Seats move from `activeSeats` to `cancelledSeats` individually, which is exactly what the PRD's
partial-cancellation edge case needs — one passenger drops out, the rest stay confirmed, and the
booking closes itself once nothing is left.

**Every state transition returns what it actually did.** `markConfirmed`, `markExpired`,
`cancelSeats` and `TrainRun.markCancelled` are synchronized and report whether *this* caller
performed the change. Two threads cancelling one booking cannot both release the seats: exactly one
gets a non-empty set back, and only that one touches inventory.

**Idempotency is a first-class store, not a flag.** `IdempotencyStore.execute` runs a write at most
once per key via atomic `computeIfAbsent`, so a double-tap or a retried webhook returns the original
booking rather than claiming a second set of seats. A body that throws stores nothing, so a failed
hold stays retryable under the same key. The database equivalent is a unique index on
`idempotency_key` with "insert, and on conflict return the existing row".

**Cancelling a run keeps its bookings.** `cancelRun` flips run status and hands back the affected
bookings in a `RunCancellation` (FR3). Seats are deliberately *not* released and bookings are *not*
silently dropped — refund versus rebook is an open question in the PRD, and the one unacceptable
outcome is a confirmed seat disappearing with nobody holding the list.

**The clock is injected.** Every time rule — TTL expiry, "has this train already departed?" — reads
`LocalDateTime.now(clock)`, so the demo and tests state the time outright instead of sleeping.

## Seat occupancy is a strategy

The PRD is in slight tension with itself: FR5 asks for availability "for the matched segment", while
Scope puts partial-segment resale out of V1. Resolved by making the rule pluggable:

| Policy | Rule | Status |
| --- | --- | --- |
| `WholeRunOccupancyPolicy` | any active occupant blocks the seat for the whole run | **V1 default** |
| `SegmentOverlapOccupancyPolicy` | only an *overlapping* segment blocks it | the fast-follow, implemented to prove the seam |

V1 ships the conservative rule — it can under-sell but never double-book — and FR5 is satisfied
because availability is still *counted* per segment. Switching to per-leg resale is one constructor
argument in `IrctcSystem`; no seat, inventory or service code changes (`IrctcSystemTest` and the
demo both exercise it). What it would still need before shipping: fare splitting per leg, and a
policy for a seat whose first leg is cancelled.

## Schema refinements against the PRD table

| PRD | Here | Why |
| --- | --- | --- |
| `Schedule(days_of_week, valid_from, valid_to)` | plus `start_time` | Offsets are relative to *something*; without the origin departure time a run has no wall clock |
| `RouteStop.arrival/departure_offset` nullable at the ends | origin has both `0`, terminus repeats its arrival | Avoids nullable columns for what is really "no dwell time" |
| `Booking.seat_ids` | `activeSeats` + `cancelledSeats` | Per-seat cancellation needs per-seat state, not one array |
| separate hold and booking | one `Booking` with a `HELD` state and TTL | One identity across hold → confirm → cancel |
| `TrainRun.id` surrogate | `{scheduleId}#{runDate}` | Lets search reference a run it has not materialised |

## API surface

| PRD endpoint | Method |
| --- | --- |
| `POST /admin/trains` | `AdminService.createTrain` |
| `POST /admin/schedules` | `AdminService.defineSchedule` |
| `DELETE /admin/schedules/{id}/runs/{date}` | `AdminService.cancelRun` → `RunCancellation` |
| `GET /search?from=&to=&date=` | `SearchService.search` (+ `availableSeats` for the seat map) |
| `POST /bookings/hold` | `BookingService.hold` / `holdAny` (idempotency key required) |
| `POST /bookings/confirm` | `BookingService.confirm` (idempotency key required) |
| `GET /bookings/{id}` | `BookingService.requireBooking` / `bookingsOf` |
| `DELETE /bookings/{id}` | `BookingService.cancel` / `cancelSeats` |

## What is deliberately absent

Fares and payment internals (the confirm call assumes payment already succeeded), waitlist/RAC,
multiple coach classes, and quotas — all out of V1 scope per the PRD, and each big enough to want
its own design pass. Persistence is in-memory: the concurrency guarantees here are the single-process
analogue of a unique constraint plus a versioned update, and would move into the database unchanged.
