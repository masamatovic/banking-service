package banking;

import banking.service.BankingService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifies that the Spring context boots and that dependency injection wires the
 * BankingService (with its repositories and LockManager) together as expected.
 */
@SpringBootTest
class BankingApplicationTests {

    @Autowired
    private BankingService bankingService;

    @Test
    void contextLoadsAndServiceIsWired() {
        assertThat(bankingService).isNotNull();
    }
}
