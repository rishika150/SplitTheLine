package splittheline.server.demo;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.ObjectMapper;

/** Turns away what no client of this API would send, before anything reads it. */
@Component
@Profile("demo")
class RequestGuard extends OncePerRequestFilter {
    private static final Set<String> READING = Set.of("GET", "HEAD", "OPTIONS");

    private final ObjectMapper json;
    private final long largestRequest;

    RequestGuard(ObjectMapper json, DemoSettings settings) {
        this.json = json;
        this.largestRequest = settings.largestRequest().toBytes();
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        response.setHeader("X-Content-Type-Options", "nosniff");
        // Nothing here is a page. A browser that is led to an answer has nothing to load for it.
        response.setHeader("Content-Security-Policy", "default-src 'none'; frame-ancestors 'none'");
        if (request.getContentLengthLong() > largestRequest) {
            refuse(response, HttpStatus.CONTENT_TOO_LARGE, "REQUEST_TOO_LARGE",
                    "a request body has at most " + largestRequest + " bytes");
        } else if (request.getHeader(HttpHeaders.TRANSFER_ENCODING) != null) {
            refuse(response, HttpStatus.LENGTH_REQUIRED, "INVALID_REQUEST",
                    "a request has to say how long it is");
        } else if (!READING.contains(request.getMethod()) && isFromElsewhere(request)) {
            refuse(response, HttpStatus.FORBIDDEN, "CROSS_SITE_REQUEST",
                    "another site cannot give commands");
        } else {
            chain.doFilter(request, response);
        }
    }

    /** Browsers say where a request comes from. The cookie is not sent from other sites either. */
    private static boolean isFromElsewhere(HttpServletRequest request) {
        String site = request.getHeader("Sec-Fetch-Site");
        return site != null && !site.equals("same-origin") && !site.equals("none");
    }

    private void refuse(
            HttpServletResponse response, HttpStatus status, String code, String message)
            throws IOException {
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(json.writeValueAsString(new ApiError(code, null, message)));
    }
}
