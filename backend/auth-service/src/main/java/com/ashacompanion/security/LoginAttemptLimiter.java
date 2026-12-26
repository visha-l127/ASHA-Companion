package com.ashacompanion.security;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Phase 3.23: in-memory login throttling for the single-instance demo
 * deployment. After {@code maxFailedAttempts} consecutive failures for one
 * key (normalized username + client IP, built by the caller), further login
 * attempts for that key are refused until the lockout expires. A successful
 * login clears the counter. Attempts made while locked do not extend the
 * lockout, so an attacker cannot keep a victim locked out forever by
 * hammering; the worst case is one lockout window.
 *
 * <p>Limitations, deliberately accepted for this deployment size: state is
 * per-JVM, so it resets on restart and would not be shared if auth-service
 * were ever scaled to multiple instances (that would need a shared store
 * such as Redis or a database table). The map is size-bounded by
 * opportunistic cleanup of expired/idle entries.
 */
@Component
public class LoginAttemptLimiter {

    private static final int MAX_TRACKED_KEYS = 10_000;

    private final int maxFailedAttempts;
    private final Duration lockoutDuration;
    private final Clock clock;
    private final ConcurrentHashMap<String, Attempts> attemptsByKey = new ConcurrentHashMap<>();

    private static final class Attempts {
        private int consecutiveFailures;
        private Instant lockedUntil;
        private Instant lastFailureAt;
    }

    @Autowired
    public LoginAttemptLimiter(
            @Value("${app.security.login.max-failed-attempts:5}") int maxFailedAttempts,
            @Value("${app.security.login.lockout-seconds:900}") long lockoutSeconds) {
        this(maxFailedAttempts, Duration.ofSeconds(lockoutSeconds), Clock.systemUTC());
    }

    // Visible for tests: injectable clock makes lockout expiry testable
    // without sleeping.
    LoginAttemptLimiter(int maxFailedAttempts, Duration lockoutDuration, Clock clock) {
        this.maxFailedAttempts = Math.max(1, maxFailedAttempts);
        this.lockoutDuration = lockoutDuration == null || lockoutDuration.isNegative()
                ? Duration.ZERO : lockoutDuration;
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    public boolean isLocked(String key) {
        Attempts attempts = attemptsByKey.get(key);
        if (attempts == null) {
            return false;
        }
        synchronized (attempts) {
            if (attempts.lockedUntil == null) {
                return false;
            }
            if (Instant.now(clock).isBefore(attempts.lockedUntil)) {
                return true;
            }
            // Lockout expired: start again with a clean counter.
            attemptsByKey.remove(key, attempts);
            return false;
        }
    }

    public void recordFailure(String key) {
        if (attemptsByKey.size() >= MAX_TRACKED_KEYS) {
            cleanupExpired();
        }
        Attempts attempts = attemptsByKey.computeIfAbsent(key, k -> new Attempts());
        synchronized (attempts) {
            Instant now = Instant.now(clock);
            if (attempts.lockedUntil != null && now.isBefore(attempts.lockedUntil)) {
                // Already locked: do not extend the lockout.
                return;
            }
            if (attempts.lockedUntil != null) {
                attempts.consecutiveFailures = 0;
                attempts.lockedUntil = null;
            }
            attempts.consecutiveFailures++;
            attempts.lastFailureAt = now;
            if (attempts.consecutiveFailures >= maxFailedAttempts) {
                attempts.lockedUntil = now.plus(lockoutDuration);
            }
        }
    }

    public void recordSuccess(String key) {
        attemptsByKey.remove(key);
    }

    private void cleanupExpired() {
        Instant now = Instant.now(clock);
        attemptsByKey.entrySet().removeIf(entry -> {
            Attempts attempts = entry.getValue();
            synchronized (attempts) {
                boolean lockExpired = attempts.lockedUntil != null
                        && !now.isBefore(attempts.lockedUntil);
                boolean idle = attempts.lastFailureAt != null
                        && attempts.lastFailureAt.plus(lockoutDuration).isBefore(now);
                return lockExpired || idle;
            }
        });
    }
}
