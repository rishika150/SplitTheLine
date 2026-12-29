package splittheline.organizer.server;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.filter.OncePerRequestFilter;
import splittheline.organizer.server.Refusal.Code;
import tools.jackson.databind.ObjectMapper;

/**
 * Two kinds of callers. People sign in, and have a session and a token against requests from other sites.
 * Phones have neither. Each of their requests carries a signature over a fresh challenge, which {@link
 * PhoneController} checks.
 */
@Configuration
class Access {
    static final String SESSION = "/v1/session";

    private final ObjectMapper json;
    private final Attempts attempts;

    Access(ObjectMapper json, Attempts attempts) {
        this.json = json;
        this.attempts = attempts;
    }

    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(12);
    }

    @Bean
    @Order(1)
    SecurityFilterChain phones(HttpSecurity http) throws Exception {
        return http.securityMatchers(paths -> paths
                        .requestMatchers(HttpMethod.POST, "/v1/enrollments",
                                "/v1/events/*/challenges", "/v1/events/*/evidence")
                        .requestMatchers(HttpMethod.GET, "/v1/events/*/phone-manifest"))
                .authorizeHttpRequests(requests -> requests.anyRequest().permitAll())
                .sessionManagement(sessions -> sessions
                        .sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .csrf(csrf -> csrf.disable())
                .headers(this::strict)
                .build();
    }

    @Bean
    @Order(2)
    SecurityFilterChain people(HttpSecurity http) throws Exception {
        return http.authorizeHttpRequests(requests -> requests
                        .requestMatchers(HttpMethod.GET, SESSION, Health.PATH).permitAll()
                        .requestMatchers(HttpMethod.POST, "/v1/setup").permitAll()
                        .anyRequest().authenticated())
                .csrf(csrf -> csrf.spa())
                .formLogin(login -> login.loginProcessingUrl(SESSION)
                        .usernameParameter("name").passwordParameter("password")
                        .successHandler((request, response, who) -> {
                            attempts.succeeded(attempt(request));
                            response.setStatus(HttpStatus.NO_CONTENT.value());
                        })
                        .failureHandler((request, response, e) -> {
                            attempts.failed(attempt(request));
                            refuse(response, Code.WRONG_CREDENTIALS, "the name or the password is wrong");
                        }))
                .logout(logout -> logout.logoutUrl(SESSION + "/end")
                        .logoutSuccessHandler((request, response, who) ->
                                response.setStatus(HttpStatus.NO_CONTENT.value())))
                .addFilterBefore(new Throttle(), UsernamePasswordAuthenticationFilter.class)
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint((request, response, e) ->
                                refuse(response, Code.NOT_SIGNED_IN, "sign in first"))
                        .accessDeniedHandler((request, response, e) ->
                                refuse(response, Code.NOT_ALLOWED, "the request has no valid token")))
                .headers(this::strict)
                .build();
    }

    private void strict(
            org.springframework.security.config.annotation.web.configurers.HeadersConfigurer<HttpSecurity>
                    headers) {
        headers.contentSecurityPolicy(policy -> policy.policyDirectives(
                "default-src 'none'; frame-ancestors 'none'; base-uri 'none'"));
    }

    private static String attempt(HttpServletRequest request) {
        return "sign-in " + request.getParameter("name");
    }

    /** Before the password is looked at, because that takes a while on purpose. */
    private final class Throttle extends OncePerRequestFilter {
        @Override
        protected void doFilterInternal(
                HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                throws ServletException, IOException {
            if (request.getMethod().equals("POST") && request.getRequestURI().equals(SESSION)) {
                try {
                    attempts.require(attempt(request));
                } catch (Refusal refusal) {
                    refuse(response, refusal.code(), refusal.getMessage());
                    return;
                }
            }
            chain.doFilter(request, response);
        }
    }

    /** Before everything else: no request may be longer than is ever needed. */
    @Bean
    FilterRegistrationBean<OncePerRequestFilter> sizeLimit(OrganizerSettings settings) {
        long largest = settings.largestBody().toBytes();
        FilterRegistrationBean<OncePerRequestFilter> filter =
                new FilterRegistrationBean<>(new OncePerRequestFilter() {
                    @Override
                    protected void doFilterInternal(HttpServletRequest request,
                            HttpServletResponse response, FilterChain chain)
                            throws ServletException, IOException {
                        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
                        if (request.getContentLengthLong() > largest
                                || request.getHeader(HttpHeaders.TRANSFER_ENCODING) != null) {
                            refuse(response, Code.TOO_LARGE,
                                    "a request has a known length of at most " + largest + " bytes");
                            return;
                        }
                        chain.doFilter(request, response);
                    }
                });
        filter.setOrder(Ordered.HIGHEST_PRECEDENCE);
        return filter;
    }

    private void refuse(HttpServletResponse response, Code code, String message) throws IOException {
        response.setStatus(code.status.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(json.writeValueAsString(
                new Errors.Error(code.name(), null, message)));
    }
}
