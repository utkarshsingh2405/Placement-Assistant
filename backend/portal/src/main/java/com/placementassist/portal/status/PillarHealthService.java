package com.placementassist.portal.status;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationContext;
import org.springframework.stereotype.Service;

import java.net.HttpURLConnection;
import java.net.URI;
import java.util.HashMap;
import java.util.Map;

/**
 * PillarHealthService: Reports Institute and Placement pillar health.
 * Uses direct in-JVM verification when running in unified mode (localhost URLs),
 * avoiding slow loopback HTTP calls on every page load.
 */
@Service
public class PillarHealthService {

    private final ApplicationContext applicationContext;
    private final String instituteUrl;
    private final String placementUrl;

    public PillarHealthService(
            ApplicationContext applicationContext,
            @Value("${pillar.institute.url:http://localhost:8081}") String instituteUrl,
            @Value("${pillar.placement.url:http://localhost:8082}") String placementUrl) {
        this.applicationContext = applicationContext;
        this.instituteUrl = instituteUrl;
        this.placementUrl = placementUrl;
    }

    public Map<String, PillarHealth> checkAllPillars() {
        Map<String, PillarHealth> result = new HashMap<>();
        result.put("institute", checkLocalOrRemote(
                "Institute",
                instituteUrl,
                "com.placementassist.institute.modules.health.HealthzController",
                "/institute/healthz",
                "/institute/index.html"
        ));
        result.put("placement", checkLocalOrRemote(
                "Placement",
                placementUrl,
                "com.placementassist.placement.modules.health.HealthzController",
                "/placement/healthz",
                "/placement/index.html"
        ));
        return result;
    }

    private PillarHealth checkLocalOrRemote(
            String name,
            String baseUrl,
            String expectedBeanClassName,
            String primaryPath,
            String fallbackPath) {
        if (isLocalUrl(baseUrl) && hasBeanClass(expectedBeanClassName)) {
            return PillarHealth.builder()
                    .name(name)
                    .status("UP")
                    .latencyMs(0)
                    .url(baseUrl)
                    .build();
        }
        return checkPillarWithFallback(name, baseUrl, primaryPath, fallbackPath);
    }

    private boolean isLocalUrl(String url) {
        if (url == null || url.isBlank()) {
            return true;
        }
        String lower = url.toLowerCase();
        return lower.contains("://localhost") || lower.contains("://127.0.0.1") || lower.contains("://0.0.0.0");
    }

    private boolean hasBeanClass(String className) {
        try {
            Class<?> clazz = Class.forName(className);
            return !applicationContext.getBeansOfType(clazz).isEmpty();
        } catch (ClassNotFoundException e) {
            return false;
        }
    }

    public PillarHealth checkPillarWithFallback(String name, String baseUrl, String primaryPath, String fallbackPath) {
        PillarHealth health = checkPillar(name, baseUrl, primaryPath);
        if ("UP".equals(health.getStatus())) {
            return health;
        }
        PillarHealth fallback = checkPillar(name, baseUrl, fallbackPath);
        if ("UP".equals(fallback.getStatus())) {
            return fallback;
        }
        return health;
    }

    public PillarHealth checkPillar(String name, String baseUrl, String healthPath) {
        long start = System.currentTimeMillis();
        HttpURLConnection conn = null;
        try {
            String target = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
            conn = (HttpURLConnection) URI.create(target + healthPath).toURL().openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(800);
            conn.setReadTimeout(1200);
            int statusCode = conn.getResponseCode();

            long latency = System.currentTimeMillis() - start;
            boolean up = statusCode >= 200 && statusCode < 300;

            return PillarHealth.builder()
                    .name(name)
                    .status(up ? "UP" : "DEGRADED")
                    .latencyMs(latency)
                    .url(baseUrl)
                    .build();
        } catch (Exception ex) {
            long latency = System.currentTimeMillis() - start;
            return PillarHealth.builder()
                    .name(name)
                    .status("DOWN")
                    .latencyMs(latency)
                    .url(baseUrl)
                    .error(ex.getMessage())
                    .build();
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    public static class PillarHealth {
        private String name;
        private String status;
        private long latencyMs;
        private String url;
        private String error;

        public PillarHealth() {}

        public PillarHealth(String name, String status, long latencyMs, String url, String error) {
            this.name = name;
            this.status = status;
            this.latencyMs = latencyMs;
            this.url = url;
            this.error = error;
        }

        public static Builder builder() {
            return new Builder();
        }

        public String getName() { return name; }
        public void setName(String name) { this.name = name; }

        public String getStatus() { return status; }
        public void setStatus(String status) { this.status = status; }

        public long getLatencyMs() { return latencyMs; }
        public void setLatencyMs(long latencyMs) { this.latencyMs = latencyMs; }

        public String getUrl() { return url; }
        public void setUrl(String url) { this.url = url; }

        public String getError() { return error; }
        public void setError(String error) { this.error = error; }

        public static class Builder {
            private String name;
            private String status;
            private long latencyMs;
            private String url;
            private String error;

            public Builder name(String name) { this.name = name; return this; }
            public Builder status(String status) { this.status = status; return this; }
            public Builder latencyMs(long latencyMs) { this.latencyMs = latencyMs; return this; }
            public Builder url(String url) { this.url = url; return this; }
            public Builder error(String error) { this.error = error; return this; }

            public PillarHealth build() {
                return new PillarHealth(name, status, latencyMs, url, error);
            }
        }
    }
}
