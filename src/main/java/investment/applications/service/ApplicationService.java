package investment.applications.service;

import static investment.applications.domain.InvestmentApplication.REVIEW_PERIOD_DAYS;

import investment.applications.ApplicationAcceptedEvent;
import investment.applications.ApplicationFinalizedEvent;
import investment.applications.Applications;
import investment.applications.domain.InvestmentApplication;
import investment.applications.persistence.ApplicationStore;
import investment.catalogue.Catalogue;
import investment.security.ApproverDirectory;
import java.time.Instant;
import java.time.InstantSource;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
class ApplicationService implements Applications {
    private final Catalogue catalogue;
    private final ApproverDirectory approvers;
    private final ApplicationStore applications;
    private final InstantSource clock;

    @Override
    @Transactional
    public Details submit(Actor actor, Submission submission) {
        if (actor.role() != Role.REQUESTER) {
            throw new SubmissionForbidden();
        }
        var application = InvestmentApplication.submit(actor.id(), submission, clock.instant());
        var selection = catalogue.findSelection(application.categoryId(), application.costCenterId())
                .orElseThrow(() -> new InvalidInput(Map.of("costCenterId", "Not available for the selected category")));
        var event = ApplicationAcceptedEvent.of(application.id(), application.requesterId(), application.createdAt(),
                REVIEW_PERIOD_DAYS, application.reviewDeadline(), approvers.enabledApproverIds());
        applications.insert(application, event);
        return details(application, selection, List.of());
    }

    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public DecisionResult recordDecision(Actor actor, UUID applicationId, Vote vote) {
        if (actor.role() != Role.APPROVER) {
            throw new DecisionForbidden();
        }
        validateVote(vote);

        var locked = applications.lock(applicationId);
        if (locked.isEmpty()) {
            return DecisionFailure.APPLICATION_NOT_FOUND;
        }
        var application = locked.get();
        var existing = applications.findDecision(applicationId, actor.id());
        if (existing.isPresent()) {
            var decision = existing.get();
            if (decision.outcome() == vote.outcome() && Objects.equals(decision.comment(), vote.comment())) {
                return new RecordedDecision(decision, application.status(), true);
            }
            return DecisionFailure.DECISION_ALREADY_RECORDED;
        }
        if (application.status() != Status.PENDING) {
            return DecisionFailure.APPLICATION_ALREADY_FINAL;
        }

        Instant now = currentTime();
        var decision = new Decision(UUID.randomUUID(), actor.id(), vote.outcome(), vote.comment(), now);
        long approvalCount = vote.outcome() == Outcome.APPROVE ? applications.countApprovals(applicationId) + 1 : 0;
        var status = application.statusAfter(decision.outcome(), approvalCount);
        applications.insertDecision(applicationId, decision);
        if (status != Status.PENDING) {
            finalizeReview(application, now, status, null);
        }
        return new RecordedDecision(decision, status, false);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    boolean expireReview(UUID applicationId) {
        var locked = applications.lock(applicationId);
        if (locked.isEmpty() || locked.get().status() != Status.PENDING) {
            return false;
        }
        var application = locked.get();
        Instant now = currentTime();
        if (!application.reviewExpiredAt(now)) {
            return false;
        }
        finalizeReview(application, now, Status.REJECTED, ResolutionReason.REVIEW_EXPIRED);
        return true;
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Page list(Actor actor, Status status, int page, int size) {
        var errors = new LinkedHashMap<String, String>();
        if (page < 0) {
            errors.put("page", "Must be zero or greater");
        }
        if (size < 1 || size > 100) {
            errors.put("size", "Must be between 1 and 100");
        }
        if (!errors.isEmpty()) {
            throw new InvalidInput(errors);
        }

        UUID requesterId = requesterFilter(actor);
        long totalElements = applications.count(requesterId, status);
        long offset = (long) page * size;
        var rows = offset >= totalElements ? List.<InvestmentApplication>of()
                : applications.list(requesterId, status, size, offset);
        var counts = applications.countApprovals(rows.stream().map(InvestmentApplication::id).toList());
        var items = rows.stream().map(application -> summary(application, counts.getOrDefault(application.id(), 0L)))
                .toList();
        long totalPages = Math.ceilDiv(totalElements, size);
        return new Page(items, page, size, totalElements, totalPages);
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Optional<Details> find(Actor actor, UUID id) {
        return applications.find(id, requesterFilter(actor)).map(application -> {
            var selection = catalogue.findSelection(application.categoryId(), application.costCenterId())
                    .orElseThrow(() -> new IllegalStateException("Stored application selection is unavailable"));
            return details(application, selection, applications.decisionHistory(id));
        });
    }

    private static void validateVote(Vote vote) {
        var errors = new LinkedHashMap<String, String>();
        if (vote.outcome() == null) {
            errors.put("outcome", "Must be APPROVE or REJECT");
        }
        if (vote.comment() != null && vote.comment().indexOf('\0') >= 0) {
            errors.put("comment", "Must not contain a NUL character");
        }
        if (!errors.isEmpty()) {
            throw new InvalidInput(errors);
        }
    }

    private Instant currentTime() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }

    private void finalizeReview(InvestmentApplication application, Instant now, Status status, ResolutionReason reason) {
        applications.finalizeReview(ApplicationFinalizedEvent.of(
                application.id(), application.requesterId(), now, status, reason));
    }

    private static UUID requesterFilter(Actor actor) {
        return switch (actor.role()) {
            case REQUESTER -> actor.id();
            case APPROVER -> null;
        };
    }

    private static Summary summary(InvestmentApplication application, long approvalCount) {
        return new Summary(application.id(), application.title(), application.amount(), application.currency(),
                application.status(), application.requiredApprovals(), approvalCount, application.createdAt(),
                application.reviewDeadline());
    }

    private static Details details(InvestmentApplication application, Catalogue.Selection selection,
                                   List<Decision> decisions) {
        long approvalCount = decisions.stream().filter(decision -> decision.outcome() == Outcome.APPROVE).count();
        return new Details(summary(application, approvalCount), application.description(), application.categoryId(),
                selection.categoryName(), application.costCenterId(), selection.costCenterName(), REVIEW_PERIOD_DAYS,
                decisions, application.resolutionReason());
    }
}
