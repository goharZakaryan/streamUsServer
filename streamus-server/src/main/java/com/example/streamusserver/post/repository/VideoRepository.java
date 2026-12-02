package com.example.streamusserver.post.repository;

import com.example.streamusserver.post.model.Video;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface VideoRepository extends JpaRepository<Video, Long> {
    Optional<Video> findByPostId(Long mediaId);
    void deleteByPostId(Long mediaId);
}
