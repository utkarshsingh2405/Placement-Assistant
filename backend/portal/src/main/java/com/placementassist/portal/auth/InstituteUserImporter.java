package com.placementassist.portal.auth;

import com.placementassist.institute.modules.integration.IntegrationController;
import com.placementassist.institute.modules.integration.dto.IntegrationUserDto;
import com.placementassist.shared.security.Role;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestClient;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * On boot, syncs any missing users from the Institute pillar into Portal.
 * Runs in-JVM when both pillars share the same application context, avoiding HTTP loopback calls.
 */
@Component
public class InstituteUserImporter {

    private static final Logger log = LoggerFactory.getLogger(InstituteUserImporter.class);
    private static final String DEFAULT_HASH = "$2a$10$8.UnVuG9HHgffUDAlk8qfOuVGkqRzgVymGe07xd00DMxs.AQubh4a";

    private final PortalUserRepository userRepository;
    private final ObjectProvider<IntegrationController> integrationControllerProvider;
    private final String instituteUrl;
    private final String instituteApiKey;
    private final boolean enabled;
    private volatile RestClient restClient;

    public InstituteUserImporter(
            PortalUserRepository userRepository,
            ObjectProvider<IntegrationController> integrationControllerProvider,
            @Value("${pillar.institute.url:http://localhost:8080}") String instituteUrl,
            @Value("${pillar.institute.api-key:}") String instituteApiKey,
            @Value("${portal.import-institute-users:true}") boolean enabled) {
        this.userRepository = userRepository;
        this.integrationControllerProvider = integrationControllerProvider;
        this.instituteUrl = instituteUrl;
        this.instituteApiKey = instituteApiKey;
        this.enabled = enabled;
    }

    @EventListener(ApplicationReadyEvent.class)
    @Transactional
    public void onApplicationReady() {
        if (!enabled) {
            return;
        }

        IntegrationController integrationController = integrationControllerProvider.getIfAvailable();
        if (integrationController != null) {
            syncInJvm(integrationController);
            return;
        }

        syncOverHttp();
    }

    private void syncInJvm(IntegrationController integrationController) {
        try {
            var response = integrationController.exportUsers();
            List<IntegrationUserDto> userList = response.getBody() != null ? response.getBody().getData() : null;
            if (userList == null || userList.isEmpty()) {
                return;
            }

            Set<String> existingEmails = new HashSet<>();
            userRepository.findAll().forEach(u -> {
                if (u.getEmail() != null) {
                    existingEmails.add(u.getEmail().toLowerCase().trim());
                }
            });

            List<PortalUser> toSave = new ArrayList<>();
            for (IntegrationUserDto u : userList) {
                if (u.email() == null) continue;
                String normalizedEmail = u.email().toLowerCase().trim();
                if (!existingEmails.contains(normalizedEmail)) {
                    toSave.add(PortalUser.builder()
                            .email(normalizedEmail)
                            .passwordHash(u.passwordHash() != null ? u.passwordHash() : DEFAULT_HASH)
                            .role(u.role() != null ? u.role() : Role.STUDENT)
                            .name(u.name() != null ? u.name() : normalizedEmail)
                            .rollNo(u.rollNo())
                            .active(true)
                            .build());
                    existingEmails.add(normalizedEmail);
                }
            }

            if (!toSave.isEmpty()) {
                userRepository.saveAll(toSave);
            }
            log.info("Institute user sync complete (in-JVM): {} new users imported into Portal.", toSave.size());
        } catch (Exception ex) {
            log.warn("In-JVM Institute user sync skipped: {}", ex.getMessage());
        }
    }

    private RestClient getRestClient() {
        RestClient client = this.restClient;
        if (client == null) {
            SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
            factory.setConnectTimeout(1500);
            factory.setReadTimeout(4000);
            client = RestClient.builder().requestFactory(factory).build();
            this.restClient = client;
        }
        return client;
    }

    private void syncOverHttp() {
        String base = instituteUrl.endsWith("/")
                ? instituteUrl.substring(0, instituteUrl.length() - 1)
                : instituteUrl;
        if (!base.endsWith("/institute")) {
            base = base + "/institute";
        }
        String url = base + "/api/integration/users/export";

        try {
            var response = getRestClient().get()
                    .uri(url)
                    .header("X-API-KEY", instituteApiKey)
                    .retrieve()
                    .body(new ParameterizedTypeReference<Map<String, Object>>() {});

            if (response != null && response.containsKey("data")) {
                @SuppressWarnings("unchecked")
                List<Map<String, Object>> userList = (List<Map<String, Object>>) response.get("data");
                if (userList != null && !userList.isEmpty()) {
                    Set<String> existingEmails = new HashSet<>();
                    userRepository.findAll().forEach(u -> {
                        if (u.getEmail() != null) existingEmails.add(u.getEmail().toLowerCase().trim());
                    });

                    List<PortalUser> toSave = new ArrayList<>();
                    for (Map<String, Object> u : userList) {
                        String email = (String) u.get("email");
                        if (email == null) continue;
                        String normalized = email.toLowerCase().trim();
                        if (!existingEmails.contains(normalized)) {
                            Role role = Role.STUDENT;
                            String roleStr = (String) u.get("role");
                            if (roleStr != null) {
                                try {
                                    role = Role.valueOf(roleStr.toUpperCase().trim());
                                } catch (IllegalArgumentException ignored) {}
                            }
                            toSave.add(PortalUser.builder()
                                    .email(normalized)
                                    .passwordHash(u.get("passwordHash") != null ? (String) u.get("passwordHash") : DEFAULT_HASH)
                                    .role(role)
                                    .name(u.get("name") != null ? (String) u.get("name") : normalized)
                                    .rollNo((String) u.get("rollNo"))
                                    .active(true)
                                    .build());
                            existingEmails.add(normalized);
                        }
                    }
                    if (!toSave.isEmpty()) {
                        userRepository.saveAll(toSave);
                    }
                    log.info("Institute user sync complete: {} new users imported into Portal.", toSave.size());
                }
            }
        } catch (Exception ex) {
            log.info("Institute service was not reachable during startup user sync ({}). Skipping initial import.", ex.getMessage());
        }
    }
}
