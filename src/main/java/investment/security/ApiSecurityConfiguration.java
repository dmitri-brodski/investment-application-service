package investment.security;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.AuthenticationTrustResolverImpl;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.www.BasicAuthenticationEntryPoint;
import org.springframework.security.web.authentication.www.BasicAuthenticationFilter;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfFilter;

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
        var tokenRepository = new CookieCsrfTokenRepository();
        tokenRepository.setCookiePath("/");
        var csrfFilter = new CsrfFilter(tokenRepository);
        var trustResolver = new AuthenticationTrustResolverImpl();
        csrfFilter.setAccessDeniedHandler((request, response, denied) -> {
            var authentication = SecurityContextHolder.getContext().getAuthentication();
            if (authentication == null || trustResolver.isAnonymous(authentication)) {
                authenticationRequired.commence(request, response,
                        new InsufficientAuthenticationException("HTTP Basic credentials are required", denied));
                return;
            }
            writeForbidden(response, "CSRF_INVALID");
        });

        return http
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .httpBasic(basic -> basic.authenticationEntryPoint(authenticationRequired))
                // Run CSRF after Basic authentication to distinguish unauthenticated writes from invalid tokens.
                .csrf(AbstractHttpConfigurer::disable)
                .addFilterAfter(csrfFilter, BasicAuthenticationFilter.class)
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint(authenticationRequired)
                        .accessDeniedHandler((request, response, denied) -> writeForbidden(response, "FORBIDDEN")))
                .authorizeHttpRequests(requests -> requests
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v1/applications/{id}/decisions").hasRole("APPROVER")
                        .anyRequest().hasAnyRole("REQUESTER", "APPROVER"))
                .build();
    }

    private static void writeForbidden(HttpServletResponse response, String code) throws IOException {
        response.setStatus(HttpServletResponse.SC_FORBIDDEN);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.getWriter().write("{\"code\":\"" + code + "\"}");
    }
}
