package investment.security;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.www.BasicAuthenticationEntryPoint;

@Configuration(proxyBeanMethods = false)
class ApiSecurityConfiguration {
    @Bean
    BasicAuthenticationEntryPoint basicChallenge() {
        var entryPoint = new BasicAuthenticationEntryPoint();
        entryPoint.setRealmName("investment-application-service");
        return entryPoint;
    }

    @Bean
    SecurityFilterChain apiSecurity(HttpSecurity http, BasicAuthenticationEntryPoint basicChallenge) throws Exception {
        AuthenticationEntryPoint authenticationRequired = (request, response, failure) -> {
            if ("1".equals(request.getHeader("X-Investment-Portal"))) {
                response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
                return;
            }
            basicChallenge.commence(request, response, failure);
        };
        return http
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .httpBasic(basic -> basic.authenticationEntryPoint(authenticationRequired))
                .csrf(AbstractHttpConfigurer::disable)
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint(authenticationRequired)
                        .accessDeniedHandler((request, response, denied) -> writeForbidden(response)))
                .authorizeHttpRequests(requests -> requests
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v1/applications/{id}/decisions").hasRole("APPROVER")
                        .anyRequest().hasAnyRole("REQUESTER", "APPROVER"))
                .build();
    }

    private static void writeForbidden(HttpServletResponse response) throws IOException {
        response.setStatus(HttpServletResponse.SC_FORBIDDEN);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.getWriter().write("{\"code\":\"FORBIDDEN\"}");
    }
}
