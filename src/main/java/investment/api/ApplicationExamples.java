package investment.api;

/** OpenAPI response examples for application endpoints. */
public final class ApplicationExamples {
    private static final String ID = "\"e91937ff-e4eb-49cb-ab47-d91ed197d353\"";
    private static final String FACTS = """
            "id": """ + ID + """
            , "title": "Network switch replacement", "amount": "930.00", "currency": "USD",
            "createdAt": "2026-12-06T12:12:01Z"
            """;
    private static final String DEADLINE = """
            "reviewDeadline": "2026-12-13T12:13:00Z"
            """;
    private static final String DETAILS = """
            "description": "Replace the network switch in the main office.",
            "categoryId": "a62d5d21-3f03-45e6-b812-a51526d57495", "categoryName": "Technology",
            "costCenterId": "a20690a3-dfa3-4a26-8efc-9153d199ddb0", "costCenterName": "Operations"
            """;
    private static final String PAGE = """
            "page": 0, "size": 20, "totalElements": 1, "totalPages": 1
            """;

    public static final String ORDERED_IDS = "[" + ID + "]";
    public static final String APPLICANT_DETAIL = "{" + FACTS + "," + DEADLINE + "," + DETAILS
            + ", \"status\": \"PENDING\", \"finalizedAt\": null, \"comments\": []}";
    public static final String APPLICANT_PAGE = "{\"items\": [{" + FACTS + ", \"status\": \"PENDING\"}], " + PAGE + "}";
    public static final String REVIEWER_PAGE = "{\"items\": [{" + FACTS + "," + DEADLINE + "}], " + PAGE + "}";

    public static final String PERSONAL_DECISION = """
            {"outcome": "APPROVE", "comment": "Reviewed both quotes.", "recordedAt": "2026-12-07T10:00:00Z"}
            """;
    public static final String REVIEWER_DETAIL = "{" + FACTS + "," + DEADLINE + "," + DETAILS
            + ", \"canDecide\": false, \"decision\": " + PERSONAL_DECISION + "}";

    private ApplicationExamples() {}
}
