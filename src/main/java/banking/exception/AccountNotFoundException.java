package banking.exception;

/** Thrown when an operation references an account id that does not exist. */
public class AccountNotFoundException extends BankingException {

    public AccountNotFoundException(long accountId) {
        super("Account not found: " + accountId);
    }
}
