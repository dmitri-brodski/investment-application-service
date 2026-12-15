package investment.security;

import java.io.Serial;
import java.util.UUID;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.userdetails.User;

public final class DemoAccountPrincipal extends User {
    @Serial
    private static final long serialVersionUID = 1L;

    private final UUID accountId;
    private final Role role;

    DemoAccountPrincipal(UUID accountId, String username, String passwordHash, Role role) {
        super(username, passwordHash, AuthorityUtils.createAuthorityList("ROLE_" + role.name()));
        this.accountId = accountId;
        this.role = role;
    }

    public UUID accountId() {
        return accountId;
    }

    public Role role() {
        return role;
    }

    public enum Role {
        REQUESTER,
        APPROVER
    }
}
