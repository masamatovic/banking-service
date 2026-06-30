package banking.repository;

import banking.domain.Account;

import java.util.Optional;

/**
 * Persistence abstraction for Account aggregates.
 *
 * Keeping this an interface lets the in-memory implementation be swapped for a
 * real database-backed one (e.g. JPA) without touching the service layer.
 */
public interface AccountRepository {

    /** @return a process-unique, monotonically increasing account id. */
    long nextId();

    /** Stores (or replaces) the account, keyed by its id. */
    Account save(Account account);

    Optional<Account> findById(long id);
}
