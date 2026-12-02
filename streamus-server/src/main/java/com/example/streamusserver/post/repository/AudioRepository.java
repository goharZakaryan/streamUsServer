package com.example.streamusserver.post.repository;

import com.example.streamusserver.post.model.Audio;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface AudioRepository extends JpaRepository<Audio, Long> {
    List<Audio> findAllByUserProfileId(Long userId);

    List<Audio> findBySelectedAudioFileNameContainingIgnoreCase(String query, Pageable pageable);

    void deleteAllByUserProfileId(Long userProfileId);
    void deleteAllByMediaId(Long mediaId);
}
