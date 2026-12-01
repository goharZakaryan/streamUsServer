package com.example.streamusserver.repository;

import com.example.streamusserver.model.UserBlock;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Repository
public interface UserBlockRepository extends JpaRepository<UserBlock, Long> {

    boolean existsByBlockerIdAndBlockedId(Long blockerId, Long blockedId);

    @Transactional
    void deleteByBlockerIdAndBlockedId(Long blockerId, Long blockedId);

    @Query("""
        SELECT b.blockedId FROM UserBlock b WHERE b.blockerId = :userId
        UNION
        SELECT b.blockerId FROM UserBlock b WHERE b.blockedId = :userId
    """)
    List<Long> findAllBlockedUserIds(@Param("userId") Long userId);

    @Query("SELECT b.blockedId FROM UserBlock b WHERE b.blockerId = :blockerId ORDER BY b.createdAt DESC")
    List<Long> findBlockedIdsByBlockerId(@Param("blockerId") Long blockerId);
}
