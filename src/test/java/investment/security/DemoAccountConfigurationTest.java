package investment.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.security.crypto.password.PasswordEncoder;

class DemoAccountConfigurationTest {
    private static final String REQUESTER_ID = "440f357d-15f4-4c68-a204-272433a1d0f8";
    private static final String APPROVER_ID = "96adb7dd-6216-425d-aa04-252ca3335a70";
    private static final String PASSWORD_HASH = "{bcrypt}$2y$10$21Z3f1mODxwOU.sDfL20muNQr8xRv2tRdIyBySkm5yud1mzyORHny";

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(DemoAccountConfiguration.class)
            .withPropertyValues(
                    "investment.security.accounts[0].id=" + REQUESTER_ID,
                    "investment.security.accounts[0].username=test-requester",
                    "investment.security.accounts[0].password-hash=" + PASSWORD_HASH);

    @Test
    void startsWithOneRolePerAccountAndProvidesStableIdentity() {
        contextRunner.withPropertyValues(
                        "investment.security.accounts[0].roles[0]=REQUESTER",
                        "investment.security.accounts[1].id=" + APPROVER_ID,
                        "investment.security.accounts[1].username=test-approver",
                        "investment.security.accounts[1].password-hash=" + PASSWORD_HASH,
                        "investment.security.accounts[1].roles[0]=APPROVER")
                .run(context -> {
                    var accounts = context.getBean(DemoAccountDirectory.class);
                    var requester = accounts.loadUserByUsername("test-requester");
                    assertThat(requester.accountId()).isEqualTo(UUID.fromString(REQUESTER_ID));
                    assertThat(requester.role()).isEqualTo(DemoAccountPrincipal.Role.REQUESTER);
                    assertThat(context.getBean(PasswordEncoder.class).matches("requester-demo", requester.getPassword()))
                            .isTrue();
                    requester.eraseCredentials();
                    assertThat(accounts.loadUserByUsername("test-requester").getPassword()).isEqualTo(PASSWORD_HASH);
                    assertThat(accounts.enabledApproverIds()).containsExactly(UUID.fromString(APPROVER_ID));
                });
    }

    @Test
    void rejectsAccountsWithoutARoleAtStartup() {
        contextRunner.run(context -> assertThat(context.getStartupFailure())
                .hasRootCauseInstanceOf(IllegalArgumentException.class)
                .hasRootCauseMessage("Each demo account requires exactly one role"));
    }

    @Test
    void rejectsAccountsWithBothRolesAtStartup() {
        contextRunner.withPropertyValues(
                        "investment.security.accounts[0].roles[0]=REQUESTER",
                        "investment.security.accounts[0].roles[1]=APPROVER")
                .run(context -> assertThat(context.getStartupFailure())
                        .hasRootCauseInstanceOf(IllegalArgumentException.class)
                        .hasRootCauseMessage("Each demo account requires exactly one role"));
    }

    @Test
    void rejectsPlaintextPasswordsAtStartup() {
        contextRunner.withPropertyValues(
                        "investment.security.accounts[0].roles[0]=REQUESTER",
                        "investment.security.accounts[0].password-hash=requester-demo")
                .run(context -> assertThat(context.getStartupFailure())
                        .hasRootCauseInstanceOf(IllegalArgumentException.class)
                        .hasRootCauseMessage("Each demo account requires a {bcrypt} password hash"));
    }

    @Test
    void rejectsSharedAccountIdsAtStartup() {
        contextRunner.withPropertyValues(
                        "investment.security.accounts[0].roles[0]=REQUESTER",
                        "investment.security.accounts[1].id=" + REQUESTER_ID,
                        "investment.security.accounts[1].username=test-approver",
                        "investment.security.accounts[1].password-hash=" + PASSWORD_HASH,
                        "investment.security.accounts[1].roles[0]=APPROVER")
                .run(context -> assertThat(context.getStartupFailure())
                        .hasRootCauseInstanceOf(IllegalArgumentException.class)
                        .hasRootCauseMessage("Each demo account requires a unique ID"));
    }
}
