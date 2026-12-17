package investment.applications.domain;

import investment.applications.Applications.Currency;
import investment.applications.Applications.InvalidInput;
import investment.applications.Applications.Outcome;
import investment.applications.Applications.ResolutionReason;
import investment.applications.Applications.Status;
import investment.applications.Applications.Submission;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

public record InvestmentApplication(UUID id, UUID requesterId, String title, String description,
                                    BigDecimal amount, Currency currency, UUID categoryId, UUID costCenterId,
                                    BigDecimal appliedRate, BigInteger requiredApprovals, Status status,
                                    Instant createdAt, Instant reviewDeadline, Instant finalizedAt,
                                    ResolutionReason resolutionReason) {
    public static final int REVIEW_PERIOD_DAYS = 7;

    private static final BigDecimal EUR_APPROVAL_THRESHOLD = new BigDecimal("1000");
    private static final BigDecimal USD_PER_EUR = new BigDecimal("1.0820");
    private static final int POSTGRES_NUMERIC_INTEGER_DIGITS = 131_072;
    private static final int MAX_DESCRIPTION_LENGTH = 1_000;

    public static InvestmentApplication submit(UUID requesterId, Submission submission, Instant submittedAt) {
        validate(submission);
        BigDecimal rate = submission.currency() == Currency.USD ? USD_PER_EUR : BigDecimal.ONE;
        BigDecimal approvalThreshold = EUR_APPROVAL_THRESHOLD.multiply(rate);
        BigInteger requiredApprovals = submission.amount().divide(approvalThreshold, 0, RoundingMode.CEILING)
                .toBigIntegerExact();
        Instant createdAt = submittedAt.truncatedTo(ChronoUnit.MICROS);
        Instant roundedSubmission = createdAt.truncatedTo(ChronoUnit.MINUTES);
        if (!roundedSubmission.equals(createdAt)) {
            roundedSubmission = roundedSubmission.plus(1, ChronoUnit.MINUTES);
        }
        Instant reviewDeadline = roundedSubmission.plus(REVIEW_PERIOD_DAYS, ChronoUnit.DAYS);
        return new InvestmentApplication(UUID.randomUUID(), requesterId, submission.title(), submission.description(),
                submission.amount(), submission.currency(), submission.categoryId(), submission.costCenterId(), rate,
                requiredApprovals, Status.PENDING, createdAt, reviewDeadline, null, null);
    }

    public boolean reviewExpiredAt(Instant now) {
        return !now.isBefore(reviewDeadline);
    }

    public Status statusAfter(Outcome outcome, long approvalCount) {
        if (outcome == Outcome.REJECT) {
            return Status.REJECTED;
        }
        return BigInteger.valueOf(approvalCount).compareTo(requiredApprovals) >= 0 ? Status.APPROVED : Status.PENDING;
    }

    private static void validate(Submission submission) {
        var errors = new LinkedHashMap<String, String>();
        validateText(errors, "title", submission.title());
        validateText(errors, "description", submission.description());
        if (!errors.containsKey("description") && submission.description().length() > MAX_DESCRIPTION_LENGTH) {
            errors.put("description", "Must be at most 1,000 UTF-16 code units");
        }
        BigDecimal amount = submission.amount();
        if (amount == null || amount.signum() <= 0 || amount.scale() > 2) {
            errors.put("amount", "Must be positive with at most two fractional digits");
        } else if ((long) amount.precision() - amount.scale() > POSTGRES_NUMERIC_INTEGER_DIGITS) {
            errors.put("amount", "Exceeds the supported decimal precision");
        }
        if (submission.currency() == null) {
            errors.put("currency", "Must be EUR or USD");
        }
        if (submission.categoryId() == null) {
            errors.put("categoryId", "Must be a valid category ID");
        }
        if (submission.costCenterId() == null) {
            errors.put("costCenterId", "Must be a valid cost center ID");
        }
        if (!errors.isEmpty()) {
            throw new InvalidInput(errors);
        }
    }

    private static void validateText(Map<String, String> errors, String field, String value) {
        if (value == null || value.isBlank()) {
            errors.put(field, "Must be nonblank");
        } else if (value.indexOf('\0') >= 0) {
            errors.put(field, "Must not contain a NUL character");
        }
    }
}
