package investment.security.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import investment.security.DemoAccountPrincipal;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class CurrentAccountController {
    @Operation(summary = "Gets the authenticated account's assigned role")
    @GetMapping(path = "/api/v1/me", produces = MediaType.APPLICATION_JSON_VALUE)
    CurrentAccountResponse account(@Parameter(hidden = true) @AuthenticationPrincipal DemoAccountPrincipal principal) {
        return new CurrentAccountResponse(principal.role());
    }

    record CurrentAccountResponse(DemoAccountPrincipal.Role role) {}
}
