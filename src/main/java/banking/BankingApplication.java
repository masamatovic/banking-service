package banking;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Spring Boot entry point — bootstraps the application context and wires the
 * service/repository beans via dependency injection.
 *
 * There is intentionally no web server and no REST controllers: this is a service
 * module, not a deployable API. The BankingService bean is meant to be consumed
 * in-process (or exercised by the test suite).
 */
@SpringBootApplication
public class BankingApplication {

    public static void main(String[] args) {
        SpringApplication.run(BankingApplication.class, args);
    }
}
