package investment.security.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import investment.security.controller.dto.CsrfResponse;
import org.springframework.http.MediaType;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class CsrfController {
    @Operation(summary = "Gets a CSRF token for writes",
            description = "Both roles. Send the masked response token in the named header and retain the XSRF-TOKEN cookie.")
    @GetMapping(path = "/api/v1/csrf", produces = MediaType.APPLICATION_JSON_VALUE)
    CsrfResponse token(@Parameter(hidden = true) CsrfToken csrfToken) {
        return new CsrfResponse(csrfToken.getToken(), csrfToken.getHeaderName());
    }
}
