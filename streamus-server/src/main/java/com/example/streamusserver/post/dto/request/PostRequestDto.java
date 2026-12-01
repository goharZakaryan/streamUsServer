package com.example.streamusserver.post.dto.request;

import com.example.streamusserver.post.model.MediaItem;

import java.util.List;

public class PostRequestDto {
    private long accountId;
    private String accessToken;
    private long groupId;
    private long postId;
    private long rePostId;
    private int postMode;
    private String postText;
    private String postImg;
    private String postArea;
    private String postCountry;
    private String postCity;
    private double postLat;
    private double postLng;
    private int feeling;
    private List<MediaItem> mediaItems;
    private String videoImgUrl;
    private String videoUrl;
    private int isAnonymous;

    private int allowComments = 1;

    public int getIsAnonymous() {
        return isAnonymous;
    }

    public void setIsAnonymous(int isAnonymous) {
        this.isAnonymous = isAnonymous;
    }

    public int getAllowComments() {
        return allowComments;
    }

    public void setAllowComments(int allowComments) {
        this.allowComments = allowComments;
    }


    public long getAccountId() {
        return accountId;
    }

    public void setAccountId(long accountId) {
        this.accountId = accountId;
    }

    public String getAccessToken() {
        return accessToken;
    }

    public void setAccessToken(String accessToken) {
        this.accessToken = accessToken;
    }

    public long getGroupId() {
        return groupId;
    }

    public void setGroupId(long groupId) {
        this.groupId = groupId;
    }

    public long getPostId() {
        return postId;
    }

    public void setPostId(long postId) {
        this.postId = postId;
    }

    public long getRePostId() {
        return rePostId;
    }

    public void setRePostId(long rePostId) {
        this.rePostId = rePostId;
    }

    public int getPostMode() {
        return postMode;
    }

    public void setPostMode(int postMode) {
        this.postMode = postMode;
    }

    public String getPostText() {
        return postText;
    }

    public void setPostText(String postText) {
        this.postText = postText;
    }

    public String getPostImg() {
        return postImg;
    }

    public void setPostImg(String postImg) {
        this.postImg = postImg;
    }

    public String getPostArea() {
        return postArea;
    }

    public void setPostArea(String postArea) {
        this.postArea = postArea;
    }

    public String getPostCountry() {
        return postCountry;
    }

    public void setPostCountry(String postCountry) {
        this.postCountry = postCountry;
    }

    public String getPostCity() {
        return postCity;
    }

    public void setPostCity(String postCity) {
        this.postCity = postCity;
    }

    public double getPostLat() {
        return postLat;
    }

    public void setPostLat(double postLat) {
        this.postLat = postLat;
    }

    public double getPostLng() {
        return postLng;
    }

    public void setPostLng(double postLng) {
        this.postLng = postLng;
    }

    public int getFeeling() {
        return feeling;
    }

    public void setFeeling(int feeling) {
        this.feeling = feeling;
    }

    public List<MediaItem> getMediaItems() {
        return mediaItems;
    }

    public void setMediaItems(List< MediaItem> mediaItems ) {
        this.mediaItems = mediaItems;
    }

    public String getVideoImgUrl() {
        return videoImgUrl;
    }

    public void setVideoImgUrl(String videoImgUrl) {
        this.videoImgUrl = videoImgUrl;
    }

    public String getVideoUrl() {
        return videoUrl;
    }

    public void setVideoUrl(String videoUrl) {
        this.videoUrl = videoUrl;
    }
}


