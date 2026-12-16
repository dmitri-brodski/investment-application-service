package investment.applications.service;

import static investment.applications.domain.InvestmentApplication.REVIEW_PERIOD_DAYS;

import investment.applications.ApplicationAcceptedEvent;
import investment.applications.ApplicationFinalizedEvent;
import investment.applications.Applications;
import investment.applications.domain.InvestmentApplication;
import investment.applications.persistence.ApplicationStore;
import investment.applications.persistence.ApplicationStore.Visibility;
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
        requireRequester(actor);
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
        requireReviewer(actor);
        validateVote(vote);

        var locked = applications.lock(applicationId);
        if (locked.isEmpty()) {
            return DecisionFailure.APPLICATION_UNAVAILABLE;
        }
        var application = locked.get();
        var existing = applications.findDecision(applicationId, actor.id());
        if (existing.isPresent()) {
            var decision = existing.get();
            if (decision.outcome() == vote.outcome() && Objects.equals(decision.comment(), vote.comment())) {
                return new RecordedDecision(PersonalDecision.from(decision), true);
            }
            return DecisionFailure.DECISION_ALREADY_RECORDED;
        }
        if (application.status() != Status.PENDING) {
            return DecisionFailure.APPLICATION_UNAVAILABLE;
        }

        Instant now = currentTime();
        var decision = new Decision(UUID.randomUUID(), actor.id(), vote.outcome(), vote.comment(), now);
        long approvalCount = vote.outcome() == Outcome.APPROVE ? applications.countApprovals(applicationId) + 1 : 0;
        var status = application.statusAfter(decision.outcome(), approvalCount);
        applications.insertDecision(applicationId, decision);
        if (status != Status.PENDING) {
            finalizeReview(application, now, status, null);
        }
        return new RecordedDecision(PersonalDecision.from(decision), false);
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
    public Page list(Actor actor, Query query, int page, int size) {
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

        var visibility = visibility(actor, query);
        long totalElements = applications.count(visibility);
        long offset = (long) page * size;
        var items = offset >= totalElements ? List.<Summary>of()
                : applications.list(visibility, size, offset).stream().map(ApplicationService::summary).toList();
        return new Page(items, page, size, totalElements, Math.ceilDiv(totalElements, size));
    }

    @Override
    @Transactional(readOnly = true)
    public List<UUID> orderedIds(Actor actor, Query query) {
        return applications.orderedIds(visibility(actor, query));
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Optional<Details> find(Actor actor, UUID id) {
        requireRequester(actor);
        return applications.findOwned(id, actor.id()).map(application -> {
            var comments = application.status() == Status.PENDING ? List.<String>of() : applications.decisionComments(id);
            return details(application, selection(application), comments);
        });
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Optional<ReviewDetails> findReview(Actor actor, UUID id) {
        requireReviewer(actor);
        return applications.find(id).flatMap(application -> {
            var personal = applications.findDecision(id, actor.id()).map(PersonalDecision::from);
            if (application.status() != Status.PENDING && personal.isEmpty()) {
                return Optional.empty();
            }
            var selection = selection(application);
            return Optional.of(new ReviewDetails(application.id(), application.title(), application.amount(),
                    application.currency(), application.description(), application.categoryId(), selection.categoryName(),
                    application.costCenterId(), selection.costCenterName(), application.createdAt(),
                    application.reviewDeadline(), personal.orElse(null)));
        });
    }

    private Catalogue.Selection selection(InvestmentApplication application) {
        return catalogue.findSelection(application.categoryId(), application.costCenterId())
                .orElseThrow(() -> new IllegalStateException("Stored application selection is unavailable"));
    }

    private Visibility visibility(Actor actor, Query query) {
        ReviewState state = query.reviewState();
        if (actor.role() == Role.REQUESTER) {
            if (state != null) {
                throw new InvalidInput(Map.of("reviewState", "Available to reviewers only"));
            }
        } else {
            requireReviewer(actor);
            if (query.status() != null) {
                throw new InvalidInput(Map.of("status", "Available to applicants only"));
            }
            if (state == null) {
                state = ReviewState.WAITING;
            }
        }

        Sort sort = query.sort();
        boolean waiting = state == ReviewState.WAITING;
        if (sort == null) {
            sort = waiting ? Sort.DEADLINE_ASC : Sort.SUBMITTED_DESC;
        }
        boolean deadlineOrder = sort == Sort.DEADLINE_ASC || sort == Sort.DEADLINE_DESC;
        if (deadlineOrder != waiting) {
            throw new InvalidInput(Map.of("sort", waiting
                    ? "Use DEADLINE_ASC or DEADLINE_DESC for the waiting queue"
                    : "Use SUBMITTED_ASC or SUBMITTED_DESC for this filter"));
        }
        return Visibility.forActor(actor, new Query(query.status(), state, sort));
    }

    private static void requireRequester(Actor actor) {
        if (actor.role() != Role.REQUESTER) {
            throw new AccessForbidden();
        }
    }

    private void requireReviewer(Actor actor) {
        if (actor.role() != Role.APPROVER || !approvers.enabledApproverIds().contains(actor.id())) {
            throw new AccessForbidden();
        }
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

    private static Summary summary(InvestmentApplication application) {
        return new Summary(application.id(), application.title(), application.amount(), application.currency(),
                application.status(), application.createdAt(), application.reviewDeadline());
    }

    private static Details details(InvestmentApplication application, Catalogue.Selection selection,
                                   List<String> comments) {
        return new Details(summary(application), application.description(), application.categoryId(),
                selection.categoryName(), application.costCenterId(), selection.costCenterName(), comments,
                application.resolutionReason(), application.finalizedAt());
    }
}
