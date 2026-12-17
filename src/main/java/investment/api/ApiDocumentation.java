package investment.api;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.headers.Header;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.BooleanSchema;
import io.swagger.v3.oas.models.media.ComposedSchema;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.NumberSchema;
import io.swagger.v3.oas.models.media.ObjectSchema;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import io.swagger.v3.oas.models.servers.Server;
import java.math.BigDecimal;
import java.util.List;
import java.util.Set;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class ApiDocumentation {
    private static final String BASIC = "httpBasic";
    private static final String CSRF = "csrfToken";

    @Bean
    OpenAPI investmentApi() {
        return new OpenAPI()
                .info(new Info().title("Investment Application Service").version("v1")
                        .description("A local demo. Authenticate as a requester or approver. For writes, fetch "
                                + "GET /api/v1/csrf and send its masked token with the matching XSRF-TOKEN cookie."))
                .servers(List.of(new Server().url("/")))
                .components(new Components()
                        .addSecuritySchemes(BASIC, new SecurityScheme().type(SecurityScheme.Type.HTTP).scheme("basic"))
                        .addSecuritySchemes(CSRF, new SecurityScheme().type(SecurityScheme.Type.APIKEY)
                                .in(SecurityScheme.In.HEADER).name("X-XSRF-TOKEN")
                                .description("Use the masked token from the authenticated GET /api/v1/csrf response. "
                                        + "The browser or HTTP client must also send the matching XSRF-TOKEN cookie.")))
                .addSecurityItem(new SecurityRequirement().addList(BASIC));
    }

    @Bean
    OpenApiCustomizer documentRequestFields() {
        return api -> {
            // The controllers inspect JsonNode to reject coerced numbers, strings and booleans.
            var schemas = api.getComponents().getSchemas();
            var comment = new StringSchema();
            comment.setTypes(Set.of("string", "null"));
            comment.setDescription("Omission and null are equivalent.");
            schemas.get("DecisionRequest").addProperty("comment", comment);

            var decimalNumber = new NumberSchema();
            decimalNumber.setMinimum(new BigDecimal("0.01"));
            decimalNumber.setMultipleOf(new BigDecimal("0.01"));
            var amount = new ComposedSchema();
            amount.setDescription("Positive decimal with up to two fractional digits. Prefer decimal text for full precision.");
            amount.setAnyOf(List.of(new StringSchema(), decimalNumber));
            amount.setExample("930.00");
            schemas.get("SubmissionRequest").addProperty("amount", amount);

            var read = new BooleanSchema();
            read.setEnum(List.of(true));
            var notificationUpdate = schemas.get("ReadNotificationRequest");
            notificationUpdate.addProperty("read", read);
            notificationUpdate.addRequiredItem("read");
        };
    }

    @Bean
    OpenApiCustomizer documentProtocolAndErrors() {
        return api -> api.getPaths().forEach((path, operations) -> operations.readOperationsMap().forEach((method, op) -> {
            boolean write = switch (method) {
                case POST, PATCH -> true;
                default -> false;
            };
            op.getResponses()
                    .addApiResponse("401", new ApiResponse().description("Missing or invalid HTTP Basic credentials.")
                            .addHeaderObject("WWW-Authenticate", new Header().schema(new StringSchema())
                                    .description("HTTP Basic challenge, omitted for X-Investment-Portal: 1.")))
                    .addApiResponse("405", new ApiResponse().description("HTTP method is unsupported for this route.")
                            .addHeaderObject("Allow", new Header().schema(new StringSchema())
                                    .description("Supported HTTP methods.")))
                    .addApiResponse("406", new ApiResponse().description("No acceptable response media type."))
                    .addApiResponse("500", new ApiResponse().description("Unexpected server failure."));
            if (write) {
                op.addSecurityItem(new SecurityRequirement().addList(BASIC).addList(CSRF));
                var forbidden = path.startsWith("/api/v1/applications")
                        ? jsonError("The write is forbidden or its CSRF token is invalid.",
                                errorCode("FORBIDDEN", "CSRF_INVALID"))
                        : jsonError("The CSRF token is missing or invalid.", errorCode("CSRF_INVALID"));
                op.getResponses()
                        .addApiResponse("403", forbidden)
                        .addApiResponse("415", new ApiResponse().description("The request body must be application/json."));
            }
            if (!Set.of("/api/v1/categories", "/api/v1/csrf", "/api/v1/me").contains(path)) {
                addValidationError(op);
            }
            if (path.equals("/api/v1/notifications/{id}")) {
                op.getResponses().addApiResponse("404", jsonError("The notification is missing or outside the caller's inbox.",
                        errorMessage("NOTIFICATION_NOT_FOUND")));
            } else if (path.equals("/api/v1/applications/{id}/decisions")) {
                op.getResponses()
                        .addApiResponse("404", jsonError("The application is unavailable to the reviewer.",
                                errorMessage("APPLICATION_UNAVAILABLE")))
                        .addApiResponse("409", jsonError("The vote differs from the caller's stored decision.",
                                errorMessage("DECISION_ALREADY_RECORDED")));
            } else if (path.equals("/api/v1/applications/{id}")) {
                op.getResponses().addApiResponse("404", jsonError("The application is unavailable to the caller.",
                        errorMessage("APPLICATION_NOT_FOUND", "APPLICATION_UNAVAILABLE")));
            }
        }));
    }

    private static void addValidationError(Operation operation) {
        var fields = new ObjectSchema().additionalProperties(new StringSchema());
        var schema = errorCode("VALIDATION_FAILED");
        schema.addProperty("fields", fields);
        schema.addRequiredItem("fields");
        operation.getResponses().addApiResponse("400", jsonError("Invalid request fields or parameters.", schema));
    }

    private static ObjectSchema errorCode(String... codes) {
        var schema = new ObjectSchema();
        var code = new StringSchema();
        code.setEnum(List.of(codes));
        schema.addProperty("code", code);
        schema.addRequiredItem("code");
        return schema;
    }

    private static ObjectSchema errorMessage(String... codes) {
        var schema = errorCode(codes);
        schema.addProperty("message", new StringSchema());
        schema.addRequiredItem("message");
        return schema;
    }

    private static ApiResponse jsonError(String description, ObjectSchema schema) {
        return new ApiResponse().description(description)
                .content(new Content().addMediaType("application/json", new MediaType().schema(schema)));
    }
}
