package com.example.streamusserver.post.repository;

import com.example.streamusserver.post.model.Post;
import com.example.streamusserver.post.model.enums.ImageType;
import com.example.streamusserver.post.model.enums.MediaType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface PostRepository extends JpaRepository<Post, Long> {
    List<Post> findByAccountId(Long userProfileId);

    List<Post> findAllByAccountId(Long accountId);

    @Query("""
        SELECT p FROM Post p
        WHERE p.id NOT IN (
            SELECT h.post.id FROM HidePost h WHERE h.user.id = :userId
        )
        AND p.account.id NOT IN (
            SELECT b.blockedId FROM UserBlock b WHERE b.blockerId = :userId
        )
        AND p.account.id NOT IN (
            SELECT b.blockerId FROM UserBlock b WHERE b.blockedId = :userId
        )
        ORDER BY p.createdAt DESC
    """)
    List<Post> findAllByOrderByCreatedAtDesc(@Param("userId") Long userId, Pageable pageable);

    @Query("""
        SELECT DISTINCT p FROM Post p
        WHERE p.id NOT IN (
            SELECT h.post.id FROM HidePost h WHERE h.user.id = :userId
        )
        AND p.account.id NOT IN (
            SELECT b.blockedId FROM UserBlock b WHERE b.blockerId = :userId
        )
        AND p.account.id NOT IN (
            SELECT b.blockerId FROM UserBlock b WHERE b.blockedId = :userId
        )
        AND NOT EXISTS (
            SELECT m FROM p.media m WHERE m.type = :musicType
        )
        ORDER BY p.createdAt DESC
    """)
    List<Post> findPostsWithoutMusic(
            @Param("userId") Long userId,
            @Param("musicType") MediaType musicType,
            Pageable pageable
    );

    @Query("""
        SELECT p FROM Post p
        WHERE p.id NOT IN (
            SELECT h.post.id FROM HidePost h WHERE h.user.id = :userId
        )
        AND p.account.id NOT IN (
            SELECT b.blockedId FROM UserBlock b WHERE b.blockerId = :userId
        )
        AND p.account.id NOT IN (
            SELECT b.blockerId FROM UserBlock b WHERE b.blockedId = :userId
        )
        ORDER BY p.createdAt DESC
    """)
    List<Post> findByIdLessThanOrderByCreatedAtDesc(@Param("userId") Long id, Pageable pageable);

    @Query("""
        SELECT DISTINCT p FROM Post p
        LEFT JOIN p.mediaItem mi
        WHERE (
            (p.videoUrl IS NOT NULL AND TRIM(p.videoUrl) <> '')
            OR (mi.videoUrl IS NOT NULL AND TRIM(mi.videoUrl) <> '')
            OR mi.type = :imageVideoType
            OR LOWER(COALESCE(mi.imageUrl, '')) LIKE '%.mp4'
            OR LOWER(COALESCE(mi.imageUrl, '')) LIKE '%.mov'
            OR LOWER(COALESCE(mi.imageUrl, '')) LIKE '%.mkv'
            OR LOWER(COALESCE(mi.imageUrl, '')) LIKE '%.webm'
            OR LOWER(COALESCE(mi.imageUrl, '')) LIKE '%.3gp'
        )
        AND (:userId IS NULL OR (
            p.account.id NOT IN (
                SELECT b.blockedId FROM UserBlock b WHERE b.blockerId = :userId
            )
            AND p.account.id NOT IN (
                SELECT b.blockerId FROM UserBlock b WHERE b.blockedId = :userId
            )
        ))
        AND (
            LOWER(COALESCE(p.postText, '')) LIKE LOWER(CONCAT('%', :query, '%'))
            OR LOWER(COALESCE(p.account.fullname, '')) LIKE LOWER(CONCAT('%', :query, '%'))
            OR LOWER(COALESCE(p.account.username, '')) LIKE LOWER(CONCAT('%', :query, '%'))
        )
        ORDER BY p.createdAt DESC
    """)
    List<Post> searchVideoPostsByText(
            @Param("query") String query,
            @Param("userId") Long userId,
            @Param("imageVideoType") ImageType imageVideoType,
            Pageable pageable
    );

    @Query("SELECT COALESCE(COUNT(l), 0) FROM Like l WHERE l.post.account.id = :userId")
    int countTotalLikesByUserId(@Param("userId") Long userId);

    @Query("SELECT p.id FROM Post p WHERE p.account.id = :userId OR p.fromUserId = :userId")
    List<Long> findAllPostIdsByUserId(@Param("userId") Long userId);
}

