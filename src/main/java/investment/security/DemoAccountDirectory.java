package investment.security;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;

public final class DemoAccountDirectory implements UserDetailsService, ApproverDirectory {
    private static final Pattern BCRYPT_HASH =
            Pattern.compile("\\{bcrypt}\\$2[aby]\\$(0[4-9]|[12][0-9]|3[01])\\$[./A-Za-z0-9]{53}");

    private final Map<String, DemoAccountProperties.Account> accounts;

    DemoAccountDirectory(DemoAccountProperties properties) {
        if (properties.accounts() == null || properties.accounts().isEmpty()) {
            throw new IllegalArgumentException("Configure at least one demo account");
        }

        var accountsByUsername = new HashMap<String, DemoAccountProperties.Account>();
        var accountIds = new HashSet<UUID>();
        for (var account : properties.accounts()) {
            if (account.username() == null || account.username().isBlank() || account.username().contains(":")) {
                throw new IllegalArgumentException("Each demo account requires a valid HTTP Basic username");
            }
            if (account.id() == null || !accountIds.add(account.id())) {
                throw new IllegalArgumentException("Each demo account requires a unique ID");
            }
            if (account.roles() == null || account.roles().size() != 1 || account.roles().getFirst() == null) {
                throw new IllegalArgumentException("Each demo account requires exactly one role");
            }
            if (account.passwordHash() == null || !BCRYPT_HASH.matcher(account.passwordHash()).matches()) {
                throw new IllegalArgumentException("Each demo account requires a {bcrypt} password hash");
            }
            if (accountsByUsername.putIfAbsent(account.username(), account) != null) {
                throw new IllegalArgumentException("Each demo account requires a unique username");
            }
        }
        accounts = Map.copyOf(accountsByUsername);
    }

    @Override
    public DemoAccountPrincipal loadUserByUsername(String username) {
        var account = accounts.get(username);
        if (account == null) {
            throw new UsernameNotFoundException("Demo account not found");
        }
        return new DemoAccountPrincipal(account.id(), account.username(), account.passwordHash(), account.roles().getFirst());
    }

    @Override
    public Set<UUID> enabledApproverIds() {
        return accounts.values().stream()
                .filter(account -> account.roles().getFirst() == DemoAccountPrincipal.Role.APPROVER)
                .map(DemoAccountProperties.Account::id)
                .collect(Collectors.toUnmodifiableSet());
    }
}
