package banking.domain;

import java.time.Instant;
import java.util.UUID;

/**
 * Immutable audit-trail record describing a single successful money-movement operation.
 *
 * Implemented as a Java record: an immutable carrier with value-based equals/hashCode,
 * exactly what an audit entry should be — write-once and never mutated.
 *
 * For a deposit or withdrawal the affected account is the source and there is no
 * destination (destinationAccountId is null). A transfer is recorded as a single entry
 * whose source is the debited account and whose destination is the credited account.
 *
 * @param id                   globally unique id for this entry
 * @param type                 the kind of operation
 * @param sourceAccountId      the account the money moved from (or the account acted on
 *                             for a deposit/withdrawal)
 * @param destinationAccountId the account the money moved to for a transfer, otherwise null
 * @param amount               the (positive) amount that moved
 * @param timestamp            when the operation was recorded
 */
public record Transaction(
        UUID id,
        TransactionType type,
        long sourceAccountId,
        Long destinationAccountId,
        Money amount,
        Instant timestamp) {

    public static Transaction deposit(long accountId, Money amount) {
        return new Transaction(UUID.randomUUID(), TransactionType.DEPOSIT,
                accountId, null, amount, Instant.now());
    }

    public static Transaction withdrawal(long accountId, Money amount) {
        return new Transaction(UUID.randomUUID(), TransactionType.WITHDRAWAL,
                accountId, null, amount, Instant.now());
    }

    public static Transaction transfer(long fromAccountId, long toAccountId, Money amount) {
        return new Transaction(UUID.randomUUID(), TransactionType.TRANSFER,
                fromAccountId, toAccountId, amount, Instant.now());
    }

    public boolean involves(long accountId) {
        return sourceAccountId == accountId
                || (destinationAccountId != null && destinationAccountId == accountId);
    }
}
