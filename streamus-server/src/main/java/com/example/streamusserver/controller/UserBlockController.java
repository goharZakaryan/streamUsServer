package com.example.streamusserver.controller;

import com.example.streamusserver.model.UserBlock;
import com.example.streamusserver.model.UserProfile;
import com.example.streamusserver.repository.UserBlockRepository;
import com.example.streamusserver.repository.UserProfileRepository;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/v1/profile")
public class UserBlockController {

    private final UserBlockRepository userBlockRepository;
    private final UserProfileRepository userProfileRepository;

    public UserBlockController(
            UserBlockRepository userBlockRepository,
            UserProfileRepository userProfileRepository
    ) {
        this.userBlockRepository = userBlockRepository;
        this.userProfileRepository = userProfileRepository;
    }

    @PostMapping("/block")
    public ResponseEntity<Void> blockUser(
            @RequestParam Long blockerId,
            @RequestParam Long blockedId
    ) {
        if (!blockerId.equals(blockedId)
                && !userBlockRepository.existsByBlockerIdAndBlockedId(blockerId, blockedId)) {
            userBlockRepository.save(new UserBlock(blockerId, blockedId));
        }
        return ResponseEntity.ok().build();
    }

    @DeleteMapping("/block")
    public ResponseEntity<Void> unblockUser(
            @RequestParam Long blockerId,
            @RequestParam Long blockedId
    ) {
        userBlockRepository.deleteByBlockerIdAndBlockedId(blockerId, blockedId);
        return ResponseEntity.ok().build();
    }

    @GetMapping("/isBlocked")
    public ResponseEntity<Boolean> checkIsBlocked(
            @RequestParam Long blockerId,
            @RequestParam Long blockedId
    ) {
        boolean blocked = userBlockRepository.existsByBlockerIdAndBlockedId(blockerId, blockedId);
        return ResponseEntity.ok(blocked);
    }

    @GetMapping("/blocked")
    public ResponseEntity<?> getBlockedUsers(
            @RequestParam Long userId
    ) {
        List<Long> blockedIds = userBlockRepository.findBlockedIdsByBlockerId(userId);
        if (blockedIds.isEmpty()) {
            return ResponseEntity.ok(Collections.emptyList());
        }

        Map<Long, UserProfile> profilesById = userProfileRepository.findAllById(blockedIds).stream()
                .collect(Collectors.toMap(UserProfile::getId, Function.identity()));

        List result = blockedIds.stream()
                .map(profilesById::get)
                .filter(Objects::nonNull)
                .map(profile -> {
                    Map<String, Object> dto = new LinkedHashMap<>();
                    dto.put("id", profile.getId());
                    dto.put("username", profile.getUsername() != null ? profile.getUsername() : "");
                    dto.put("fullname", profile.getFullname() != null ? profile.getFullname() : "");
                    String photo = profile.getPhotoUrl() != null ? profile.getPhotoUrl() : "";
                    dto.put("photoUrl", photo);
                    dto.put("lowPhotoUrl", photo);
                    dto.put("normalPhotoUrl", photo);
                    dto.put("verify", 0);
                    return dto;
                })
                .collect(Collectors.toList());

        return ResponseEntity.ok(result);
    }
}