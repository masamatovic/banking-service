package banking.exception;

import java.math.BigDecimal;

/** Thrown when a withdrawal or transfer would push an account balance below zero. */
public class InsufficientFundsException extends BankingException {

    public InsufficientFundsException(long accountId, BigDecimal balance, BigDecimal requested) {
        super("Insufficient funds in account " + accountId
                + ": balance=" + balance.toPlainString()
                + ", requested=" + requested.toPlainString());
    }
}
