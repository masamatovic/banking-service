# Banking Service

A concurrency-safe, in-memory banking service module in Java 17 with Spring Boot. Spring is used only for dependency injection and project structure-there is no web layer, no REST controllers, no HTTP endpoints. "Service" here means a software module that other in-process code (or the test suite) consumes directly.

## Capabilities

- Open an account, with an initial deposit or empty via the no-arg `openAccount()` (zero balance)
- Deposit
- Withdraw (overdrafts are never allowed)
- Transfer between two accounts (atomic-all-or-nothing)
- Balance inquiry
- An append-only audit log of every balance change

## Build & run the tests

Requires JDK 17+. A Maven wrapper (`mvnw`) is included, so no local Maven install is needed.

```
# Full test suite (unit + audit-log + concurrency + Spring context)
./mvnw test

# Compile and package (produces target/banking-service-1.0.0.jar)
./mvnw package
```

(If you have Maven installed, `mvn test` / `mvn package` work identically.)

`BankingApplication` has a `main` that boots the Spring context to show the beans wire together, but the project is meant to be used as a library: inject `BankingService` and call its methods. `mvn spring-boot:run` just starts and exits, since there is no web server to keep the process alive.

## Usage

`BankingService` is the entry point. Inject it (or construct it directly) and call its operations; all amounts are `Money` values.

```java
BankingService bank = new BankingService(
        new InMemoryAccountRepository(),
        new InMemoryTransactionLog(),
        new LockManager());

long alice = bank.openAccount(Money.from("100.00"));
long bob   = bank.openAccount();                 // opens with a zero balance

bank.deposit(alice, Money.from("50.00"));        // alice: 150.00
bank.withdraw(alice, Money.from("20.00"));       // alice: 130.00
bank.transfer(alice, bob, Money.from("30.00"));  // alice: 100.00, bob: 30.00

bank.getBalance(alice);                          // -> Money 100.00
bank.getTransactionHistory(bob);                 // -> audit entries involving bob

bank.withdraw(bob, Money.from("999.00"));        // throws InsufficientFundsException
```

## Architecture

One-directional layering-each layer depends only on the ones below it:

```
service/      BankingService-operations, validation, orchestration
              LockManager   -concurrency control (one lock per account id)
   │
repository/   AccountRepository + InMemoryAccountRepository (ConcurrentHashMap)
              TransactionLog   + InMemoryTransactionLog     (audit trail)
   │
domain/       Account (entity), Money (value object), Transaction (audit record)
   │
exception/    InsufficientFundsException, AccountNotFoundException,
              InvalidAmountException, SameAccountTransferException
```

**domain/**-the core model. `Money` is an immutable value object wrapping `BigDecimal`, normalized to scale 2 with HALF_EVEN rounding; arithmetic returns new instances. `Account` is a pure domain entity with no concurrency concern of its own-its balance is private, has no setter, and changes only through `credit`/`debit` (and `debit` refuses to overdraw). Locking lives in the service layer, not on the entity. `Transaction` is an immutable write-once audit entry.

**repository/**-persistence behind interfaces, so the in-memory implementations can later be swapped for database-backed ones. `InMemoryAccountRepository` uses a `ConcurrentHashMap` with an `AtomicLong` id sequence; `InMemoryTransactionLog` uses a `ConcurrentLinkedQueue`.

**service/**-`BankingService` validates input, acquires the right account lock(s) via the `LockManager`, mutates balances, and records audit entries. `LockManager` owns concurrency control: one `ReentrantLock` per account id (held in a `ConcurrentHashMap`, created lazily with `computeIfAbsent`), exposed through `withAccountLock` / `withTwoAccountLocks`, which run caller-supplied work under the lock(s) and always release in a `finally`. Keying the lock by id rather than on the entity is what keeps the strategy correct if accounts are later loaded fresh from a database (see Design decisions & trade-offs).

**exception/**-a small hierarchy of unchecked, domain-specific exceptions rooted at `BankingException`.

## Audit log

Every successful money-movement operation is recorded in an append-only trail.

`Transaction` is an immutable record holding a UUID, the operation type (DEPOSIT, WITHDRAWAL, TRANSFER), the source account id, the destination account id (null for deposit/withdrawal), the amount, and an `Instant` timestamp. A transfer is one entry (source → destination), not two.

`InMemoryTransactionLog` stores entries in a `ConcurrentLinkedQueue`, safe under concurrent writes; `findAll` and `findByAccountId` return unmodifiable defensive copies so callers can't mutate the log. `BankingService` records each entry after the balance change succeeds and while still holding the relevant lock(s), so the entry and the balance change stay consistent and correctly ordered. Failed operations are never logged-a rejected overdraft throws before the record call is reached. Opening an account with an initial deposit is money entering the account, so it is logged as a DEPOSIT; opening an empty account moves no money and is not logged.

History can be queried for the whole bank (`getTransactionHistory()`) or for one account (`getTransactionHistory(accountId)`, returning entries where it is source or destination).

## Concurrency

**Per-account locking.** The `LockManager` holds one `ReentrantLock` per account id. Single-account operations (deposit, withdraw, balance read) lock just that account, so operations on different accounts run in parallel and only same-account operations serialize. Callers never touch a raw lock-they pass work to `withAccountLock` / `withTwoAccountLocks`, and the manager applies the `lock()` / `try` / `finally unlock()` internally, so a lock is always released and can never be taken without a matching release, even if a business rule throws mid-operation.

This is what prevents lost updates. Without locking, two threads could both read a balance of 100, each add 10, and both write 110-one deposit lost. The per-account lock makes the read-modify-write atomic.

**Ordered locking for transfers.** A transfer holds both account locks at once, which is where deadlock can appear:

- Thread A transfers 1 → 2: grabs lock(1), waits for lock(2).
- Thread B transfers 2 → 1: grabs lock(2), waits for lock(1).
- Each holds what the other needs, and they wait forever.

The fix is a total order on lock acquisition: a transfer always locks the smaller id first, then the larger, regardless of direction. If every thread takes locks in the same order, the circular wait that this deadlock needs can't form. In the example, A and B both try lock(1) first; one wins and finishes while the other waits its turn. This lives in `LockManager.withTwoAccountLocks`, with the reasoning in the code comments.

**What the concurrency tests check.** The tests drive the service from many threads (an `ExecutorService`, with a `CountDownLatch` so threads start together) and assert on the exact final state:

- *Conservation of money*-several accounts start with a known total, then thousands of random transfers run concurrently. Afterwards the sum of all balances equals the starting total and no balance is negative, so money was only moved, never created or lost.
- *Deadlock prevention*-many transfers run in opposing directions (A→B and B→A) at once. The test asserts every thread finishes within a timeout; a deadlock would hang and fail it.
- *Audit log integrity*-after a concurrent mix of operations, the number of logged entries equals the number of successful operations, so the log neither drops successes nor records failures.

## Why BigDecimal for money

`double`/`float` are binary floating point and can't represent most decimal fractions exactly-`0.1 + 0.2` gives `0.30000000000000004`. Those errors accumulate and create or destroy cents. `BigDecimal` stores decimal digits exactly. Every amount is pinned to scale 2 with HALF_EVEN ("banker's") rounding, which avoids the upward bias HALF_UP introduces when many rounded values are summed.

## Design decisions & trade-offs

Conscious scope choices for this exercise, not oversights:

- **In-memory storage.** The repositories are interfaces with `ConcurrentHashMap` implementations, keeping the focus on domain logic and concurrency. A real system would use a relational DB and let it enforce consistency: a transaction per operation, a `CHECK (balance >= 0)` constraint as a hard backstop against overdrafts, and `@Version` optimistic locking instead of application-level locks.
- **Locks keyed by account id, not on the entity.** If the lock lived on `Account`, it would only work while the repository returns the same instance every time. Behind JPA, `findById` returns a fresh instance per call, so each caller would get a different lock and mutual exclusion would silently break. Keying by id keeps the strategy correct regardless of storage.
- **Single currency.** `Money` has no `Currency` field. A multi-currency version would add one and reject cross-currency arithmetic.
- **Timestamps use `Instant.now()` directly.** Adequate here. For deterministic tests, a `java.time.Clock` would be injected instead.
- **Account opening logged as DEPOSIT.** Given the three-type set (DEPOSIT/WITHDRAWAL/TRANSFER), a funded opening is recorded as a deposit. A dedicated `ACCOUNT_OPENED` event would keep more intent if the type set could grow.
- **The audit log is a side-effect store, not the source of truth.** Balances are the authoritative state; the log records what happened alongside them. An event-sourced design would invert this, making the log authoritative and balances a projection rebuilt from it.

## Future improvements

- **Optimistic locking (CAS + retry)** as an alternative model: version each account, attempt the update, retry on a version conflict instead of holding locks. Scales better under low contention and drops lock-ordering concerns, at the cost of retry logic.
- **Database persistence with JPA + DB-level constraints:** accounts in a relational store with a `CHECK (balance >= 0)` constraint and `@Transactional` boundaries, so durability and atomicity come from the database rather than in-process locks.
- **Idempotency keys for transfers:** a client-supplied key per transfer so a retried request (after a timeout) is applied once, not twice.
- **Persistent audit log:** move the in-memory log to a durable append-only store (an immutable ledger table or event log), ideally with double-entry bookkeeping so balances can be reconstructed from history.

## AI usage

I used Claude Code as an implementation tool while driving the design myself.
The decisions were mine: reading the task as a module rather than an API (no web
layer), choosing in-memory storage over a database for this scope, the per-account
locking strategy with ordered locking for deadlock prevention, adding an audit log,
and where to stop (currency, persistence, and idempotency are deliberately left as
trade-offs). I directed Claude Code to scaffold and implement against those decisions,
then reviewed and refined the result-going through each class to verify the logic,
tighten the code, and ensure I can account for every line.