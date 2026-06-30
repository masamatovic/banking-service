package banking.repository;

import banking.domain.Transaction;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.stream.Collectors;

/**
 * Thread-safe in-memory TransactionLog backed by a ConcurrentLinkedQueue,
 * which supports lock-free concurrent appends from many threads.
 */
@Repository
public class InMemoryTransactionLog implements TransactionLog {

    private final ConcurrentLinkedQueue<Transaction> entries = new ConcurrentLinkedQueue<>();

    @Override
    public void record(Transaction transaction) {
        entries.add(transaction);
    }

    @Override
    public List<Transaction> findByAccountId(long accountId) {
        return entries.stream()
                .filter(t -> t.involves(accountId))
                .collect(Collectors.toUnmodifiableList());
    }

    @Override
    public List<Transaction> findAll() {
        return List.copyOf(entries);
    }
}
