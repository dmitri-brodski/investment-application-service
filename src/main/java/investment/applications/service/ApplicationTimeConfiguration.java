package investment.applications.service;

import java.time.InstantSource;
import java.time.OffsetDateTime;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

@Configuration(proxyBeanMethods = false)
class ApplicationTimeConfiguration {
    @Bean
    InstantSource applicationClock(JdbcTemplate jdbc) {
        return () -> jdbc.queryForObject("SELECT clock_timestamp()",
                (row, index) -> row.getObject(1, OffsetDateTime.class).toInstant());
    }
}
