package banking.repository;

import banking.domain.Transaction;

import java.util.List;

/**
 * Append-only audit trail of every balance-changing event.
 *
 * Append-only by design: audit records are written once and never updated or
 * deleted, which is what makes them trustworthy for reconstruction and reconciliation.
 */
public interface TransactionLog {

    /** Appends an audit entry. Safe to call concurrently from many threads. */
    void record(Transaction transaction);

    /**
     * @return all entries that involve the given account as either source or
     * destination, in the order they were recorded. The returned list is an
     * unmodifiable defensive copy.
     */
    List<Transaction> findByAccountId(long accountId);

    /**
     * @return every recorded entry, in insertion order, as an unmodifiable
     * defensive copy so callers cannot mutate the underlying log.
     */
    List<Transaction> findAll();
}
