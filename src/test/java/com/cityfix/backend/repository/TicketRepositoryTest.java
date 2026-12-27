package com.cityfix.backend.repository;

import com.cityfix.backend.model.enums.Priority;
import com.cityfix.backend.model.enums.TicketStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;

import java.lang.reflect.Method;
import java.util.Collection;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class TicketRepositoryTest {

    @Test
    @DisplayName("findInitiatedTicketsByDepartmentIds_queryAndCountQuery_haveBalancedParenthesesAndNormalizedLocationMatching")
    void findInitiatedTicketsByDepartmentIds_queryAndCountQuery_haveBalancedParenthesesAndNormalizedLocationMatching() throws Exception {
        Method method = TicketRepository.class.getMethod(
                "findInitiatedTicketsByDepartmentIds",
                Collection.class,
                Collection.class,
                Pageable.class
        );
        Query queryAnnotation = method.getAnnotation(Query.class);
        assertThat(queryAnnotation).isNotNull();

        assertBalancedParentheses(queryAnnotation.value());
        assertBalancedParentheses(queryAnnotation.countQuery());
        assertThat(queryAnnotation.value()).contains("ta.managementLevel IN :allowedManagementLevels");
        assertThat(queryAnnotation.countQuery()).contains("ta.managementLevel IN :allowedManagementLevels");

        assertContainsNormalizedRoutingRuleMatchers(queryAnnotation.value());
        assertContainsNormalizedRoutingRuleMatchers(queryAnnotation.countQuery());
    }

    @Test
    @DisplayName("findTicketsByDepartmentAndCriteria_queryAndCountQuery_haveBalancedParenthesesAndNormalizedLocationMatching")
    void findTicketsByDepartmentAndCriteria_queryAndCountQuery_haveBalancedParenthesesAndNormalizedLocationMatching() throws Exception {
        Method method = TicketRepository.class.getMethod(
                "findTicketsByDepartmentAndCriteria",
                UUID.class,
                Priority.class,
                TicketStatus.class,
                Collection.class,
                Pageable.class
        );
        Query queryAnnotation = method.getAnnotation(Query.class);
        assertThat(queryAnnotation).isNotNull();

        assertBalancedParentheses(queryAnnotation.value());
        assertBalancedParentheses(queryAnnotation.countQuery());
        assertThat(queryAnnotation.value()).contains("ta.managementLevel IN :allowedManagementLevels");
        assertThat(queryAnnotation.countQuery()).contains("ta.managementLevel IN :allowedManagementLevels");

        assertContainsNormalizedRoutingRuleMatchers(queryAnnotation.value());
        assertContainsNormalizedRoutingRuleMatchers(queryAnnotation.countQuery());
    }

    @Test
    @DisplayName("jpqlNormalizedLocationLogic_matchesAbbreviatedAndFullPrefixAddresses")
    void jpqlNormalizedLocationLogic_matchesAbbreviatedAndFullPrefixAddresses() {
        String ticketAddress = "12 Lê Lợi, P. Bến Nghé, TP. Hồ Chí Minh";

        String normalizedProvince = simulateJpqlProvinceNormalization("Thành phố Hồ Chí Minh");
        String normalizedWard = simulateJpqlWardNormalization("Phường Bến Nghé");

        assertThat(normalizedProvince).isEqualTo("hồ chí minh");
        assertThat(normalizedWard).isEqualTo("bến nghé");
        assertThat(ticketAddress.toLowerCase())
                .contains(normalizedProvince)
                .contains(normalizedWard);

        // Vice-versa: RoutingRule has abbreviated prefix, Ticket address has full prefix
        String fullTicketAddress = "45 Nguyễn Huệ, Phường Bến Nghé, Thành phố Hồ Chí Minh";
        String normalizedAbbrevProvince = simulateJpqlProvinceNormalization("TP. Hồ Chí Minh");
        String normalizedAbbrevWard = simulateJpqlWardNormalization("P. Bến Nghé");

        assertThat(normalizedAbbrevProvince).isEqualTo("hồ chí minh");
        assertThat(normalizedAbbrevWard).isEqualTo("bến nghé");
        assertThat(fullTicketAddress.toLowerCase())
                .contains(normalizedAbbrevProvince)
                .contains(normalizedAbbrevWard);

        // Non-matching ward must not match
        String otherWardNormalized = simulateJpqlWardNormalization("Phường Bến Thành");
        assertThat(ticketAddress.toLowerCase()).doesNotContain(otherWardNormalized);
    }

    @Test
    @DisplayName("refactoredQueries_joinTicketLocationAndTicketAssessmentAndUserDepartment")
    void refactoredQueries_joinTicketLocationAndTicketAssessmentAndUserDepartment() throws Exception {
        Method duplicateMethod = TicketRepository.class.getMethod("findDuplicateTickets", Double.class, Double.class, UUID.class);
        String duplicateSql = duplicateMethod.getAnnotation(Query.class).value();
        assertThat(duplicateSql).contains("JOIN ticket_location tl ON tl.ticket_id = t.ticket_id");
        assertThat(duplicateSql).contains("tl.location");
        assertThat(duplicateSql).contains("tl.address");

        Method recurringCountMethod = TicketRepository.class.getMethod(
                "countRecurringCompletedTickets", Double.class, Double.class, Collection.class, UUID.class);
        assertThat(recurringCountMethod.getAnnotation(Query.class).value())
                .contains("JOIN ticket_location tl ON tl.ticket_id = t.ticket_id");

        Method sosWardMethod = TicketRepository.class.getMethod(
                "findLifeThreateningTicketsByWard", String.class, String.class, String.class, Collection.class, Pageable.class);
        String sosWardJpql = sosWardMethod.getAnnotation(Query.class).value();
        assertThat(sosWardJpql)
                .contains("LEFT JOIN t.ticketLocation tl")
                .contains("LEFT JOIN t.ticketAssessment ta")
                .contains("ta.isLifeThreatening = true")
                .contains("tl.location");

        Method resolvedDeptMethod = TicketRepository.class.getMethod(
                "findResolvedTicketsWithAllStepsResolvedByDepartmentIds", Collection.class, Collection.class, Pageable.class);
        String resolvedDeptJpql = resolvedDeptMethod.getAnnotation(Query.class).value();
        assertThat(resolvedDeptJpql)
                .contains("UserDepartment ud")
                .contains("ta.managementLevel IN :allowedManagementLevels")
                .doesNotContain("ts.assignee.department");
    }

    @Test
    @DisplayName("findTopUpvotedTicketIdsByWard_hasBalancedJpqlNoEntityGraphAndUsesLeftJoinWithHybridPostGis")
    void findTopUpvotedTicketIdsByWard_hasBalancedJpqlNoEntityGraphAndUsesLeftJoinWithHybridPostGis() throws Exception {
        Method method = TicketRepository.class.getMethod(
                "findTopUpvotedTicketIdsByWard",
                String.class,
                String.class,
                String.class,
                Collection.class,
                Pageable.class
        );
        Query queryAnnotation = method.getAnnotation(Query.class);
        assertThat(queryAnnotation).isNotNull();
        // Đảm bảo không gắn @EntityGraph để tránh HHH90003004 (in-memory pagination) và MultipleBagFetchException
        assertThat(method.getAnnotation(org.springframework.data.jpa.repository.EntityGraph.class)).isNull();

        String jpql = queryAnnotation.value();
        assertBalancedParentheses(jpql);
        assertThat(jpql)
                .contains("LEFT JOIN t.ticketLocation tl")
                .contains("LEFT JOIN TicketVote tv ON tv.ticket = t")
                .contains("WHERE t.status IN :statuses")
                .contains("function('ST_Contains', ab.geom, tl.location) = true")
                .contains("GROUP BY t.ticketId, t.createdAt")
                .contains("ORDER BY COUNT(tv.voteId) DESC, t.createdAt DESC, t.ticketId DESC")
                .doesNotContain("HAVING");
    }

    @Test
    @DisplayName("lockTicketRowById_usesNativeForUpdateWithoutEntityGraphOrJpaLock")
    void lockTicketRowById_usesNativeForUpdateWithoutEntityGraphOrJpaLock() throws Exception {
        Method method = TicketRepository.class.getMethod("lockTicketRowById", UUID.class);
        Query queryAnnotation = method.getAnnotation(Query.class);
        assertThat(queryAnnotation).isNotNull();
        assertThat(queryAnnotation.nativeQuery()).isTrue();
        assertThat(queryAnnotation.value())
                .isEqualTo("SELECT ticket_id FROM ticket WHERE ticket_id = :ticketId FOR UPDATE");
        assertThat(method.getAnnotation(org.springframework.data.jpa.repository.EntityGraph.class)).isNull();
        assertThat(method.getAnnotation(org.springframework.data.jpa.repository.Lock.class)).isNull();
    }

    private void assertBalancedParentheses(String jpql) {
        assertThat(jpql).isNotBlank();
        int depth = 0;
        boolean inSingleQuotes = false;
        for (int i = 0; i < jpql.length(); i++) {
            char c = jpql.charAt(i);
            if (c == '\'') {
                inSingleQuotes = !inSingleQuotes;
            } else if (!inSingleQuotes) {
                if (c == '(') {
                    depth++;
                } else if (c == ')') {
                    depth--;
                    assertThat(depth)
                            .as("Unexpected closing parenthesis at index %d in JPQL:\n%s", i, jpql)
                            .isGreaterThanOrEqualTo(0);
                }
            }
        }
        assertThat(inSingleQuotes).as("Unclosed single quote in JPQL").isFalse();
        assertThat(depth).as("Unbalanced parentheses in JPQL:\n%s", jpql).isZero();
    }

    private void assertContainsNormalizedRoutingRuleMatchers(String jpql) {
        assertThat(jpql)
                .contains("TRIM(REPLACE(REPLACE(REPLACE(REPLACE(LOWER(TRIM(rr.province)), 'thành phố ', ''), 'tỉnh ', ''), 'tp.', ''), 'tp ', ''))")
                .contains("TRIM(REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(LOWER(TRIM(rr.ward)), 'phường ', ''), 'thị trấn ', ''), 'xã ', ''), 'p.', ''), 'tt.', ''))");
    }

    private String simulateJpqlProvinceNormalization(String rawProvince) {
        return rawProvince.trim().toLowerCase()
                .replace("thành phố ", "")
                .replace("tỉnh ", "")
                .replace("tp.", "")
                .replace("tp ", "")
                .trim();
    }

    private String simulateJpqlWardNormalization(String rawWard) {
        return rawWard.trim().toLowerCase()
                .replace("phường ", "")
                .replace("thị trấn ", "")
                .replace("xã ", "")
                .replace("p.", "")
                .replace("tt.", "")
                .trim();
    }

    @Test
    @DisplayName("findLifeThreateningTicketIdsByHomeOrTempLocation_usesGroupBySingleColumnAndPostGis")
    void findLifeThreateningTicketIdsByHomeOrTempLocation_usesGroupBySingleColumnAndPostGis() throws Exception {
        Method method = TicketRepository.class.getMethod(
                "findLifeThreateningTicketIdsByHomeOrTempLocation",
                boolean.class, String.class, Collection.class, String.class,
                boolean.class, String.class, Collection.class, String.class,
                boolean.class, double.class, double.class, double.class,
                Collection.class, Pageable.class
        );
        Query query = method.getAnnotation(Query.class);
        assertThat(query).isNotNull();
        assertThat(query.nativeQuery()).isTrue();
        assertBalancedParentheses(query.value());
        assertBalancedParentheses(query.countQuery());
        assertThat(query.value())
                .contains("SELECT t.ticket_id")
                .contains("GROUP BY t.ticket_id, t.created_at")
                .contains("ST_DWithin")
                .contains("ST_Contains");
        assertThat(query.countQuery()).contains("SELECT COUNT(DISTINCT t.ticket_id)");
    }

    @Test
    @DisplayName("findSosTargetResidentIds_usesUnionCutoffTimeAndPostGisWithoutExcludeUserId")
    void findSosTargetResidentIds_usesUnionCutoffTimeAndPostGisWithoutExcludeUserId() throws Exception {
        Method method = UserRepository.class.getMethod(
                "findSosTargetResidentIds",
                boolean.class, Collection.class, String.class,
                boolean.class, double.class, double.class, double.class,
                java.time.LocalDateTime.class
        );
        Query query = method.getAnnotation(Query.class);
        assertThat(query).isNotNull();
        assertThat(query.nativeQuery()).isTrue();
        assertBalancedParentheses(query.value());
        assertThat(query.value())
                .contains("UNION")
                .contains(":cutoffTime")
                .contains("ST_DWithin")
                .contains("LOWER(TRIM(ua.ward)) IN (:wardCandidates)")
                .contains("LOWER(TRIM(uta.ward)) IN (:wardCandidates)")
                .doesNotContain("make_interval")
                .doesNotContain("excludeUserId");
    }

    @Test
    @DisplayName("findOtherTicketsWithoutRoutingRule_hasBalancedJpqlCountQueryAndNoCollectionEntityGraph")
    void findOtherTicketsWithoutRoutingRule_hasBalancedJpqlCountQueryAndNoCollectionEntityGraph() throws Exception {
        Method method = TicketRepository.class.getMethod(
                "findOtherTicketsWithoutRoutingRule",
                TicketStatus.class,
                Pageable.class
        );
        Query query = method.getAnnotation(Query.class);
        assertThat(query).isNotNull();
        assertThat(query.nativeQuery()).isFalse();
        assertBalancedParentheses(query.value());
        assertBalancedParentheses(query.countQuery());
        assertThat(query.value())
                .contains("TicketStatus.CANCELLED")
                .contains("IN ('khác', 'sự cố khác', 'khac', 'other')")
                .contains("OR NOT EXISTS (")
                .contains("FROM RoutingRule rr, TicketSubCategory tsc2");
        assertThat(query.countQuery())
                .contains("SELECT COUNT(t) FROM Ticket t")
                .contains("OR NOT EXISTS (");

        org.springframework.data.jpa.repository.EntityGraph eg =
                method.getAnnotation(org.springframework.data.jpa.repository.EntityGraph.class);
        assertThat(eg).isNotNull();
        assertThat(eg.attributePaths())
                .doesNotContain("subCategories")
                .doesNotContain("steps")
                .doesNotContain("images");
    }

    @Test
    @DisplayName("routingRuleRepository_findAllSpecificationPageable_hasEntityGraphForDepartmentAndCategory")
    void routingRuleRepository_findAllSpecificationPageable_hasEntityGraphForDepartmentAndCategory() throws Exception {
        Method method = RoutingRuleRepository.class.getMethod(
                "findAll",
                org.springframework.data.jpa.domain.Specification.class,
                Pageable.class
        );
        org.springframework.data.jpa.repository.EntityGraph eg =
                method.getAnnotation(org.springframework.data.jpa.repository.EntityGraph.class);
        assertThat(eg).isNotNull();
        assertThat(eg.attributePaths()).containsExactlyInAnyOrder("department", "category", "zone");
    }

    @Test
    @DisplayName("countTicketDashboardMetrics_usesSingleAggregateFilterNativeQuery")
    void countTicketDashboardMetrics_usesSingleAggregateFilterNativeQuery() throws Exception {
        Method method = TicketRepository.class.getMethod(
                "countTicketDashboardMetrics",
                java.time.LocalDateTime.class,
                Collection.class,
                Collection.class
        );
        Query query = method.getAnnotation(Query.class);
        assertThat(query).isNotNull();
        assertThat(query.nativeQuery()).isTrue();
        assertBalancedParentheses(query.value());
        assertThat(query.value()).contains("FILTER (WHERE");
    }
}

