package com.cityfix.backend.repository;

import com.cityfix.backend.model.entity.Department;
import com.cityfix.backend.model.entity.User;
import com.cityfix.backend.model.entity.UserDepartment;
import com.cityfix.backend.model.enums.UserStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@Repository
public interface UserDepartmentRepository extends JpaRepository<UserDepartment, UUID> {

    List<UserDepartment> findByUserUserId(UUID userId);

    List<UserDepartment> findByDepartmentDepartmentId(UUID departmentId);

    boolean existsByUserUserIdAndDepartmentDepartmentId(UUID userId, UUID departmentId);

    @Modifying
    @Query("DELETE FROM UserDepartment ud WHERE ud.user.userId = :userId")
    void deleteByUserUserId(@Param("userId") UUID userId);

    @Modifying
    @Query("DELETE FROM UserDepartment ud WHERE ud.user.userId = :userId AND ud.department.departmentId = :departmentId")
    void deleteByUserUserIdAndDepartmentDepartmentId(@Param("userId") UUID userId, @Param("departmentId") UUID departmentId);

    @Query("SELECT ud.department FROM UserDepartment ud WHERE ud.user.userId = :userId AND ud.department.isDeleted = false")
    List<Department> findDepartmentsByUserId(@Param("userId") UUID userId);

    @Query("SELECT ud FROM UserDepartment ud JOIN FETCH ud.department d WHERE ud.user.userId IN :userIds AND d.isDeleted = false")
    List<UserDepartment> findActiveMappingsWithDepartmentByUserIdIn(@Param("userIds") Collection<UUID> userIds);

    @Query("SELECT ud.department.departmentId, COUNT(ud) FROM UserDepartment ud WHERE ud.department.departmentId IN :departmentIds AND ud.user.isDeleted = false GROUP BY ud.department.departmentId")
    List<Object[]> countActiveOfficersByDepartmentIdIn(@Param("departmentIds") Collection<UUID> departmentIds);

    @Query("""
        SELECT u FROM User u
        JOIN FETCH u.userProfile up
        JOIN FETCH up.role r
        LEFT JOIN FETCH u.userAddress
        WHERE UPPER(r.roleName) = 'STAFF'
          AND u.status = :status
          AND u.isDeleted = false
          AND EXISTS (
              SELECT 1 FROM UserDepartment ud
              WHERE ud.user = u
                AND ud.department.departmentId = :departmentId
          )
        ORDER BY u.createdAt ASC, u.userId ASC
        """)
    List<User> findStaffByDepartmentIdAndStatus(@Param("departmentId") UUID departmentId, @Param("status") UserStatus status);

    default List<User> findActiveStaffByDepartmentId(UUID departmentId) {
        return findStaffByDepartmentIdAndStatus(departmentId, UserStatus.ACTIVE);
    }

    @Query("""
        SELECT u FROM User u
        JOIN FETCH u.userProfile up
        JOIN FETCH up.role r
        LEFT JOIN FETCH u.userAddress
        WHERE UPPER(r.roleName) = 'STAFF'
          AND u.status = :status
          AND u.isDeleted = false
          AND EXISTS (
              SELECT 1 FROM UserDepartment ud
              WHERE ud.user = u
                AND ud.department.departmentId IN :departmentIds
                AND ud.department.isDeleted = false
          )
        """)
    List<User> findStaffByDepartmentIdsAndStatus(@Param("departmentIds") Collection<UUID> departmentIds, @Param("status") UserStatus status);

    default List<User> findActiveStaffByDepartmentIds(Collection<UUID> departmentIds) {
        return findStaffByDepartmentIdsAndStatus(departmentIds, UserStatus.ACTIVE);
    }

    @Query("SELECT DISTINCT ud.user.userId FROM UserDepartment ud WHERE ud.user.userId IN :userIds AND ud.department.isDeleted = false")
    Set<UUID> findUserIdsWithDepartment(@Param("userIds") Collection<UUID> userIds);

    @Query("SELECT ud FROM UserDepartment ud JOIN FETCH ud.user u JOIN FETCH u.userProfile up JOIN FETCH up.role WHERE ud.department.departmentId = :departmentId AND u.isDeleted = false ORDER BY ud.createdAt ASC")
    List<UserDepartment> findDepartmentUsersWithRole(@Param("departmentId") UUID departmentId);

    @Query("SELECT ud FROM UserDepartment ud JOIN FETCH ud.user u JOIN FETCH u.userProfile up JOIN FETCH up.role WHERE ud.department.departmentId IN :departmentIds AND u.isDeleted = false ORDER BY ud.createdAt ASC")
    List<UserDepartment> findDepartmentUsersWithRoleByDepartmentIdIn(@Param("departmentIds") Collection<UUID> departmentIds);

    @Query("""
        SELECT u FROM User u
        JOIN FETCH u.userProfile up
        JOIN FETCH up.role r
        LEFT JOIN FETCH u.userAddress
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

    @Query("""
        SELECT COUNT(DISTINCT ud.user.userId) FROM UserDepartment ud
        JOIN ud.user u
        JOIN u.userProfile up
        JOIN up.role r
        WHERE ud.department.departmentId = :departmentId
          AND UPPER(r.roleName) = 'STAFF'
          AND u.status = :status
          AND u.isDeleted = false
        """)
    long countStaffByDepartmentIdAndStatus(@Param("departmentId") UUID departmentId, @Param("status") UserStatus status);

    default long countActiveStaffByDepartmentId(UUID departmentId) {
        return countStaffByDepartmentIdAndStatus(departmentId, UserStatus.ACTIVE);
    }

    @Query("""
        SELECT COUNT(DISTINCT ud.user.userId) FROM UserDepartment ud
        JOIN ud.user u
        JOIN u.userProfile up
        JOIN up.role r
        WHERE ud.department.departmentId = :departmentId
          AND UPPER(r.roleName) = 'STAFF'
          AND u.status = :status
          AND u.isDeleted = false
          AND (:excludeUserId IS NULL OR u.userId <> :excludeUserId)
        """)
    long countStaffByDepartmentIdAndStatusExcludingUser(
            @Param("departmentId") UUID departmentId,
            @Param("status") UserStatus status,
            @Param("excludeUserId") UUID excludeUserId
    );

    default long countActiveStaffByDepartmentIdExcludingUser(UUID departmentId, UUID excludeUserId) {
        return countStaffByDepartmentIdAndStatusExcludingUser(departmentId, UserStatus.ACTIVE, excludeUserId);
    }
}
