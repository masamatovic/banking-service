package banking.exception;

/** Thrown when a transfer is attempted with the same source and destination account. */
public class SameAccountTransferException extends BankingException {

    public SameAccountTransferException(long accountId) {
        super("Source and destination accounts must differ (both were " + accountId + ")");
    }
}
