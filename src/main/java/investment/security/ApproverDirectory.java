package investment.security;

import java.util.Set;
import java.util.UUID;

public interface ApproverDirectory {
    Set<UUID> enabledApproverIds();
}
