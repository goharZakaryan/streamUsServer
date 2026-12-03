package com.example.streamusserver.repository;

import com.example.streamusserver.model.UserProfile;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.Set;

public interface UserProfileRepository extends JpaRepository<UserProfile, Long> {
    UserProfile findByUsernameAndPassword(String usernameA, String passwordA);

    @Query("SELECT p.friends FROM UserProfile p WHERE p.id = :profileId")
    Set<UserProfile> findFriendsByProfileId(@Param("profileId") Long profileId);

    List<UserProfile> findAll();

    Optional<UserProfile> findByUsername(String username);

    List<UserProfile> findByUsernameContainingIgnoreCaseOrFullnameContainingIgnoreCase(
            String username,
            String fullname,
            Pageable pageable
    );

    // Поиск по строке с исключением заблокированных (в обе стороны)
    @Query("""
        SELECT u FROM UserProfile u
        WHERE (LOWER(u.username) LIKE LOWER(CONCAT('%', :query, '%'))
           OR LOWER(u.fullname) LIKE LOWER(CONCAT('%', :query, '%')))
          AND u.id <> :currentUserId
          AND u.id NOT IN (
              SELECT b.blockedId FROM UserBlock b WHERE b.blockerId = :currentUserId
          )
          AND u.id NOT IN (
              SELECT b.blockerId FROM UserBlock b WHERE b.blockedId = :currentUserId
          )
    """)
    List<UserProfile> searchAvailableProfiles(
            @Param("query") String query,
            @Param("currentUserId") Long currentUserId,
            Pageable pageable
    );

    // Предзагрузка (preload) списка аккаунтов без заблокированных
    @Query("""
        SELECT u FROM UserProfile u
        WHERE u.id <> :currentUserId
          AND u.id NOT IN (
              SELECT b.blockedId FROM UserBlock b WHERE b.blockerId = :currentUserId
          )
          AND u.id NOT IN (
              SELECT b.blockerId FROM UserBlock b WHERE b.blockedId = :currentUserId
          )
    """)
    List<UserProfile> preloadAvailableProfiles(
            @Param("currentUserId") Long currentUserId,
            Pageable pageable
    );

    boolean existsByUsernameIgnoreCase(String username);
    boolean existsByUsernameIgnoreCaseAndIdNot(String username, Long id);

    boolean existsByEmailIgnoreCaseAndIdNot(String email, Long id);
}
