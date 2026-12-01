package com.example.streamusserver.controller;

import com.example.streamusserver.model.UserBlock;
import com.example.streamusserver.repository.UserBlockRepository;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/profile")
public class UserBlockController {

    private final UserBlockRepository userBlockRepository;

    public UserBlockController(UserBlockRepository userBlockRepository) {
        this.userBlockRepository = userBlockRepository;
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
}