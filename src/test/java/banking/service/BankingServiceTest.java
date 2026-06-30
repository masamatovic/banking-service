package banking.service;

import banking.domain.Money;
import banking.domain.Transaction;
import banking.domain.TransactionType;
import banking.exception.AccountNotFoundException;
import banking.exception.InsufficientFundsException;
import banking.exception.InvalidAmountException;
import banking.exception.SameAccountTransferException;
import banking.repository.InMemoryAccountRepository;
import banking.repository.InMemoryTransactionLog;
import banking.repository.TransactionLog;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Unit tests for BankingService.
 *
 * These instantiate the service directly with the in-memory implementations (no
 * Spring context needed) to keep the unit tests fast and focused on behaviour.
 */
class BankingServiceTest {

    private BankingService bank;
    private TransactionLog transactionLog;

    @BeforeEach
    void setUp() {
        // Keep a reference to the log so tests can assert on the audit trail.
        transactionLog = new InMemoryTransactionLog();
        bank = new BankingService(new InMemoryAccountRepository(), transactionLog, new LockManager());
    }

    @Nested
    @DisplayName("Account creation")
    class AccountCreation {

        @Test
        @DisplayName("creates an account with the given initial deposit")
        void createsAccountWithInitialDeposit() {
            long id = bank.openAccount(Money.from("100.00"));

            assertThat(bank.getBalance(id)).isEqualTo(Money.from("100.00"));
        }

        @Test
        @DisplayName("allows a zero opening balance")
        void allowsZeroOpeningBalance() {
            long id = bank.openAccount(Money.ZERO);

            assertThat(bank.getBalance(id)).isEqualTo(Money.ZERO);
        }

        @Test
        @DisplayName("no-arg openAccount() defaults to a zero balance")
        void noArgOpenAccountDefaultsToZero() {
            long id = bank.openAccount();

            assertThat(bank.getBalance(id)).isEqualTo(Money.ZERO);
        }

        @Test
        @DisplayName("rejects a negative initial deposit")
        void rejectsNegativeInitialDeposit() {
            assertThatThrownBy(() -> bank.openAccount(Money.from("-1.00")))
                    .isInstanceOf(InvalidAmountException.class);
        }

        @Test
        @DisplayName("rejects a null initial deposit")
        void rejectsNullInitialDeposit() {
            assertThatThrownBy(() -> bank.openAccount(null))
                    .isInstanceOf(InvalidAmountException.class);
        }

        @Test
        @DisplayName("hands out distinct ids for distinct accounts")
        void handsOutDistinctIds() {
            long a = bank.openAccount(Money.from("10.00"));
            long b = bank.openAccount(Money.from("20.00"));

            assertThat(a).isNotEqualTo(b);
        }
    }

    @Nested
    @DisplayName("Deposit")
    class Deposit {

        @Test
        @DisplayName("increases the balance")
        void increasesBalance() {
            long id = bank.openAccount(Money.from("100.00"));

            Money balance = bank.deposit(id, Money.from("50.50"));

            assertThat(balance).isEqualTo(Money.from("150.50"));
            assertThat(bank.getBalance(id)).isEqualTo(Money.from("150.50"));
        }

        @Test
        @DisplayName("rejects zero and negative amounts")
        void rejectsNonPositiveAmounts() {
            long id = bank.openAccount(Money.from("100.00"));

            assertThatThrownBy(() -> bank.deposit(id, Money.ZERO))
                    .isInstanceOf(InvalidAmountException.class);
            assertThatThrownBy(() -> bank.deposit(id, Money.from("-5.00")))
                    .isInstanceOf(InvalidAmountException.class);
        }

        @Test
        @DisplayName("rejects deposits to an unknown account")
        void rejectsUnknownAccount() {
            assertThatThrownBy(() -> bank.deposit(999L, Money.from("10.00")))
                    .isInstanceOf(AccountNotFoundException.class);
        }
    }

    @Nested
    @DisplayName("Withdrawal")
    class Withdrawal {

        @Test
        @DisplayName("decreases the balance")
        void decreasesBalance() {
            long id = bank.openAccount(Money.from("100.00"));

            Money balance = bank.withdraw(id, Money.from("30.00"));

            assertThat(balance).isEqualTo(Money.from("70.00"));
            assertThat(bank.getBalance(id)).isEqualTo(Money.from("70.00"));
        }

        @Test
        @DisplayName("allows withdrawing the entire balance")
        void allowsWithdrawingExactBalance() {
            long id = bank.openAccount(Money.from("100.00"));

            assertThat(bank.withdraw(id, Money.from("100.00"))).isEqualTo(Money.ZERO);
        }

        @Test
        @DisplayName("rejects an overdraft and leaves the balance unchanged")
        void rejectsOverdraft() {
            long id = bank.openAccount(Money.from("100.00"));

            assertThatThrownBy(() -> bank.withdraw(id, Money.from("100.01")))
                    .isInstanceOf(InsufficientFundsException.class);

            // Balance must be untouched after a rejected withdrawal.
            assertThat(bank.getBalance(id)).isEqualTo(Money.from("100.00"));
        }

        @Test
        @DisplayName("rejects zero and negative amounts")
        void rejectsNonPositiveAmounts() {
            long id = bank.openAccount(Money.from("100.00"));

            assertThatThrownBy(() -> bank.withdraw(id, Money.ZERO))
                    .isInstanceOf(InvalidAmountException.class);
            assertThatThrownBy(() -> bank.withdraw(id, Money.from("-1.00")))
                    .isInstanceOf(InvalidAmountException.class);
        }
    }

    @Nested
    @DisplayName("Transfer")
    class Transfer {

        @Test
        @DisplayName("moves funds from source to destination")
        void movesFunds() {
            long from = bank.openAccount(Money.from("100.00"));
            long to = bank.openAccount(Money.from("20.00"));

            bank.transfer(from, to, Money.from("30.00"));

            assertThat(bank.getBalance(from)).isEqualTo(Money.from("70.00"));
            assertThat(bank.getBalance(to)).isEqualTo(Money.from("50.00"));
        }

        @Test
        @DisplayName("is atomic: a failed (insufficient funds) transfer moves nothing")
        void atomicOnInsufficientFunds() {
            long from = bank.openAccount(Money.from("40.00"));
            long to = bank.openAccount(Money.from("10.00"));

            assertThatThrownBy(() -> bank.transfer(from, to, Money.from("50.00")))
                    .isInstanceOf(InsufficientFundsException.class);

            // Neither side changed — all-or-nothing.
            assertThat(bank.getBalance(from)).isEqualTo(Money.from("40.00"));
            assertThat(bank.getBalance(to)).isEqualTo(Money.from("10.00"));
        }

        @Test
        @DisplayName("conserves total money across the two accounts")
        void conservesTotalMoney() {
            long from = bank.openAccount(Money.from("100.00"));
            long to = bank.openAccount(Money.from("0.00"));

            bank.transfer(from, to, Money.from("33.33"));

            Money total = bank.getBalance(from).add(bank.getBalance(to));
            assertThat(total).isEqualTo(Money.from("100.00"));
        }

        @Test
        @DisplayName("rejects a transfer to the same account")
        void rejectsSameAccount() {
            long id = bank.openAccount(Money.from("100.00"));

            assertThatThrownBy(() -> bank.transfer(id, id, Money.from("10.00")))
                    .isInstanceOf(SameAccountTransferException.class);
        }

        @Test
        @DisplayName("rejects a transfer involving an unknown account")
        void rejectsUnknownAccount() {
            long id = bank.openAccount(Money.from("100.00"));

            assertThatThrownBy(() -> bank.transfer(id, 999L, Money.from("10.00")))
                    .isInstanceOf(AccountNotFoundException.class);
            assertThatThrownBy(() -> bank.transfer(999L, id, Money.from("10.00")))
                    .isInstanceOf(AccountNotFoundException.class);
        }

        @Test
        @DisplayName("rejects zero and negative amounts")
        void rejectsNonPositiveAmounts() {
            long from = bank.openAccount(Money.from("100.00"));
            long to = bank.openAccount(Money.from("100.00"));

            assertThatThrownBy(() -> bank.transfer(from, to, Money.ZERO))
                    .isInstanceOf(InvalidAmountException.class);
            assertThatThrownBy(() -> bank.transfer(from, to, Money.from("-1.00")))
                    .isInstanceOf(InvalidAmountException.class);
        }
    }

    @Nested
    @DisplayName("Balance inquiry")
    class BalanceInquiry {

        @Test
        @DisplayName("rejects an unknown account")
        void rejectsUnknownAccount() {
            assertThatThrownBy(() -> bank.getBalance(999L))
                    .isInstanceOf(AccountNotFoundException.class);
        }
    }

    @Nested
    @DisplayName("Audit log")
    class AuditLog {

        @Test
        @DisplayName("opening with an initial deposit is logged as a DEPOSIT")
        void fundedOpeningIsLoggedAsDeposit() {
            long id = bank.openAccount(Money.from("100.00"));

            List<Transaction> history = bank.getTransactionHistory();
            assertThat(history).hasSize(1);
            Transaction tx = history.get(0);
            assertThat(tx.type()).isEqualTo(TransactionType.DEPOSIT);
            assertThat(tx.sourceAccountId()).isEqualTo(id);
            assertThat(tx.destinationAccountId()).isNull();
            assertThat(tx.amount()).isEqualTo(Money.from("100.00"));
        }

        @Test
        @DisplayName("opening with a zero balance is not logged")
        void zeroOpeningIsNotLogged() {
            bank.openAccount();            // no-arg, defaults to zero
            bank.openAccount(Money.ZERO);  // explicit zero

            assertThat(bank.getTransactionHistory()).isEmpty();
        }

        @Test
        @DisplayName("a deposit records a single DEPOSIT entry with no destination")
        void depositIsLogged() {
            long id = bank.openAccount(); // empty account, nothing logged yet

            bank.deposit(id, Money.from("25.00"));

            List<Transaction> history = bank.getTransactionHistory();
            assertThat(history).hasSize(1);
            Transaction tx = history.get(0);
            assertThat(tx.type()).isEqualTo(TransactionType.DEPOSIT);
            assertThat(tx.sourceAccountId()).isEqualTo(id);
            assertThat(tx.destinationAccountId()).isNull();
            assertThat(tx.amount()).isEqualTo(Money.from("25.00"));
            assertThat(tx.id()).isNotNull();
            assertThat(tx.timestamp()).isNotNull();
        }

        @Test
        @DisplayName("a withdrawal records a single WITHDRAWAL entry with no destination")
        void withdrawalIsLogged() {
            long id = bank.openAccount();
            bank.deposit(id, Money.from("100.00")); // entry 0: DEPOSIT

            bank.withdraw(id, Money.from("40.00")); // entry 1: WITHDRAWAL

            List<Transaction> history = bank.getTransactionHistory();
            assertThat(history).hasSize(2);
            Transaction tx = history.get(1);
            assertThat(tx.type()).isEqualTo(TransactionType.WITHDRAWAL);
            assertThat(tx.sourceAccountId()).isEqualTo(id);
            assertThat(tx.destinationAccountId()).isNull();
            assertThat(tx.amount()).isEqualTo(Money.from("40.00"));
        }

        @Test
        @DisplayName("a transfer records a single TRANSFER entry from source to destination")
        void transferIsLoggedAsSingleEntry() {
            long from = bank.openAccount();
            long to = bank.openAccount();
            bank.deposit(from, Money.from("100.00")); // entry 0: DEPOSIT

            bank.transfer(from, to, Money.from("30.00")); // entry 1: one TRANSFER

            List<Transaction> history = bank.getTransactionHistory();
            assertThat(history).hasSize(2);
            // Exactly ONE transfer entry, not two (no separate out/in legs).
            assertThat(history).filteredOn(tx -> tx.type() == TransactionType.TRANSFER).hasSize(1);
            Transaction tx = history.get(1);
            assertThat(tx.type()).isEqualTo(TransactionType.TRANSFER);
            assertThat(tx.sourceAccountId()).isEqualTo(from);
            assertThat(tx.destinationAccountId()).isEqualTo(to);
            assertThat(tx.amount()).isEqualTo(Money.from("30.00"));
        }

        @Test
        @DisplayName("a rejected overdraft is not logged")
        void failedWithdrawalIsNotLogged() {
            long id = bank.openAccount(); // empty account

            assertThatThrownBy(() -> bank.withdraw(id, Money.from("999.00")))
                    .isInstanceOf(InsufficientFundsException.class);

            assertThat(bank.getTransactionHistory()).isEmpty();
        }

        @Test
        @DisplayName("a failed (insufficient funds) transfer is not logged")
        void failedTransferIsNotLogged() {
            long from = bank.openAccount(); // empty source
            long to = bank.openAccount();

            assertThatThrownBy(() -> bank.transfer(from, to, Money.from("999.00")))
                    .isInstanceOf(InsufficientFundsException.class);

            assertThat(bank.getTransactionHistory()).isEmpty();
        }

        @Test
        @DisplayName("history for an account includes entries where it is source or destination")
        void historyForAccountCoversBothSides() {
            long a = bank.openAccount();
            long b = bank.openAccount();
            long c = bank.openAccount();

            bank.deposit(a, Money.from("100.00")); // a as source
            bank.deposit(c, Money.from("100.00")); // funds c; does not involve a
            bank.transfer(a, b, Money.from("5.00")); // a source, b destination
            bank.transfer(c, a, Money.from("7.00")); // a destination
            bank.deposit(b, Money.from("3.00")); // does not involve a

            List<Transaction> aHistory = bank.getTransactionHistory(a);
            assertThat(aHistory).hasSize(3); // deposit-a + both transfers
            assertThat(aHistory).allMatch(tx -> tx.involves(a));
        }

        @Test
        @DisplayName("querying history for an unknown account is rejected")
        void historyForUnknownAccountRejected() {
            assertThatThrownBy(() -> bank.getTransactionHistory(999L))
                    .isInstanceOf(AccountNotFoundException.class);
        }

        @Test
        @DisplayName("returned history is an unmodifiable defensive copy")
        void historyIsUnmodifiable() {
            long id = bank.openAccount();
            bank.deposit(id, Money.from("10.00"));

            List<Transaction> history = bank.getTransactionHistory();
            assertThatThrownBy(() -> history.add(Transaction.deposit(id, Money.from("1.00"))))
                    .isInstanceOf(UnsupportedOperationException.class);
        }
    }
}
