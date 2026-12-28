package splittheline.server.demo;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.regex.Pattern;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;

/**
 * Tells browsers apart by a random cookie, and nothing more. There is no login and nothing personal.
 * Only a digest of the cookie is kept, as the owner of a run.
 */
final class DemoSession {
    static final String COOKIE = "demo-session";
    static final String NOBODY = "nobody";

    private static final int TOKEN_BYTES = 32;
    private static final Pattern TOKEN = Pattern.compile("[A-Za-z0-9_-]{43}");
    private static final SecureRandom RANDOM = new SecureRandom();

    private DemoSession() {}

    /** The owner that this browser is, or somebody who owns nothing. */
    static String owner(HttpServletRequest request) {
        String token = token(request);
        return token == null ? NOBODY : digest(token);
    }

    /** The same, but gives the browser a cookie if it has none. */
    static String ownerOrNew(HttpServletRequest request, HttpServletResponse response) {
        String token = token(request);
        if (token == null) {
            byte[] random = new byte[TOKEN_BYTES];
            RANDOM.nextBytes(random);
            token = Base64.getUrlEncoder().withoutPadding().encodeToString(random);
            response.addHeader(HttpHeaders.SET_COOKIE, ResponseCookie.from(COOKIE, token)
                    .httpOnly(true).sameSite("Strict").secure(request.isSecure())
                    .path(DemoController.PATH).build().toString());
        }
        return digest(token);
    }

    private static String token(HttpServletRequest request) {
        if (request.getCookies() != null) {
            for (Cookie cookie : request.getCookies()) {
                if (cookie.getName().equals(COOKIE)
                        && TOKEN.matcher(cookie.getValue()).matches()) {
                    return cookie.getValue();
                }
            }
        }
        return null;
    }

    private static String digest(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(token.getBytes(StandardCharsets.US_ASCII)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
