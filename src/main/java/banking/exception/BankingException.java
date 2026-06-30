package banking.exception;

/**
 * Base type for all domain-specific banking errors.
 *
 * Unchecked (RuntimeException) on purpose: these are business-rule violations
 * (insufficient funds, bad input, ...) meant to be handled deliberately at a
 * boundary, not declared on every method signature.
 */
public abstract class BankingException extends RuntimeException {

    protected BankingException(String message) {
        super(message);
    }
}
