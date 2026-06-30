package banking.domain;

/** The kind of money-movement operation recorded in the audit trail. */
public enum TransactionType {
    DEPOSIT,
    WITHDRAWAL,
    TRANSFER
}
