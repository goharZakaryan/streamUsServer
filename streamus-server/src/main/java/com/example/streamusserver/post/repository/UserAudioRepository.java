package com.example.streamusserver.post.repository;

import com.example.streamusserver.model.UserProfile;
import com.example.streamusserver.post.model.Audio;
import com.example.streamusserver.post.model.UserAudio;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface UserAudioRepository extends JpaRepository<UserAudio, Long> {
    Optional<UserAudio> findByUserAndAudio(UserProfile userProfile, Audio audio);

    List<UserAudio> findByUserAndFavoriteTrue(UserProfile user);

    void deleteUserAudioByAudio(Audio audio);

    long countByAudioAndFavoriteTrue(Audio audio);

    boolean existsByUserAndAudioAndFavoriteTrue(UserProfile user, Audio audio);

    @Query("""
    SELECT COALESCE(COUNT(DISTINCT ua.id), 0)
    FROM UserAudio ua
    JOIN ua.audio a
    LEFT JOIN a.userProfile up
    LEFT JOIN a.media m
    LEFT JOIN m.post p
    LEFT JOIN p.account acc
    WHERE ua.favorite = true
      AND (up.id = :userId OR acc.id = :userId)
""")
    int countTotalAudioLikesByUserId(@Param("userId") Long userId);
}
