package banking.service;

import org.springframework.stereotype.Component;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

/**
 * Owns all concurrency control for account operations.
 *
 * The lock for an account is keyed by its id and held here, NOT on the Account entity.
 * This deliberately decouples locking from object identity: an in-memory repository hands
 * back the same Account instance every time, but a database-backed repository would return
 * a fresh instance per lookup. If the lock lived on the entity, each lookup would get a
 * different lock and mutual exclusion would silently break (lost updates, no error). Keying
 * the lock by id makes the strategy correct regardless of how accounts are stored.
 *
 * Callers never see a raw lock. They pass the work to run while the lock is held, so a lock
 * can never be acquired without a matching release.
 */
@Component
public class LockManager {

    // One lock per account id. computeIfAbsent makes lock creation itself thread-safe, so
    // two threads racing on a never-before-seen id still share a single lock.
    private final ConcurrentHashMap<Long, ReentrantLock> locks = new ConcurrentHashMap<>();

    private ReentrantLock lockFor(long accountId) {
        return locks.computeIfAbsent(accountId, id -> new ReentrantLock());
    }

    /** Runs action while holding the given account's lock and returns its result. */
    public <T> T withAccountLock(long accountId, Supplier<T> action) {
        ReentrantLock lock = lockFor(accountId);
        lock.lock();
        try {
            return action.get();
        } finally {
            // Always release, even if the action throws a business-rule exception.
            lock.unlock();
        }
    }

    /**
     * Runs action while holding BOTH account locks at once-used for transfers.
     *
     * Why ordered locking makes deadlock impossible: a transfer must hold both locks, so the
     * classic deadlock is thread A locking 1 then waiting for 2, while thread B locks 2 then
     * waits for 1 - a cycle that never resolves. We impose a global total order on lock
     * acquisition: always take the smaller account id first, then the larger, regardless of
     * transfer direction. With every thread acquiring locks in the same order, a circular
     * wait (one of the four Coffman conditions for deadlock) can never form, so deadlock is
     * impossible. In the example both A and B try to take lock(1) first; one wins and runs to
     * completion while the other waits its turn.
     *
     * @throws IllegalArgumentException if both ids are equal (callers must reject that earlier)
     */
    public void withTwoAccountLocks(long firstAccountId, long secondAccountId, Runnable action) {
        if (firstAccountId == secondAccountId) {
            throw new IllegalArgumentException(
                    "Cannot lock the same account twice: " + firstAccountId);
        }

        long lowerId = Math.min(firstAccountId, secondAccountId);
        long higherId = Math.max(firstAccountId, secondAccountId);

        ReentrantLock lowerLock = lockFor(lowerId);
        ReentrantLock higherLock = lockFor(higherId);

        lowerLock.lock();
        try {
            higherLock.lock();
            try {
                action.run();
            } finally {
                higherLock.unlock();
            }
        } finally {
            // Reverse-order release inside nested finally blocks so both locks are always
            // freed regardless of where an exception is thrown.
            lowerLock.unlock();
        }
    }
}
