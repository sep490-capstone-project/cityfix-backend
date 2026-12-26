package com.cityfix.backend.repository;

import com.cityfix.backend.model.entity.User;
import com.cityfix.backend.model.enums.UserStatus;
import com.cityfix.backend.repository.projection.SmartDispatchCandidateProjection;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface UserRepository extends JpaRepository<User, UUID> {

    @EntityGraph(attributePaths = {"userProfile", "userProfile.role", "userAddress"})
    User findUserByEmailAndIsDeletedFalse(String email);

    @EntityGraph(attributePaths = {"userProfile", "userProfile.role", "userAddress"})
    Optional<User> findByEmail(String email);

    @EntityGraph(attributePaths = {"userProfile", "userProfile.role", "userAddress", "userDepartments", "userDepartments.department"})
    Optional<User> findByEmailAndIsDeletedFalse(String email);

    @EntityGraph(attributePaths = {"userProfile", "userProfile.role", "userAddress", "userDepartments", "userDepartments.department"})
    Optional<User> findByUserIdAndIsDeletedFalse(UUID id);

    @EntityGraph(attributePaths = {"userProfile", "userProfile.role", "userAddress"})
    List<User> findAllByIsDeletedFalse();

    @EntityGraph(attributePaths = {"userProfile", "userProfile.role", "userAddress"})
    @Query("SELECT u FROM User u JOIN u.userProfile up WHERE up.phoneNumber = :phoneNumber")
    Optional<User> findByPhoneNumber(@Param("phoneNumber") String phoneNumber);

    @EntityGraph(attributePaths = {"userProfile", "userProfile.role", "userAddress"})
    @Query("SELECT u FROM User u JOIN u.userProfile up WHERE up.phoneNumber = :phoneNumber AND u.isDeleted = false")
    Optional<User> findByPhoneNumberAndIsDeletedFalse(@Param("phoneNumber") String phoneNumber);

    @EntityGraph(attributePaths = {"userProfile", "userProfile.role", "userAddress"})
    @Query("""
        SELECT u FROM User u
        WHERE u.isDeleted = false
          AND EXISTS (
              SELECT 1 FROM UserDepartment ud
              WHERE ud.user = u
                AND ud.department.departmentId = :departmentId
                AND ud.department.isDeleted = false
          )
        ORDER BY u.createdAt ASC, u.userId ASC
        LIMIT 1
        """)
    Optional<User> findFirstByDepartmentDepartmentIdAndIsDeletedFalse(@Param("departmentId") UUID departmentId);

    @EntityGraph(attributePaths = {"userProfile", "userProfile.role", "userAddress"})
    @Query("""
        SELECT u FROM User u
        JOIN u.userProfile up
        JOIN up.role r
        WHERE UPPER(r.roleName) = 'STAFF'
          AND u.status = :status
          AND u.isDeleted = false
          AND EXISTS (
              SELECT 1 FROM UserDepartment ud
              WHERE ud.user = u
                AND ud.department.departmentId = :departmentId
                AND ud.department.isDeleted = false
          )
        ORDER BY u.createdAt ASC, u.userId ASC
        LIMIT 1
        """)
    Optional<User> findRepresentativeStaffByDepartmentIdAndStatus(@Param("departmentId") UUID departmentId, @Param("status") UserStatus status);

    default Optional<User> findRepresentativeStaffByDepartmentId(UUID departmentId) {
        return findRepresentativeStaffByDepartmentIdAndStatus(departmentId, UserStatus.ACTIVE);
    }

    @EntityGraph(attributePaths = {"userProfile", "userProfile.role", "userAddress"})
    @Query("""
        SELECT u FROM User u
        JOIN u.userProfile up
        JOIN up.role r
        WHERE UPPER(r.roleName) = 'STAFF'
          AND u.status = :status
          AND u.isDeleted = false
          AND EXISTS (
              SELECT 1 FROM UserDepartment ud
              WHERE ud.user = u
                AND ud.department.departmentId = :departmentId
                AND ud.department.isDeleted = false
          )
        ORDER BY u.createdAt ASC, u.userId ASC
        """)
    List<User> findStaffByDepartmentIdAndStatus(@Param("departmentId") UUID departmentId, @Param("status") UserStatus status);

    default List<User> findActiveStaffByDepartmentId(UUID departmentId) {
        return findStaffByDepartmentIdAndStatus(departmentId, UserStatus.ACTIVE);
    }

    @EntityGraph(attributePaths = {"userProfile", "userProfile.role", "userAddress"})
    @Query("""
        SELECT DISTINCT u FROM User u
        JOIN u.userProfile up
        JOIN up.role r
        WHERE UPPER(r.roleName) = 'STAFF'
          AND u.status = :status
          AND u.isDeleted = false
        ORDER BY u.createdAt ASC, u.userId ASC
        """)
    List<User> findAllStaffByStatus(@Param("status") UserStatus status);

    default List<User> findAllActiveStaff() {
        return findAllStaffByStatus(UserStatus.ACTIVE);
    }

    @EntityGraph(attributePaths = {"userProfile", "userProfile.role", "userAddress"})
    @Query("""
        SELECT DISTINCT u FROM User u
        JOIN u.userProfile up
        JOIN up.role r
        WHERE UPPER(r.roleName) = 'MANAGER'
          AND u.status = :status
          AND u.isDeleted = false
          AND EXISTS (
              SELECT 1 FROM UserDepartment ud
              WHERE ud.user = u
                AND ud.department.departmentId IN :departmentIds
                AND ud.department.isDeleted = false
          )
        """)
    List<User> findManagersByDepartmentIdsAndStatus(@Param("departmentIds") Collection<UUID> departmentIds, @Param("status") UserStatus status);

    default List<User> findActiveManagersByDepartmentIds(Collection<UUID> departmentIds) {
        return findManagersByDepartmentIdsAndStatus(departmentIds, UserStatus.ACTIVE);
    }

    @EntityGraph(attributePaths = {"userProfile", "userProfile.role", "userAddress"})
    @Query("SELECT DISTINCT u FROM User u JOIN u.userProfile up JOIN up.role r WHERE UPPER(r.roleName) = 'MANAGER' AND u.status = :status AND u.isDeleted = false")
    List<User> findManagersByStatus(@Param("status") UserStatus status);

    default List<User> findActiveManagers() {
        return findManagersByStatus(UserStatus.ACTIVE);
    }

    @Query("""
        SELECT DISTINCT u FROM User u
        JOIN FETCH u.userProfile up
        JOIN FETCH up.role r
        JOIN FETCH u.userAddress ua
        WHERE UPPER(r.roleName) = 'RESIDENT'
          AND u.status = :status
          AND u.isDeleted = false
          AND ua.ward IS NOT NULL
          AND TRIM(ua.ward) <> ''
        """)
    List<User> findResidentsWithWardByStatus(@Param("status") UserStatus status);

    default List<User> findActiveResidentsWithWard() {
        return findResidentsWithWardByStatus(UserStatus.ACTIVE);
    }

    @Query(value = """
        SELECT candidate.user_id
        FROM (
            SELECT ua.user_id
            FROM user_address ua
            WHERE :hasWard = true
              AND LOWER(TRIM(ua.ward)) IN (:wardCandidates)
              AND (
                  :province = ''
                  OR LOWER(ua.province) LIKE LOWER(CONCAT('%', :province, '%'))
              )

            UNION

            SELECT uta.user_id
            FROM user_temporary_address uta
            WHERE :hasWard = true
              AND uta.updated_at >= :cutoffTime
              AND uta.ward IS NOT NULL
              AND LOWER(TRIM(uta.ward)) IN (:wardCandidates)
              AND (
                  :province = ''
                  OR uta.province IS NULL
                  OR LOWER(uta.province) LIKE LOWER(CONCAT('%', :province, '%'))
              )

            UNION

            SELECT uta.user_id
            FROM user_temporary_address uta
            WHERE :hasCoordinates = true
              AND uta.updated_at >= :cutoffTime
              AND ST_DWithin(
                    uta.location,
                    ST_SetSRID(ST_MakePoint(:sosLng, :sosLat), 4326)::geography,
                    :radiusMeters
                  )
        ) candidate
        INNER JOIN user_account u ON u.user_id = candidate.user_id
        INNER JOIN user_profile up ON up.user_id = u.user_id
        INNER JOIN role r ON r.role_id = up.role_id
        WHERE u.status = 'ACTIVE'
          AND u.is_deleted = false
          AND UPPER(r.role_name) = 'RESIDENT'
        """, nativeQuery = true)
    List<UUID> findSosTargetResidentIds(
            @Param("hasWard") boolean hasWard,
            @Param("wardCandidates") Collection<String> wardCandidates,
            @Param("province") String province,
            @Param("hasCoordinates") boolean hasCoordinates,
            @Param("sosLat") double sosLat,
            @Param("sosLng") double sosLng,
            @Param("radiusMeters") double radiusMeters,
            @Param("cutoffTime") java.time.LocalDateTime cutoffTime
    );

    @Query("SELECT u.status, COUNT(u) FROM User u WHERE u.isDeleted = false GROUP BY u.status")
    List<Object[]> countUsersGroupByStatus();

    @Query("SELECT UPPER(r.roleName), COUNT(u) FROM User u JOIN u.userProfile up JOIN up.role r WHERE u.isDeleted = false GROUP BY UPPER(r.roleName)")
    List<Object[]> countUsersGroupByRole();

    @Query(value = """
        SELECT u.user_id AS userId,
               up.full_name AS fullName,
               u.email AS email,
               up.is_available AS isAvailable,
               COALESCE(staff_load.active_steps_count, 0) AS activeStepsCount,
               COALESCE(staff_load.monthly_completed_steps_count, 0) AS monthlyCompletedStepsCount,
               COALESCE(up.completed_tasks_count, 0) AS completedTasksCount,
               CASE WHEN up.last_login_location IS NOT NULL THEN ST_Y(up.last_login_location) ELSE NULL END AS lastLoginLatitude,
               CASE WHEN up.last_login_location IS NOT NULL THEN ST_X(up.last_login_location) ELSE NULL END AS lastLoginLongitude,
               CASE
                   WHEN :hasLocation = true AND up.last_login_location IS NOT NULL
                   THEN ST_Distance(
                       up.last_login_location::geography,
                       ST_SetSRID(ST_MakePoint(:ticketLng, :ticketLat), 4326)::geography
                   )
                   ELSE NULL
               END AS distanceMeters
        FROM user_account u
        INNER JOIN user_profile up ON up.user_id = u.user_id
        INNER JOIN role r ON r.role_id = up.role_id
        LEFT JOIN (
            SELECT ts.assignee_id,
                   COUNT(*) FILTER (
                       WHERE ts.assignment_status IN ('ASSIGNED', 'IN_PROGRESS')
                         AND t.status NOT IN ('CANCELLED', 'REJECTED', 'COMPLETED')
                   )::int AS active_steps_count,
                   COUNT(*) FILTER (
                       WHERE ts.assignment_status IN ('RESOLVED', 'COMPLETED')
                         AND COALESCE(ts.completed_at, ts.updated_at) >= :monthStart
                         AND COALESCE(ts.completed_at, ts.updated_at) < :nextMonthStart
                   )::int AS monthly_completed_steps_count
            FROM ticket_step ts
            INNER JOIN ticket t ON t.ticket_id = ts.ticket_id
            WHERE ts.is_deleted = false
              AND ts.assignee_id IS NOT NULL
            GROUP BY ts.assignee_id
        ) staff_load ON staff_load.assignee_id = u.user_id
        WHERE u.is_deleted = false
          AND u.status = 'ACTIVE'
          AND UPPER(TRIM(r.role_name)) IN ('STAFF', 'ROLE_STAFF')
          AND up.is_available = true
          AND EXISTS (
              SELECT 1
              FROM user_department ud
              INNER JOIN department d ON d.department_id = ud.department_id
              WHERE ud.user_id = u.user_id
                AND ud.department_id = :departmentId
                AND d.is_deleted = false
          )
          AND (
              :filterBySpecialty = false
              OR EXISTS (
                  SELECT 1
                  FROM staff_specialty ss
                  INNER JOIN specialty sp ON sp.specialty_id = ss.specialty_id
                  WHERE ss.staff_id = u.user_id
                    AND ss.specialty_id = :requiredSpecialtyId
                    AND sp.is_active = true
                    AND sp.is_deleted = false
              )
          )
          AND (
              :hasExcludedStaff = false
              OR u.user_id NOT IN (:excludedStaffIds)
          )
        ORDER BY COALESCE(staff_load.active_steps_count, 0) ASC,
                 COALESCE(staff_load.monthly_completed_steps_count, 0) ASC,
                 CASE
                     WHEN :hasLocation = true AND up.last_login_location IS NOT NULL
                     THEN ST_Distance(
                         up.last_login_location::geography,
                         ST_SetSRID(ST_MakePoint(:ticketLng, :ticketLat), 4326)::geography
                     )
                     ELSE NULL
                 END ASC NULLS LAST,
                 u.created_at ASC,
                 u.user_id ASC
        LIMIT :limit
        """, nativeQuery = true)
    List<SmartDispatchCandidateProjection> findSmartDispatchCandidates(
            @Param("departmentId") UUID departmentId,
            @Param("filterBySpecialty") boolean filterBySpecialty,
            @Param("requiredSpecialtyId") UUID requiredSpecialtyId,
            @Param("hasExcludedStaff") boolean hasExcludedStaff,
            @Param("excludedStaffIds") Collection<UUID> excludedStaffIds,
            @Param("hasLocation") boolean hasLocation,
            @Param("ticketLat") double ticketLat,
            @Param("ticketLng") double ticketLng,
            @Param("monthStart") LocalDateTime monthStart,
            @Param("nextMonthStart") LocalDateTime nextMonthStart,
            @Param("limit") int limit
    );

    @Query(value = """
        SELECT u.user_id AS userId,
               up.full_name AS fullName,
               u.email AS email,
               up.is_available AS isAvailable,
               COALESCE(staff_load.active_steps_count, 0) AS activeStepsCount,
               COALESCE(staff_load.monthly_completed_steps_count, 0) AS monthlyCompletedStepsCount,
               COALESCE(up.completed_tasks_count, 0) AS completedTasksCount,
               CASE WHEN up.last_login_location IS NOT NULL THEN ST_Y(up.last_login_location) ELSE NULL END AS lastLoginLatitude,
               CASE WHEN up.last_login_location IS NOT NULL THEN ST_X(up.last_login_location) ELSE NULL END AS lastLoginLongitude,
               CASE
                   WHEN :hasLocation = true AND up.last_login_location IS NOT NULL
                   THEN ST_Distance(
                       up.last_login_location::geography,
                       ST_SetSRID(ST_MakePoint(:ticketLng, :ticketLat), 4326)::geography
                   )
                   ELSE NULL
               END AS distanceMeters
        FROM user_account u
        INNER JOIN user_profile up ON up.user_id = u.user_id
        INNER JOIN role r ON r.role_id = up.role_id
        INNER JOIN (
            SELECT ts.assignee_id,
                   COUNT(*) FILTER (
                       WHERE ts.assignment_status IN ('ASSIGNED', 'IN_PROGRESS')
                         AND t.status NOT IN ('CANCELLED', 'REJECTED', 'COMPLETED')
                   )::int AS active_steps_count,
                   COUNT(*) FILTER (
                       WHERE ts.assignment_status IN ('RESOLVED', 'COMPLETED')
                         AND COALESCE(ts.completed_at, ts.updated_at) >= :monthStart
                         AND COALESCE(ts.completed_at, ts.updated_at) < :nextMonthStart
                   )::int AS monthly_completed_steps_count
            FROM ticket_step ts
            INNER JOIN ticket t ON t.ticket_id = ts.ticket_id
            WHERE ts.is_deleted = false
              AND ts.assignee_id IS NOT NULL
            GROUP BY ts.assignee_id
        ) staff_load ON staff_load.assignee_id = u.user_id
        WHERE u.is_deleted = false
          AND u.status = 'ACTIVE'
          AND UPPER(TRIM(r.role_name)) IN ('STAFF', 'ROLE_STAFF')
          AND up.is_available = false
          AND COALESCE(staff_load.active_steps_count, 0) > 0
          AND EXISTS (
              SELECT 1
              FROM user_department ud
              INNER JOIN department d ON d.department_id = ud.department_id
              WHERE ud.user_id = u.user_id
                AND ud.department_id = :departmentId
                AND d.is_deleted = false
          )
          AND (
              :filterBySpecialty = false
              OR EXISTS (
                  SELECT 1
                  FROM staff_specialty ss
                  INNER JOIN specialty sp ON sp.specialty_id = ss.specialty_id
                  WHERE ss.staff_id = u.user_id
                    AND ss.specialty_id = :requiredSpecialtyId
                    AND sp.is_active = true
                    AND sp.is_deleted = false
              )
          )
          AND (
              :hasExcludedStaff = false
              OR u.user_id NOT IN (:excludedStaffIds)
          )
        ORDER BY u.created_at ASC, u.user_id ASC
        """, nativeQuery = true)
    List<SmartDispatchCandidateProjection> findBusySmartDispatchCandidates(
            @Param("departmentId") UUID departmentId,
            @Param("filterBySpecialty") boolean filterBySpecialty,
            @Param("requiredSpecialtyId") UUID requiredSpecialtyId,
            @Param("hasExcludedStaff") boolean hasExcludedStaff,
            @Param("excludedStaffIds") Collection<UUID> excludedStaffIds,
            @Param("hasLocation") boolean hasLocation,
            @Param("ticketLat") double ticketLat,
            @Param("ticketLng") double ticketLng,
            @Param("monthStart") LocalDateTime monthStart,
            @Param("nextMonthStart") LocalDateTime nextMonthStart
    );

    @Query(value = "SELECT user_id FROM user_account WHERE user_id = :userId FOR UPDATE", nativeQuery = true)
    Optional<UUID> lockUserRowById(@Param("userId") UUID userId);
}
