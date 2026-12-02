# PRD: IRCTC-Style Train Booking Platform

2026-09-20 · @Devashish

This PRD defines a train scheduling, search, and seat-booking platform modeled on the interview prompt, refining the proposed schema to correctly handle date-specific train runs and concurrent seat booking.

## Overview & Goals

Build the core booking loop for a train reservation platform: operators publish train schedules, riders search by origin, destination, and date, and riders reserve seats without double-booking.

**Goals**

1. Let admins define a train's stops and timings once and reuse it across dates it runs.
2. Let a rider search A → B on a given date and see real seat availability, including sub-routes of a longer run.
3. Let a rider hold and confirm seats with a correctness guarantee — no two riders ever hold the same seat on the same run.

**Non-goals for this exercise:** pricing/fare rules, payment processing internals, loyalty or quota systems (Tatkal, ladies, senior citizen) — called out again in Scope.

## Scope

| In scope (V1) | Out of scope (V1) |
| --- | --- |
| Admin: create trains, define recurring schedules with ordered stops | Fare/pricing engine |
| Search by origin, destination, date (including sub-routes of a longer run) | Payment processing (assumed external, called via API) |
| Seat hold → confirm → cancel, single coach class | Multiple coach classes / berth types (Sleeper, AC, etc.) |
| Race-safe seat booking (no double-booking) | Waitlist / RAC (reservation against cancellation) |
| Booking status lookup and cancellation | Partial-segment seat resale (seat freed only on the unbooked leg) |

The right-hand column isn't dropped forever — each is a real IRCTC feature — but each adds enough complexity (fare rules, multi-class inventory, queueing) to deserve its own design pass rather than being folded into V1.

## Personas & Use Cases

**Admin (railway operator staff)** — defines what exists to be booked.

- Create a train and its ordered list of stops with arrival/departure offsets.
- Set which days of the week (or specific dates) the train runs.
- Amend or cancel a scheduled run.

**Rider** — finds and books a journey.

- Search trains running from station A to station B on a chosen date, including trains where A and B are intermediate stops of a longer route.
- View seat availability for a specific run.
- Hold seats, complete booking, and later view or cancel that booking.

## Functional Requirements

**Admin — scheduling**

- FR1: Create a train (name, number).
- FR2: Define a schedule for a train: ordered stops, arrival/departure offset at each stop, and the recurrence (days of week or a specific date range).
- FR3: Cancel or modify a future run; already-booked seats on that run must be flagged for admin follow-up (refund/rebook), not silently dropped.

**Search**

- FR4: Given origin, destination, and date, return every train whose route visits origin before destination in stop sequence on a run that occurs on that date.
- FR5: Return live seat availability for the matched segment, not just for the train's full route.

**Booking**

- FR6: Rider selects a specific run and one or more seats; the platform holds those seats for a short window.
- FR7: Rider confirms the booking (post-payment); held seats become booked and the hold is released.
- FR8: An expired, unconfirmed hold automatically releases the seat back to availability.
- FR9: Rider can view and cancel an existing booking; cancellation releases the seat(s).


## Data Model

| Entity | Key fields | Notes |
| --- | --- | --- |
| `User` | id, name, email, role | `role` (admin/rider) replaces a separate permission-mapper table for this scope |
| `Train` | id, name, number | The reusable template — e.g., "12301 Rajdhani Express" |
| `Schedule` | id, train\_id, days\_of\_week, valid\_from, valid\_to | The recurring timetable pattern; no absolute date |
| `RouteStop` | id, schedule\_id, station\_id, sequence, arrival\_offset\_min, departure\_offset\_min | Offsets from run start, not timestamps — makes the schedule date-independent |
| `TrainRun` | id, schedule\_id, run\_date, status | One row per calendar date the train actually runs; this is what search filters on and what seat inventory hangs off |
| `SeatInventory` | id, train\_run\_id, seat\_number, status, version | Scoped to a specific run, not the schedule template; `version` drives optimistic locking |
| `Booking` | id, user\_id, train\_run\_id, from\_station\_id, to\_station\_id, seat\_ids, status, idempotency\_key, created\_at | Now unambiguous about which date's run is booked |

**Revised search query**, joining through `TrainRun` instead of filtering a timestamp directly on `Route`:

```sql
SELECT t.*
FROM train t
JOIN schedule s ON s.train_id = t.id
JOIN train_run tr ON tr.schedule_id = s.id AND tr.run_date = ?
JOIN route_stop r1 ON r1.schedule_id = s.id
JOIN route_stop r2 ON r2.schedule_id = s.id
WHERE r1.station_id = ?
  AND r2.station_id = ?
  AND r1.sequence < r2.sequence
```

The sequence-comparison logic from the original answer carries over unchanged — that part was already correct.

## Booking Flow

A hold-then-confirm pattern keeps payment latency from blocking seat availability for other riders.

```mermaid
sequenceDiagram
    participant Rider
    participant Search
    participant Booking
    participant Inventory
    participant Payment

    Rider->>Search: search(from, to, date)
    Search-->>Rider: matching runs + seats
    Rider->>Booking: hold(train_run_id, seats)
    Booking->>Inventory: lock seats (short TTL)
    Inventory-->>Booking: hold confirmed
    Booking-->>Rider: hold id + expiry
    Rider->>Payment: pay(hold_id)
    Payment-->>Booking: payment success
    Booking->>Inventory: mark seats booked
    Booking-->>Rider: booking confirmed
```

If the TTL expires before payment completes, the hold is released and the seats return to the available pool automatically — no booking-side cleanup needed.

## API Design

| Endpoint | Method | Purpose |
| --- | --- | --- |
| `/admin/trains` | POST | Create a train |
| `/admin/schedules` | POST | Define a schedule: stops, offsets, recurrence |
| `/admin/schedules/{id}/runs/{date}` | DELETE | Cancel a specific date's run |
| `/search?from=&to=&date=` | GET | List matching runs with seat availability |
| `/bookings/hold` | POST | Hold seats for a run (idempotency key required) |
| `/bookings/confirm` | POST | Confirm a hold after payment |
| `/bookings/{id}` | GET | View booking status |
| `/bookings/{id}` | DELETE | Cancel a confirmed booking |

Both `hold` and `confirm` take a client-generated idempotency key — a retried request (network blip, double-tap) must not create two holds or two bookings.

## Non-Functional Requirements

**Correctness over latency on the booking path.** Two riders racing for the last seat must never both succeed. `SeatInventory.version` gives optimistic locking: a `hold` does `UPDATE ... WHERE id = ? AND version = ?`; a zero-row update means someone else won the race, and that rider gets "seat no longer available" with a refreshed availability list. Under low contention this is cheap and lock-free. Under Tatkal-style rush contention on a handful of hot seats, optimistic locking causes repeated retries — a per-seat short-lived Redis lock during the hold step (same pattern as the Paytm idempotency-guard story) trades a small amount of latency for far fewer wasted retries at high contention.

**Search is read-heavy, booking is write-critical — scale them differently.** Search should hit a cache or read replica with seat-availability counts kept eventually-consistent (a few seconds of staleness is fine for browsing); the hold/confirm path must hit the source of truth, since staleness there directly causes double-booking.

**Idempotency everywhere on the write path.** Every `hold` and `confirm` call must be safe to retry — network retries are the norm, not the exception, at this scale.

**Target SLAs:** search P99 under \~300ms; hold/confirm success rate not degrading under peak (e.g., Tatkal-opening) load, even if that means queuing requests rather than serving all of them immediately.

## Edge Cases & Open Questions

**Edge cases**

- Two riders hold the same seat simultaneously → optimistic-lock version check rejects the loser; UX shows updated availability instantly.
- Rider holds seats then abandons checkout → TTL expiry auto-releases, no manual cleanup.
- Admin cancels a run that already has bookings → run status flips to cancelled; existing bookings need a defined refund/rebook policy (open question below).
- A booking spans multiple seats and the rider cancels only some → booking splits into per-seat cancellation records so inventory updates independently per seat.

**Open questions to confirm before implementation**

1. Do trains have multiple coach classes (Sleeper/AC) needing separate fare and inventory per class, or is this single-class for V1?
2. Is partial-segment seat resale required (a seat booked A→C freed for D→F), or is a seat locked for the entire run once booked?
3. What's the cancellation/refund policy, and is it needed for V1 or a fast-follow?
4. Is payment fully external (platform just calls out and waits for a webhook), or does booking own any part of the payment state machine?
