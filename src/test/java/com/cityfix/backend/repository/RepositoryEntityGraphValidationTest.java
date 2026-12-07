package com.cityfix.backend.repository;

import jakarta.persistence.Entity;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.AnnotatedBeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.ResolvableType;
import org.springframework.core.type.filter.AssignableTypeFilter;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class RepositoryEntityGraphValidationTest {

    @Test
    @DisplayName("allRepositoryEntityGraphs_mustMatchRepositoryDomainEntityAndValidAttributePaths")
    void allRepositoryEntityGraphs_mustMatchRepositoryDomainEntityAndValidAttributePaths() throws Exception {
        ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false) {
            @Override
            protected boolean isCandidateComponent(AnnotatedBeanDefinition beanDefinition) {
                return beanDefinition.getMetadata().isInterface();
            }
        };
        scanner.addIncludeFilter(new AssignableTypeFilter(Repository.class));

        List<Class<?>> repositoryInterfaces = new ArrayList<>();
        for (var bd : scanner.findCandidateComponents("com.cityfix.backend.repository")) {
            Class<?> repoClass = Class.forName(bd.getBeanClassName());
            if (Repository.class.isAssignableFrom(repoClass)) {
                repositoryInterfaces.add(repoClass);
            }
        }

        assertThat(repositoryInterfaces).isNotEmpty();

        List<String> violations = new ArrayList<>();
        for (Class<?> repoClass : repositoryInterfaces) {
            Class<?> domainType = ResolvableType.forClass(repoClass)
                    .as(Repository.class)
                    .getGeneric(0)
                    .resolve();
            if (domainType == null) {
                continue;
            }

            for (Method method : repoClass.getDeclaredMethods()) {
                EntityGraph entityGraph = method.getAnnotation(EntityGraph.class);
                if (entityGraph == null) {
                    continue;
                }

                Class<?> elementReturnType = resolveReturnedEntityType(method);
                if (elementReturnType != null
                        && elementReturnType.isAnnotationPresent(Entity.class)
                        && !domainType.isAssignableFrom(elementReturnType)) {
                    violations.add(repoClass.getSimpleName() + "." + method.getName()
                            + " has @EntityGraph on repository domain [" + domainType.getSimpleName()
                            + "] but returns entity [" + elementReturnType.getSimpleName() + "]");
                }

                for (String path : entityGraph.attributePaths()) {
                    String pathError = validateAttributePath(domainType, path);
                    if (pathError != null) {
                        violations.add(repoClass.getSimpleName() + "." + method.getName()
                                + " -> @EntityGraph attributePath '" + path + "' invalid on "
                                + domainType.getSimpleName() + ": " + pathError);
                    }
                }
            }
        }

        assertThat(violations)
                .as("All @EntityGraph annotations must target valid attributes on their repository domain entity")
                .isEmpty();
    }

    @Test
    @DisplayName("ticketStepAndUserDepartmentQueries_avoidCrossEntityGraphAndUseSafeFetchJoins")
    void ticketStepAndUserDepartmentQueries_avoidCrossEntityGraphAndUseSafeFetchJoins() throws Exception {
        Method deptTickets = TicketStepRepository.class.getMethod(
                "findDistinctTicketsByDepartmentAndStatusIn", UUID.class, List.class, Pageable.class);
        Method staffStatusTickets = TicketStepRepository.class.getMethod(
                "findDistinctTicketsByAssigneeUserIdAndStatusIn", UUID.class, List.class, Pageable.class);
        Method staffAllTickets = TicketStepRepository.class.getMethod(
                "findDistinctTicketsByAssigneeUserId", UUID.class, Pageable.class);

        for (Method m : List.of(deptTickets, staffStatusTickets, staffAllTickets)) {
            assertThat(m.getAnnotation(EntityGraph.class)).isNull();
            Query q = m.getAnnotation(Query.class);
            assertThat(q).isNotNull();
            assertThat(q.value()).contains("LEFT JOIN FETCH t.user u");
            assertThat(q.countQuery()).isNotBlank().doesNotContain("FETCH");
        }

        Method staffByDept = UserDepartmentRepository.class.getMethod(
                "findStaffByDepartmentIdAndStatus", UUID.class, com.cityfix.backend.model.enums.UserStatus.class);
        Method staffByDepts = UserDepartmentRepository.class.getMethod(
                "findStaffByDepartmentIdsAndStatus", Collection.class, com.cityfix.backend.model.enums.UserStatus.class);
        Method managersByDepts = UserDepartmentRepository.class.getMethod(
                "findManagersByDepartmentIdsAndStatus", Collection.class, com.cityfix.backend.model.enums.UserStatus.class);

        for (Method m : List.of(staffByDept, staffByDepts, managersByDepts)) {
            assertThat(m.getAnnotation(EntityGraph.class)).isNull();
            Query q = m.getAnnotation(Query.class);
            assertThat(q).isNotNull();
            assertThat(q.value())
                    .contains("SELECT u FROM User u")
                    .contains("JOIN FETCH u.userProfile up")
                    .contains("JOIN FETCH up.role r")
                    .contains("LEFT JOIN FETCH u.userAddress");
        }
    }

    private Class<?> resolveReturnedEntityType(Method method) {
        ResolvableType returnType = ResolvableType.forMethodReturnType(method);
        Class<?> raw = returnType.resolve();
        if (raw == null) {
            return null;
        }
        if (Page.class.isAssignableFrom(raw)
                || Collection.class.isAssignableFrom(raw)
                || Optional.class.isAssignableFrom(raw)) {
            return returnType.getGeneric(0).resolve();
        }
        return raw;
    }

    private String validateAttributePath(Class<?> rootType, String path) {
        String[] segments = path.split("\\.");
        Class<?> currentType = rootType;
        for (String segment : segments) {
            Field field = findFieldRecursive(currentType, segment);
            if (field == null) {
                return "missing attribute '" + segment + "' on " + currentType.getSimpleName();
            }
            Class<?> fieldType = field.getType();
            if (Collection.class.isAssignableFrom(fieldType)) {
                Class<?> elementType = ResolvableType.forField(field).getGeneric(0).resolve();
                if (elementType == null) {
                    return "cannot resolve collection element type for '" + segment + "'";
                }
                currentType = elementType;
            } else {
                currentType = fieldType;
            }
        }
        return null;
    }

    private Field findFieldRecursive(Class<?> type, String name) {
        Class<?> cursor = type;
        while (cursor != null && cursor != Object.class) {
            try {
                return cursor.getDeclaredField(name);
            } catch (NoSuchFieldException ignored) {
                cursor = cursor.getSuperclass();
            }
        }
        return null;
    }
}
