package com.example.streamusserver.controller;

import com.example.streamusserver.model.UserProfile;
import com.example.streamusserver.repository.UserProfileRepository;
import com.example.streamusserver.security.JwtUtil;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/games/bottle")
public class BottleGameController {

    private static final long SEAT_TIMEOUT_MS = 12_000L;

    private final UserProfileRepository userProfileRepository;
    private final JwtUtil jwtUtil;

    // РџРѕС‚РѕРєРѕР±РµР·РѕРїР°СЃРЅРѕРµ С…СЂР°РЅРёР»РёС‰Рµ РјРµСЃС‚ СЃС‚РѕР»Р° (0..7)
    private final Map<Integer, Map<String, Object>> seats = new ConcurrentHashMap<>();

    private void evictInactivePlayers(Long activeAccountId) {
        long now = System.currentTimeMillis();
        seats.entrySet().removeIf(entry -> {
            Map<String, Object> seat = entry.getValue();
            if (activeAccountId != null && activeAccountId.equals(seat.get("accountId"))) {
                seat.put("lastSeenMs", now);
                return false;
            }
            Object lastSeenObj = seat.get("lastSeenMs");
            long lastSeen = (lastSeenObj instanceof Number) ? ((Number) lastSeenObj).longValue() : 0L;
            return (now - lastSeen) > SEAT_TIMEOUT_MS;
        });
    }

    @PostMapping("/join")
    public ResponseEntity<Map<String, Object>> joinTable(
            @RequestParam("accountId") Long accountId,
            @RequestParam("accessToken") String accessToken) {

        if (accessToken == null || !jwtUtil.isTokenValid(accessToken)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("error", true, "message", "Invalid token"));
        }

        UserProfile user = userProfileRepository.findById(accountId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found"));

        String tokenUsername = jwtUtil.extractUsername(accessToken);
        if (!user.getUsername().equals(tokenUsername)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(Map.of("error", true, "message", "Access denied"));
        }

        evictInactivePlayers(accountId);

        // РС‰РµРј, РЅРµ Р·Р°РЅСЏР» Р»Рё РёРіСЂРѕРє СѓР¶Рµ РјРµСЃС‚Рѕ, РёР»Рё Р±РµСЂС‘Рј РїРµСЂРІРѕРµ СЃРІРѕР±РѕРґРЅРѕРµ (0..7)
        int mySeat = -1;
        for (int i = 0; i < 8; i++) {
            Map<String, Object> seat = seats.get(i);
            if (seat != null && accountId.equals(seat.get("accountId"))) {
                mySeat = i;
                break;
            }
            if (seat == null && mySeat == -1) {
                mySeat = i;
            }
        }
        if (mySeat == -1) {
            return ResponseEntity.badRequest()
                    .body(Map.of("error", true, "message", "РЎС‚РѕР» Р·Р°РїРѕР»РЅРµРЅ"));
        }

        Map<String, Object> playerData = new HashMap<>();
        playerData.put("seatIndex", mySeat);
        playerData.put("accountId", user.getId());
        playerData.put("username", user.getUsername());
        playerData.put("photoUrl", user.getPhotoUrl() != null ? user.getPhotoUrl() : "");
        playerData.put("balance", 10);
        playerData.put("lastSeenMs", System.currentTimeMillis());
        seats.put(mySeat, playerData);

        return ResponseEntity.ok(Map.of(
                "error", false,
                "mySeatIndex", mySeat,
                "myProfile", playerData,
                "seats", new ArrayList<>(seats.values())
        ));
    }

    @GetMapping("/state")
    public ResponseEntity<Map<String, Object>> getTableState(
            @RequestParam(value = "accountId", required = false) Long accountId) {
        evictInactivePlayers(accountId);
        return ResponseEntity.ok(Map.of(
                "error", false,
                "seats", new ArrayList<>(seats.values())
        ));
    }

    @PostMapping("/leave")
    public ResponseEntity<Map<String, Object>> leaveTable(@RequestParam("accountId") Long accountId) {
        seats.entrySet().removeIf(e -> accountId.equals(e.getValue().get("accountId")));
        return ResponseEntity.ok(Map.of("error", false));
    }
}