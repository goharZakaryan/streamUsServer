package com.example.streamusserver.dto.response;

import com.example.streamusserver.model.Story;

import java.time.LocalDateTime;

public class StoryResponseDto {
    private Long id;
    private Long userId;
    private String mediaUrl;
    private String mediaType;
    private String createdAt;

    public StoryResponseDto(Story story) {
        this.id = story.getId();
        this.userId = story.getUserId();
        this.mediaUrl = story.getMediaUrl();
        this.mediaType = story.getMediaType().name();
        this.createdAt = story.getCreatedAt().toString();
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getUserId() {
        return userId;
    }

    public void setUserId(Long userId) {
        this.userId = userId;
    }

    public String getMediaUrl() {
        return mediaUrl;
    }

    public void setMediaUrl(String mediaUrl) {
        this.mediaUrl = mediaUrl;
    }

    public String getMediaType() {
        return mediaType;
    }

    public void setMediaType(String mediaType) {
        this.mediaType = mediaType;
    }

    public String getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(String createdAt) {
        this.createdAt = createdAt;
    }
}
