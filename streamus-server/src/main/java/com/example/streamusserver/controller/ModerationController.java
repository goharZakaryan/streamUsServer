package com.example.streamusserver.controller;

import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

@Slf4j
@RestController
@RequestMapping("/api/v1")
public class ModerationController {

    // Потокобезопасное хранилище блокировок в памяти (не требует изменения PostgreSQL).
    // Ключ: ID того, кто заблокировал -> Значение: Set из ID заблокированных пользователей.
    private static final Map<Long, Set<Long>> BLOCKED_USERS = new ConcurrentHashMap<>();

    /**
     * Эндпоинт для METHOD_PROFILE_REPORT из ChatFragment.java
     */
    @PostMapping("/profile/report")
    public ResponseEntity<Object> reportProfileOrMessage(
            @RequestParam("accountId") Long accountId,
            @RequestParam("accessToken") String accessToken,
            @RequestParam("profileId") Long targetProfileId,
            @RequestParam(value = "reason", defaultValue = "0") Integer reason,
            @RequestParam(value = "description", defaultValue = "") String description
    ) {
        log.warn("[UGC_REPORT] От пользователя ID={} на пользователя ID={} | Причина={} | Детали: {}",
                accountId, targetProfileId, reason, description);

        return ResponseEntity.ok(Map.of(
                "error", false,
                "error_code", 0
        ));
    }

    /**
     * Эндпоинт для METHOD_BLACKLIST_ADD из ChatFragment.java
     */
    @PostMapping("/blacklist/add")
    public ResponseEntity<Object> blockUser(
            @RequestParam("accountId") Long accountId,
            @RequestParam("accessToken") String accessToken,
            @RequestParam("profileId") Long targetProfileId
    ) {
        BLOCKED_USERS
                .computeIfAbsent(accountId, k -> ConcurrentHashMap.newKeySet())
                .add(targetProfileId);

        log.info("[UGC_BLOCK] Пользователь ID={} заблокировал пользователя ID={}", accountId, targetProfileId);

        return ResponseEntity.ok(Map.of(
                "error", false,
                "error_code", 0
        ));
    }

    /**
     * Вспомогательный метод для проверки блокировки в ChatController
     */
    public static boolean isBlockedBetween(Long userA, Long userB) {
        if (userA == null || userB == null) return false;
        boolean aBlockedB = BLOCKED_USERS.getOrDefault(userA, Set.of()).contains(userB);
        boolean bBlockedA = BLOCKED_USERS.getOrDefault(userB, Set.of()).contains(userA);
        return aBlockedB || bBlockedA;
    }
}