package banking.domain;

import banking.exception.InvalidAmountException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;

/**
 * Immutable value object representing an amount of money.
 *
 * Why BigDecimal and never double/float: binary floating point cannot
 * represent most decimal fractions exactly (e.g. 0.1 + 0.2 != 0.3), which for a
 * bank produces cumulative rounding errors and lost/created cents. BigDecimal
 * stores decimal digits exactly, so cent arithmetic is exact.
 *
 * Canonical form: every Money is normalized to scale 2 using HALF_EVEN
 * ("banker's rounding"), which rounds a tie to the nearest even digit and avoids
 * the systematic upward bias of HALF_UP when many values are rounded and summed.
 *
 * Being immutable, instances are inherently thread-safe and can be shared freely.
 */
public final class Money implements Comparable<Money> {

    public static final int SCALE = 2;
    public static final RoundingMode ROUNDING = RoundingMode.HALF_EVEN;
    public static final Money ZERO = new Money(BigDecimal.ZERO);

    private final BigDecimal amount;

    private Money(BigDecimal rawAmount) {
        // Normalize to the canonical scale/rounding so equality and arithmetic are predictable.
        this.amount = rawAmount.setScale(SCALE, ROUNDING);
    }

    /** @throws InvalidAmountException if amount is null */
    public static Money from(BigDecimal amount) {
        if (amount == null) {
            throw new InvalidAmountException("Amount must not be null");
        }
        return new Money(amount);
    }

    /** Convenience factory from a decimal string, e.g. Money.from("100.00"). */
    public static Money from(String amount) {
        if (amount == null) {
            throw new InvalidAmountException("Amount must not be null");
        }
        try {
            return new Money(new BigDecimal(amount));
        } catch (NumberFormatException e) {
            throw new InvalidAmountException("Amount is not a valid number: " + amount);
        }
    }

    /** Convenience factory from a whole-number amount of currency units. */
    public static Money fromWholeUnits(long amount) {
        return new Money(BigDecimal.valueOf(amount));
    }

    public Money add(Money other) {
        return new Money(this.amount.add(other.amount));
    }

    public Money subtract(Money other) {
        return new Money(this.amount.subtract(other.amount));
    }

    public boolean isPositive() {
        return amount.compareTo(BigDecimal.ZERO) > 0;
    }

    public boolean isZero() {
        return amount.compareTo(BigDecimal.ZERO) == 0;
    }

    public boolean isNegative() {
        return amount.compareTo(BigDecimal.ZERO) < 0;
    }

    public boolean isGreaterThan(Money other) {
        return this.amount.compareTo(other.amount) > 0;
    }

    public BigDecimal toBigDecimal() {
        return amount; // BigDecimal is itself immutable, so this is safe to expose.
    }

    /**
     * Value equality via BigDecimal.compareTo on the normalized scale, so
     * 100 and 100.00 compare equal. Note compareTo (not BigDecimal.equals,
     * which would treat 100 and 100.00 as different).
     */
    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof Money other)) return false;
        return amount.compareTo(other.amount) == 0;
    }

    @Override
    public int hashCode() {
        // Strip trailing zeros so equal values (100 vs 100.00) hash identically.
        return Objects.hash(amount.stripTrailingZeros());
    }

    @Override
    public int compareTo(Money other) {
        return this.amount.compareTo(other.amount);
    }

    @Override
    public String toString() {
        return amount.toPlainString();
    }
}
