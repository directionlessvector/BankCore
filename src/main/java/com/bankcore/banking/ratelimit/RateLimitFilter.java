package com.bankcore.banking.ratelimit;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpMethod;
import org.springframework.lang.NonNull;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Instant;

/**
 * Distributed transfer write rate limit (create + reverse).
 * Runs after JWT so authenticated callers share a per-user Redis budget;
 * unauthenticated traffic is keyed by remote IP.
 *
 * <p>Tokens are taken on entry to the write path (before controller validation).
 * Failed validation and idempotent replays still consume a token — intentional
 * abuse control, not a “successful transfer only” quota.
 */
public class RateLimitFilter extends OncePerRequestFilter {

    private final TransferRateLimiter rateLimiter;

    public RateLimitFilter(TransferRateLimiter rateLimiter) {
        this.rateLimiter = rateLimiter;
    }

    @Override
    protected void doFilterInternal(@NonNull HttpServletRequest request,
                                     @NonNull HttpServletResponse response,
                                     @NonNull FilterChain filterChain) throws ServletException, IOException {
        if (!isProtected(request)) {
            filterChain.doFilter(request, response);
            return;
        }

        try {
            if (rateLimiter.tryAcquire(resolveKey(request))) {
                filterChain.doFilter(request, response);
            } else {
                writeApiError(response, 429,
                        "rate_limit_exceeded",
                        "Too many transfer requests, try again later");
            }
        } catch (RateLimitBackendException ex) {
            writeApiError(response, 503,
                    "rate_limit_unavailable",
                    "Rate limit backend is temporarily unavailable");
        }
    }

    /**
     * POST /api/transfers and POST /api/transfers/{id}/reverse.
     * Container-aware: uses servlet path when context-path is not empty.
     */
    private boolean isProtected(HttpServletRequest request) {
        if (!HttpMethod.POST.matches(request.getMethod())) {
            return false;
        }
        String path = request.getRequestURI();
        String context = request.getContextPath();
        if (context != null && !context.isEmpty() && path.startsWith(context)) {
            path = path.substring(context.length());
        }
        if ("/api/transfers".equals(path)) {
            return true;
        }
        return path.startsWith("/api/transfers/") && path.endsWith("/reverse");
    }

    private String resolveKey(HttpServletRequest request) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null
                && authentication.isAuthenticated()
                && authentication.getName() != null
                && !"anonymousUser".equals(authentication.getName())) {
            return "user:" + authentication.getName();
        }
        return "ip:" + request.getRemoteAddr();
    }

    private static void writeApiError(HttpServletResponse response, int status, String code, String message)
            throws IOException {
        response.setStatus(status);
        response.setContentType("application/json");
        String body = "{\"code\":\"" + code + "\",\"message\":\"" + message
                + "\",\"timestamp\":\"" + Instant.now() + "\"}";
        response.getWriter().write(body);
    }
}
