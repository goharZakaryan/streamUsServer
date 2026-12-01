package com.example.streamusserver.post.dto.response;

public class AudioItemResponseDto {
    private Long id;
    private String audioUrl;
    private String selectedAudioFileName;
    private String duration;
    private Long authorId;
    private String authorName;
    private String authorAvatarUrl;
    private int likesCount;
    private boolean liked;

    public long getLikesCount() { return likesCount; }
    public void setLikesCount(long likesCount) { this.likesCount = (int) likesCount; }
    public boolean isLiked() { return liked; }
    public void setLiked(boolean liked) { this.liked = liked; }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getAudioUrl() {
        return audioUrl;
    }

    public void setAudioUrl(String audioUrl) {
        this.audioUrl = audioUrl;
    }

    public String getSelectedAudioFileName() {
        return selectedAudioFileName;
    }

    public void setSelectedAudioFileName(String selectedAudioFileName) {
        this.selectedAudioFileName = selectedAudioFileName;
    }

    public String getDuration() {
        return duration;
    }

    public void setDuration(String duration) {
        this.duration = duration;
    }

    public Long getAuthorId() {
        return authorId;
    }

    public void setAuthorId(Long authorId) {
        this.authorId = authorId;
    }

    public String getAuthorName() {
        return authorName;
    }

    public void setAuthorName(String authorName) {
        this.authorName = authorName;
    }

    public String getAuthorAvatarUrl() {
        return authorAvatarUrl;
    }

    public void setAuthorAvatarUrl(String authorAvatarUrl) {
        this.authorAvatarUrl = authorAvatarUrl;
    }
}
