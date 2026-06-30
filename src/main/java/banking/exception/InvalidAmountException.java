package banking.exception;

/**
 * Thrown when a monetary amount is invalid for an operation:
 * null, zero, or negative where a strictly positive amount is required.
 */
public class InvalidAmountException extends BankingException {

    public InvalidAmountException(String message) {
        super(message);
    }
}
