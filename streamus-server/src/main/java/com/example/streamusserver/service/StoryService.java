package com.example.streamusserver.service;

import com.example.streamusserver.dto.guests.GuestsResponse;
import com.example.streamusserver.dto.reduest.StoryViewersRequestDto;
import com.example.streamusserver.dto.response.StoryResponseDto;
import com.example.streamusserver.dto.response.StoryViewResponseDTO;
import com.example.streamusserver.model.Story;
import com.example.streamusserver.model.StoryGroup;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

public interface StoryService {

    void deleteStory(Long storyId, Long userId);

    List<StoryViewResponseDTO> getStoryViewers(Long storyId, Long ownerId);

    List<StoryResponseDto> findByUserId(Long userId);

    void viewStory(Long storyId, Long viewerId);

    Story findById(Long storyId);

    Story createStory(Long userId, String storyType, MultipartFile mediaFile);

    List<StoryGroup> getStoriesForUser(Long userId, List<Long> followingIds);

    GuestsResponse getViewers(StoryViewersRequestDto request);
}
