package com.example.streamusserver.controller;

import com.example.streamusserver.dto.MediaItemDTO;
import com.example.streamusserver.dto.guests.GuestsRequest;
import com.example.streamusserver.dto.guests.GuestsResponse;
import com.example.streamusserver.dto.reduest.StoryRequestDto;
import com.example.streamusserver.dto.reduest.StoryViewersRequestDto;
import com.example.streamusserver.dto.response.StoryResponseDto;
import com.example.streamusserver.dto.response.StoryViewResponseDTO;
import com.example.streamusserver.model.Story;
import com.example.streamusserver.model.StoryGroup;
import com.example.streamusserver.model.StoryView;
import com.example.streamusserver.service.StoryService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

@RestController
@RequestMapping("/api/v1/stories")
public class StoryController {

    @Autowired
    private StoryService storyService;

    @PostMapping("/create")
    public ResponseEntity<Story> createStory(
            @RequestParam("userId") Long userId,
            @RequestParam("storyType") String storyType,
            @RequestParam("media") MultipartFile mediaFile
    ) {

        try {
            Story story = storyService.createStory(userId,storyType, mediaFile);
            return ResponseEntity.ok(story);
        } catch (Exception e) {
            return ResponseEntity.badRequest().build();
        }
    }

    @GetMapping("/feed/{userId}")
    public ResponseEntity<List<StoryGroup>> getStoriesFeed(
            @PathVariable Long userId,
            @RequestParam(required = false) List<Long> followingIds) {

        List<StoryGroup> stories = storyService.getStoriesForUser(userId, followingIds);
        return ResponseEntity.ok(stories);
    }



    @DeleteMapping("/{storyId}")
    public ResponseEntity<Void> deleteStory(
            @PathVariable(name = "storyId") Long storyId,
            @RequestParam Long userId) {

        storyService.deleteStory(storyId, userId);
        return ResponseEntity.ok().build();
    }
    @PostMapping("/{storyId}/view")
    public ResponseEntity<Void> viewStory(
            @PathVariable Long storyId,
            @RequestParam Long viewerId) {
        storyService.viewStory(storyId, viewerId);
        return ResponseEntity.ok().build();
    }

    @GetMapping("/{storyId}/viewers")
    public ResponseEntity<List<StoryViewResponseDTO>> getStoryViewers(
            @PathVariable Long storyId,
            @RequestParam Long ownerId) {
        List<StoryViewResponseDTO> viewers = storyService.getStoryViewers(storyId, ownerId);
        return ResponseEntity.ok(viewers);
    }
    @PostMapping("/viewers")
    public ResponseEntity<GuestsResponse> getGuests(@RequestBody StoryViewersRequestDto request) {
        return ResponseEntity.ok(storyService.getViewers(request));
    }
    @GetMapping()
    public ResponseEntity<List<StoryResponseDto>> loadMedia(@RequestParam("id") Long id) {
        try {
            return ResponseEntity.ok(storyService.findByUserId(id));
        } catch (Exception e) {
            e.printStackTrace();
            // Return a meaningful error code (e.g., HTTP 500)
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(null);
        }
    }
}
