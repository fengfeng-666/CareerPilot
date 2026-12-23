package com.careerpilot;

import com.careerpilot.controller.*;
import com.careerpilot.repository.*;
import com.careerpilot.service.*;
import java.lang.reflect.Field;
import java.lang.reflect.Parameter;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.stereotype.Service;
import org.springframework.web.bind.annotation.RestController;

import static org.junit.jupiter.api.Assertions.*;

class ArchitectureLayerTest {
    private static final List<Class<?>> CONTROLLERS = List.of(
            AuthController.class,
            ResumeController.class,
            ResumeImportController.class,
            ModelConfigController.class,
            AnalysisController.class,
            InternalAiController.class
    );

    private static final List<Class<?>> SERVICES = List.of(
            AuthService.class,
            IdempotencyService.class,
            ResumeService.class,
            ResumeImportService.class,
            ModelConfigService.class,
            AnalysisService.class
    );

    private static final List<Class<?>> REPOSITORIES = List.of(
            UserRepository.class,
            IdempotencyRepository.class,
            ResumeRepository.class,
            ResumeImportRepository.class,
            ModelConfigRepository.class,
            AnalysisRepository.class
    );

    @Test
    void controllersOnlyDependOnServicesAndNeverTouchJdbcOrRepositories() {
        for (Class<?> controller : CONTROLLERS) {
            assertTrue(controller.isAnnotationPresent(RestController.class),
                    controller.getSimpleName() + " must be annotated with @RestController");
            for (Field field : controller.getDeclaredFields()) {
                assertNotEquals(JdbcTemplate.class, field.getType(),
                        controller.getSimpleName() + " must not depend on JdbcTemplate");
                assertFalse(field.getType().getName().startsWith("com.careerpilot.repository."),
                        controller.getSimpleName() + " must not depend directly on Repository layer");
            }
            for (var ctor : controller.getDeclaredConstructors()) {
                for (Parameter p : ctor.getParameters()) {
                    assertNotEquals(JdbcTemplate.class, p.getType());
                    assertFalse(p.getType().getName().startsWith("com.careerpilot.repository."));
                }
            }
        }
    }

    @Test
    void servicesNeverInjectJdbcTemplateDirectly() {
        for (Class<?> service : SERVICES) {
            assertTrue(service.isAnnotationPresent(Service.class),
                    service.getSimpleName() + " must be annotated with @Service");
            for (Field field : service.getDeclaredFields()) {
                assertNotEquals(JdbcTemplate.class, field.getType(),
                        service.getSimpleName() + " must access DB via Repository layer, not JdbcTemplate");
            }
            for (var ctor : service.getDeclaredConstructors()) {
                for (Parameter p : ctor.getParameters()) {
                    assertNotEquals(JdbcTemplate.class, p.getType());
                }
            }
        }
    }

    @Test
    void repositoriesAreProperlyAnnotatedAndIsolated() {
        for (Class<?> repo : REPOSITORIES) {
            assertTrue(repo.isAnnotationPresent(Repository.class),
                    repo.getSimpleName() + " must be annotated with @Repository");
            for (Field field : repo.getDeclaredFields()) {
                assertFalse(field.getType().getName().startsWith("com.careerpilot.controller."),
                        repo.getSimpleName() + " must not depend on Controller layer");
                assertFalse(field.getType().getName().startsWith("com.careerpilot.service."),
                        repo.getSimpleName() + " must not depend on Service layer");
            }
        }
    }
}
