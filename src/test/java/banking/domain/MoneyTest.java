package banking.domain;

import banking.exception.InvalidAmountException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MoneyTest {

    @Test
    @DisplayName("normalizes to scale 2")
    void normalizesScale() {
        assertThat(Money.from("10").toBigDecimal()).isEqualTo(new BigDecimal("10.00"));
        assertThat(Money.fromWholeUnits(5).toBigDecimal()).isEqualTo(new BigDecimal("5.00"));
    }

    @Test
    @DisplayName("uses HALF_EVEN (banker's) rounding")
    void usesHalfEvenRounding() {
        // 2.345 -> 2.34 (round to even), 2.355 -> 2.36 (round to even)
        assertThat(Money.from("2.345")).isEqualTo(Money.from("2.34"));
        assertThat(Money.from("2.355")).isEqualTo(Money.from("2.36"));
    }

    @Test
    @DisplayName("add and subtract are exact and return new instances")
    void addAndSubtractAreExact() {
        Money a = Money.from("0.10");
        Money b = Money.from("0.20");

        // The classic double trap: 0.1 + 0.2 != 0.3 in floating point. BigDecimal is exact.
        assertThat(a.add(b)).isEqualTo(Money.from("0.30"));
        assertThat(Money.from("0.30").subtract(b)).isEqualTo(a);
    }

    @Test
    @DisplayName("equality is value-based and scale-insensitive")
    void valueEquality() {
        assertThat(Money.from("100")).isEqualTo(Money.from("100.00"));
        assertThat(Money.from("100").hashCode()).isEqualTo(Money.from("100.00").hashCode());
    }

    @Test
    @DisplayName("sign predicates behave correctly")
    void signPredicates() {
        assertThat(Money.from("1.00").isPositive()).isTrue();
        assertThat(Money.ZERO.isZero()).isTrue();
        assertThat(Money.from("-1.00").isNegative()).isTrue();
        assertThat(Money.from("2.00").isGreaterThan(Money.from("1.99"))).isTrue();
    }

    @Test
    @DisplayName("rejects null amounts")
    void rejectsNull() {
        // Cast needed because from(null) is ambiguous between the String and BigDecimal overloads.
        assertThatThrownBy(() -> Money.from((BigDecimal) null))
                .isInstanceOf(InvalidAmountException.class);
    }
}
