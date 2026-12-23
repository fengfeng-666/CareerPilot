package com.careerpilot.gateway.security;

import java.time.Clock;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class GatewayRateLimiter {
    private static final long WINDOW_MILLIS = 60_000L;

    private final int maxPerMinute;
    private final Clock clock;
    private final ConcurrentHashMap<String, Deque<Long>> buckets = new ConcurrentHashMap<>();

    @Autowired
    public GatewayRateLimiter(@Value("${careerpilot.gateway.rate-limit.per-minute:120}") int maxPerMinute) {
        this(maxPerMinute, Clock.systemUTC());
    }

    public GatewayRateLimiter(int maxPerMinute, Clock clock) {
        this.maxPerMinute = Math.max(1, maxPerMinute);
        this.clock = clock;
    }

    public boolean allow(String clientKey) {
        String key = (clientKey == null || clientKey.isBlank()) ? "unknown" : clientKey;
        long now = clock.millis();
        Deque<Long> timestamps = buckets.computeIfAbsent(key, ignored -> new ArrayDeque<>());
        synchronized (timestamps) {
            while (!timestamps.isEmpty() && now - timestamps.peekFirst() >= WINDOW_MILLIS) {
                timestamps.pollFirst();
            }
            if (timestamps.size() >= maxPerMinute) {
                return false;
            }
            timestamps.addLast(now);
            return true;
        }
    }
}
