package investment.applications.controller;

import investment.applications.Applications;
import investment.applications.Applications.Actor;
import investment.applications.Applications.Currency;
import investment.applications.Applications.DecisionFailure;
import investment.applications.Applications.DecisionForbidden;
import investment.applications.Applications.InvalidInput;
import investment.applications.Applications.Outcome;
import investment.applications.Applications.RecordedDecision;
import investment.applications.Applications.Role;
import investment.applications.Applications.Status;
import investment.applications.Applications.Submission;
import investment.applications.Applications.SubmissionForbidden;
import investment.applications.Applications.Vote;
import investment.applications.controller.dto.ApplicationDetailsResponse;
import investment.applications.controller.dto.ApplicationError;
import investment.applications.controller.dto.ApplicationResponse;
import investment.applications.controller.dto.ApplicationsPageResponse;
import investment.applications.controller.dto.DecisionRequest;
import investment.applications.controller.dto.DecisionResponse;
import investment.applications.controller.dto.SubmissionRequest;
import investment.security.DemoAccountPrincipal;
import java.net.URI;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import tools.jackson.core.JacksonException;

@RestController
@RequestMapping(path = ApplicationController.PATH, produces = MediaType.APPLICATION_JSON_VALUE)
@RequiredArgsConstructor
class ApplicationController {
    static final String PATH = "/api/v1/applications";
    private static final String INVALID_APPLICATION_ID = "Must be a valid application ID";
    private static final ApplicationError NOT_FOUND =
            new ApplicationError("APPLICATION_NOT_FOUND", "Application not found");

    private final Applications applications;

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<ApplicationResponse> submit(@AuthenticationPrincipal DemoAccountPrincipal principal,
                                               @RequestBody SubmissionRequest request) {
        var submission = new Submission(request.title(), request.description(), request.amount(),
                parseCurrency(request.currency()), parseId(request.categoryId()), parseId(request.costCenterId()));
        var response = ApplicationResponse.from(applications.submit(actor(principal), submission));
        return ResponseEntity.created(URI.create(PATH + "/" + response.id())).body(response);
    }

    @PostMapping(path = "/{id}/decisions", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> recordDecision(@AuthenticationPrincipal DemoAccountPrincipal principal,
                                     @PathVariable ApplicationId id, @RequestBody DecisionRequest request) {
        if (request.comment() != null && !request.comment().isNull() && !request.comment().isString()) {
            throw new InvalidInput(Map.of("comment", "Must be a string or null"));
        }
        String comment = request.comment() == null || request.comment().isNull() ? null : request.comment().asString();
        Outcome outcome = switch (request.outcome()) {
            case "APPROVE" -> Outcome.APPROVE;
            case "REJECT" -> Outcome.REJECT;
            case null, default -> null;
        };
        var result = applications.recordDecision(actor(principal), id.value(), new Vote(outcome, comment));
        return switch (result) {
            case RecordedDecision recorded ->
                    ResponseEntity.status(recorded.replay() ? HttpStatus.OK : HttpStatus.CREATED)
                            .body(DecisionResponse.from(recorded));
            case DecisionFailure failure -> switch (failure) {
                case APPLICATION_NOT_FOUND -> ResponseEntity.status(HttpStatus.NOT_FOUND).body(NOT_FOUND);
                case DECISION_ALREADY_RECORDED -> conflict(failure, "A different decision has already been recorded");
                case APPLICATION_ALREADY_FINAL -> conflict(failure, "The application is already final");
            };
        };
    }

    @GetMapping
    ApplicationsPageResponse list(@AuthenticationPrincipal DemoAccountPrincipal principal,
                                  @RequestParam(required = false) Status status,
                                  @RequestParam(defaultValue = "0") int page,
                                  @RequestParam(defaultValue = "20") int size) {
        return ApplicationsPageResponse.from(applications.list(actor(principal), status, page, size));
    }

    @GetMapping("/{id}")
    ResponseEntity<?> find(@AuthenticationPrincipal DemoAccountPrincipal principal, @PathVariable ApplicationId id) {
        return applications.find(actor(principal), id.value())
                .<ResponseEntity<?>>map(details -> ResponseEntity.ok(ApplicationDetailsResponse.from(details)))
                .orElseGet(() -> ResponseEntity.status(HttpStatus.NOT_FOUND).body(NOT_FOUND));
    }

    @ExceptionHandler(InvalidInput.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    ApplicationError.Validation invalidInput(InvalidInput error) {
        return new ApplicationError.Validation(error.fields());
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    ApplicationError.Validation invalidArgument(MethodArgumentTypeMismatchException error) {
        String message = error.getRequiredType() == ApplicationId.class ? INVALID_APPLICATION_ID : "Invalid value";
        return new ApplicationError.Validation(Map.of(error.getName(), message));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    ApplicationError.Validation invalidBody(HttpMessageNotReadableException error) {
        if (error.getCause() instanceof JacksonException jsonError && !jsonError.getPath().isEmpty()) {
            String field = jsonError.getPath().getFirst().getPropertyName();
            if (field != null) {
                return new ApplicationError.Validation(Map.of(field, "Invalid value"));
            }
        }
        return new ApplicationError.Validation(Map.of("body", "Must be a valid JSON request"));
    }

    @ExceptionHandler({SubmissionForbidden.class, DecisionForbidden.class})
    @ResponseStatus(HttpStatus.FORBIDDEN)
    Map<String, String> forbidden() {
        return Map.of("code", "FORBIDDEN");
    }

    private static ResponseEntity<ApplicationError> conflict(DecisionFailure failure, String message) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(new ApplicationError(failure.name(), message));
    }

    private static Actor actor(DemoAccountPrincipal principal) {
        Role role = switch (principal.role()) {
            case REQUESTER -> Role.REQUESTER;
            case APPROVER -> Role.APPROVER;
        };
        return new Actor(principal.accountId(), role);
    }

    private static Currency parseCurrency(String value) {
        if ("EUR".equals(value)) {
            return Currency.EUR;
        }
        if ("USD".equals(value)) {
            return Currency.USD;
        }
        return null;
    }

    record ApplicationId(UUID value) {
        public static ApplicationId valueOf(String raw) {
            var id = parseId(raw);
            if (id == null) {
                throw new IllegalArgumentException(INVALID_APPLICATION_ID);
            }
            return new ApplicationId(id);
        }
    }

    private static UUID parseId(String value) {
        if (value == null || value.length() != 36) {
            return null;
        }
        try {
            UUID id = UUID.fromString(value);
            return id.toString().equalsIgnoreCase(value) ? id : null;
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }
}
