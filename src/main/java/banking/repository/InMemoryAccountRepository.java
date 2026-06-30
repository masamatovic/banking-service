package banking.repository;

import banking.domain.Account;
import org.springframework.stereotype.Repository;

import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Thread-safe in-memory AccountRepository backed by a ConcurrentHashMap.
 *
 * The map makes "find the account" safe, but it does NOT protect the mutable
 * balance inside an account — that is the job of the per-account lock coordinated
 * by the service layer (the map makes lookup safe; the lock makes balance changes safe).
 *
 * Ids come from an AtomicLong so concurrent account creation can never hand out
 * the same id twice.
 */
@Repository
public class InMemoryAccountRepository implements AccountRepository {

    private final ConcurrentHashMap<Long, Account> accounts = new ConcurrentHashMap<>();
    private final AtomicLong idSequence = new AtomicLong(0);

    @Override
    public long nextId() {
        return idSequence.incrementAndGet();
    }

    @Override
    public Account save(Account account) {
        accounts.put(account.getId(), account);
        return account;
    }

    @Override
    public Optional<Account> findById(long id) {
        return Optional.ofNullable(accounts.get(id));
    }

}
