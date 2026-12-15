package investment.security;

import java.util.List;
import java.util.UUID;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("investment.security")
record DemoAccountProperties(List<Account> accounts) {
    record Account(UUID id, String username, String passwordHash, List<DemoAccountPrincipal.Role> roles) {}
}
