package investment.applications.service;

import static investment.applications.domain.InvestmentApplication.REVIEW_PERIOD_DAYS;

import investment.applications.ApplicationAcceptedEvent;
import investment.applications.Applications;
import investment.applications.domain.InvestmentApplication;
import investment.applications.persistence.ApplicationStore;
import investment.catalogue.Catalogue;
import investment.security.ApproverDirectory;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
class ApplicationService implements Applications {
    private final Catalogue catalogue;
    private final ApproverDirectory approvers;
    private final ApplicationStore applications;
    private final Clock clock;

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
        return details(application, selection);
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
        List<Summary> items = offset >= totalElements ? List.of()
                : applications.list(requesterId, status, size, offset).stream().map(ApplicationService::summary).toList();
        long totalPages = Math.ceilDiv(totalElements, size);
        return new Page(items, page, size, totalElements, totalPages);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Details> find(Actor actor, UUID id) {
        return applications.find(id, requesterFilter(actor)).map(application -> {
            var selection = catalogue.findSelection(application.categoryId(), application.costCenterId())
                    .orElseThrow(() -> new IllegalStateException("Stored application selection is unavailable"));
            return details(application, selection);
        });
    }

    private static UUID requesterFilter(Actor actor) {
        return switch (actor.role()) {
            case REQUESTER -> actor.id();
            case APPROVER -> null;
        };
    }

    private static Summary summary(InvestmentApplication application) {
        return new Summary(application.id(), application.title(), application.amount(), application.currency(),
                application.status(), application.requiredApprovals(), 0L, application.createdAt(),
                application.reviewDeadline());
    }

    private static Details details(InvestmentApplication application, Catalogue.Selection selection) {
        return new Details(summary(application), application.description(), application.categoryId(),
                selection.categoryName(), application.costCenterId(), selection.costCenterName(), REVIEW_PERIOD_DAYS);
    }
}
