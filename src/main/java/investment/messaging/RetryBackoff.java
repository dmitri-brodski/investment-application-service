package investment.messaging;

import java.time.Duration;

public record RetryBackoff(Duration initial, Duration maximum) {
    public RetryBackoff {
        if (initial.toMillis() < 1 || maximum.compareTo(initial) < 0) {
            throw new IllegalArgumentException("Retry delays must be positive and ordered");
        }
    }

    public Duration afterFailure(int attempt) {
        Duration delay = initial;
        for (int previous = 1; previous < attempt && delay.compareTo(maximum) < 0; previous++) {
            delay = delay.compareTo(maximum.dividedBy(2)) > 0 ? maximum : delay.multipliedBy(2);
        }
        return delay;
    }
}
