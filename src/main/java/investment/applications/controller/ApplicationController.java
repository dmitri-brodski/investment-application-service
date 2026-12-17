package investment.applications.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import investment.api.ApplicationExamples;
import investment.applications.Applications;
import investment.applications.Applications.AccessForbidden;
import investment.applications.Applications.Actor;
import investment.applications.Applications.Currency;
import investment.applications.Applications.DecisionFailure;
import investment.applications.Applications.InvalidInput;
import investment.applications.Applications.Outcome;
import investment.applications.Applications.Query;
import investment.applications.Applications.RecordedDecision;
import investment.applications.Applications.ReviewState;
import investment.applications.Applications.Role;
import investment.applications.Applications.Sort;
import investment.applications.Applications.Status;
import investment.applications.Applications.Submission;
import investment.applications.Applications.Vote;
import investment.applications.controller.dto.ApplicantDetailsResponse;
import investment.applications.controller.dto.ApplicationError;
import investment.applications.controller.dto.ApplicationsPageResponse.ApplicantPageResponse;
import investment.applications.controller.dto.ApplicationsPageResponse.ReviewerPageResponse;
import investment.applications.controller.dto.DecisionRequest;
import investment.applications.controller.dto.DecisionResponse;
import investment.applications.controller.dto.ReviewerDetailsResponse;
import investment.applications.controller.dto.SubmissionRequest;
import investment.security.DemoAccountPrincipal;
import java.net.URI;
import java.util.List;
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
    private static final ApplicationError UNAVAILABLE =
            new ApplicationError("APPLICATION_UNAVAILABLE", "Application no longer available");

    private final Applications applications;

    @Operation(summary = "Submits an investment application",
            description = "Applicant only. An application begins pending with a seven-day review period.")
    @ApiResponse(responseCode = "201", description = "Application created.",
            headers = @Header(name = "Location", description = "Relative URI of the new application",
                    schema = @Schema(type = "string", format = "uri-reference")),
            content = @Content(schema = @Schema(implementation = ApplicantDetailsResponse.class),
                    examples = @ExampleObject(name = "Applicant", value = ApplicationExamples.APPLICANT_DETAIL)))
    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<ApplicantDetailsResponse> submit(@Parameter(hidden = true) @AuthenticationPrincipal DemoAccountPrincipal principal,
                                               @RequestBody SubmissionRequest request) {
        var submission = new Submission(request.title(), request.description(), request.amount(),
                parseCurrency(request.currency()), parseId(request.categoryId()), parseId(request.costCenterId()));
        var response = ApplicantDetailsResponse.from(applications.submit(actor(principal), submission));
        return ResponseEntity.created(URI.create(PATH + "/" + response.id())).body(response);
    }

    @Operation(summary = "Records an approver vote",
            description = "Reviewer only. An exact replay returns the same personal decision, even after closure.")
    @ApiResponse(responseCode = "201", description = "New decision recorded.",
            content = @Content(schema = @Schema(implementation = DecisionResponse.class),
                    examples = @ExampleObject(value = ApplicationExamples.PERSONAL_DECISION)))
    @ApiResponse(responseCode = "200", description = "Stored decision returned on exact replay.",
            content = @Content(schema = @Schema(implementation = DecisionResponse.class),
                    examples = @ExampleObject(value = ApplicationExamples.PERSONAL_DECISION)))
    @PostMapping(path = "/{id}/decisions", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> recordDecision(@Parameter(hidden = true) @AuthenticationPrincipal DemoAccountPrincipal principal,
                                     @Parameter(schema = @Schema(type = "string", format = "uuid")) @PathVariable ApplicationId id, @RequestBody DecisionRequest request) {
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
                            .body(DecisionResponse.from(recorded.decision()));
            case DecisionFailure failure -> switch (failure) {
                case APPLICATION_UNAVAILABLE -> ResponseEntity.status(HttpStatus.NOT_FOUND).body(UNAVAILABLE);
                case DECISION_ALREADY_RECORDED -> conflict(failure, "A different decision has already been recorded");
            };
        };
    }

    @Operation(summary = "Lists visible applications",
            description = "Applicants see their own applications and may filter by status. Reviewers use reviewState, "
                    + "which defaults to WAITING. The waiting queue defaults to DEADLINE_ASC and also supports "
                    + "DEADLINE_DESC. Applicant and reviewer history lists default to SUBMITTED_DESC and also support "
                    + "SUBMITTED_ASC. Date ties use application ID ascending.")
    @ApiResponse(responseCode = "200", description = "A page of application rows for the caller's role.",
            content = @Content(schema = @Schema(anyOf = {ApplicantPageResponse.class, ReviewerPageResponse.class}),
                    examples = {@ExampleObject(name = "Applicant", value = ApplicationExamples.APPLICANT_PAGE),
                            @ExampleObject(name = "Reviewer", value = ApplicationExamples.REVIEWER_PAGE)}))
    @GetMapping
    Object list(@Parameter(hidden = true) @AuthenticationPrincipal DemoAccountPrincipal principal,
                @Parameter(description = "Applicant-only overall status filter") @RequestParam(required = false) Status status,
                @Parameter(description = "Reviewer-only personal queue or history filter")
                @RequestParam(required = false) ReviewState reviewState,
                @RequestParam(required = false) Sort sort,
                @RequestParam(defaultValue = "0") int page,
                @RequestParam(defaultValue = "20") int size) {
        Actor actor = actor(principal);
        var result = applications.list(actor, new Query(status, reviewState, sort), page, size);
        return switch (actor.role()) {
            case REQUESTER -> ApplicantPageResponse.from(result);
            case APPROVER -> ReviewerPageResponse.from(result);
        };
    }

    @Operation(summary = "Lists ordered application IDs for navigation",
            description = "Uses the same role, filters, default order, and tie-breaker as the application list. "
                    + "Returns the IDs across all matching pages.")
    @ApiResponse(responseCode = "200", description = "Ordered IDs visible to the caller.",
            content = @Content(array = @ArraySchema(schema = @Schema(type = "string", format = "uuid")),
                    examples = @ExampleObject(value = ApplicationExamples.ORDERED_IDS)))
    @GetMapping("/ids")
    List<UUID> orderedIds(@Parameter(hidden = true) @AuthenticationPrincipal DemoAccountPrincipal principal,
                          @Parameter(description = "Applicant-only overall status filter")
                          @RequestParam(required = false) Status status,
                          @Parameter(description = "Reviewer-only personal queue or history filter")
                          @RequestParam(required = false) ReviewState reviewState,
                          @RequestParam(required = false) Sort sort) {
        return applications.orderedIds(actor(principal), new Query(status, reviewState, sort));
    }

    @Operation(summary = "Gets the caller's view of an application",
            description = "Applicants see their own applications and receive anonymous nonblank comments after closure. "
                    + "Reviewers see an application while eligible to decide or if they have recorded a decision.")
    @ApiResponse(responseCode = "200", description = "Application details for the caller's role.",
            content = @Content(schema = @Schema(anyOf = {ApplicantDetailsResponse.class, ReviewerDetailsResponse.class}),
                    examples = {@ExampleObject(name = "Applicant", value = ApplicationExamples.APPLICANT_DETAIL),
                            @ExampleObject(name = "Reviewer", value = ApplicationExamples.REVIEWER_DETAIL)}))
    @GetMapping("/{id}")
    ResponseEntity<?> find(@Parameter(hidden = true) @AuthenticationPrincipal DemoAccountPrincipal principal,
                           @Parameter(schema = @Schema(type = "string", format = "uuid")) @PathVariable ApplicationId id) {
        Actor actor = actor(principal);
        return switch (actor.role()) {
            case REQUESTER -> applications.find(actor, id.value())
                    .<ResponseEntity<?>>map(details -> ResponseEntity.ok(ApplicantDetailsResponse.from(details)))
                    .orElseGet(() -> ResponseEntity.status(HttpStatus.NOT_FOUND).body(NOT_FOUND));
            case APPROVER -> applications.findReview(actor, id.value())
                    .<ResponseEntity<?>>map(details -> ResponseEntity.ok(ReviewerDetailsResponse.from(details)))
                    .orElseGet(() -> ResponseEntity.status(HttpStatus.NOT_FOUND).body(UNAVAILABLE));
        };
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

    @ExceptionHandler(AccessForbidden.class)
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
