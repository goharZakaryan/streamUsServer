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
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/games/bottle")
public class BottleGameController {

    private static final long SEAT_TIMEOUT_MS = 12_000L;
    private static final long KISS_WINDOW_MS = 10_000L;

    private final UserProfileRepository userProfileRepository;
    private final JwtUtil jwtUtil;

    // РџРѕС‚РѕРєРѕР±РµР·РѕРїР°СЃРЅРѕРµ С…СЂР°РЅРёР»РёС‰Рµ РјРµСЃС‚ СЃС‚РѕР»Р° (0..7)
    private final Map<Integer, Map<String, Object>> seats = new ConcurrentHashMap<>();
    // РћС‚РІРµС‚С‹ РЅР° РїРѕС†РµР»СѓР№: "fromId_toId" -> true/false
    private final Map<String, Boolean> kissChoices = new ConcurrentHashMap<>();
    // Р’Р·Р°РёРјРЅС‹Рµ РїРѕС†РµР»СѓРё: "minId_maxId"
    private final Set<String> mutualKisses = ConcurrentHashMap.newKeySet();
    private final AtomicLong roundIdGenerator = new AtomicLong(1);
    private volatile Map<String, Object> activeRound = null;

    private String pairKey(long id1, long id2) {
        return Math.min(id1, id2) + "_" + Math.max(id1, id2);
    }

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

    @PostMapping("/spin")
    public ResponseEntity<Map<String, Object>> registerSpin(
            @RequestParam("spinnerAccountId") Long spinnerAccountId,
            @RequestParam("targetAccountId") Long targetAccountId,
            @RequestParam("spinnerUsername") String spinnerUsername,
            @RequestParam("targetUsername") String targetUsername) {

        long now = System.currentTimeMillis();
        kissChoices.remove(spinnerAccountId + "_" + targetAccountId);
        kissChoices.remove(targetAccountId + "_" + spinnerAccountId);

        Map<String, Object> round = new HashMap<>();
        round.put("roundId", roundIdGenerator.getAndIncrement());
        round.put("spinnerAccountId", spinnerAccountId);
        round.put("targetAccountId", targetAccountId);
        round.put("spinnerUsername", spinnerUsername);
        round.put("targetUsername", targetUsername);
        round.put("expiresAtMs", now + KISS_WINDOW_MS);
        activeRound = round;

        return ResponseEntity.ok(Map.of(
                "error", false,
                "round", round
        ));
    }

    @PostMapping("/kiss-response")
    public ResponseEntity<Map<String, Object>> respondToKiss(
            @RequestParam("fromAccountId") Long fromAccountId,
            @RequestParam("toAccountId") Long toAccountId,
            @RequestParam("accept") boolean accept) {

        if (!accept) {
            kissChoices.remove(fromAccountId + "_" + toAccountId);
            return ResponseEntity.ok(Map.of(
                    "error", false,
                    "mutual", false
            ));
        }

        kissChoices.put(fromAccountId + "_" + toAccountId, true);
        boolean reverseAccepted = Boolean.TRUE.equals(kissChoices.get(toAccountId + "_" + fromAccountId));
        if (reverseAccepted) {
            mutualKisses.add(pairKey(fromAccountId, toAccountId));
        }

        return ResponseEntity.ok(Map.of(
                "error", false,
                "mutual", reverseAccepted
        ));
    }

    @GetMapping("/state")
    public ResponseEntity<Map<String, Object>> getTableState(
            @RequestParam(value = "accountId", required = false) Long accountId) {
        evictInactivePlayers(accountId);

        List<Long> mutualIds = new ArrayList<>();
        if (accountId != null) {
            for (Map<String, Object> seat : seats.values()) {
                Object otherObj = seat.get("accountId");
                if (otherObj instanceof Number) {
                    long otherId = ((Number) otherObj).longValue();
                    if (otherId != accountId && mutualKisses.contains(pairKey(accountId, otherId))) {
                        mutualIds.add(otherId);
                    }
                }
            }
        }

        Map<String, Object> response = new HashMap<>();
        response.put("error", false);
        response.put("seats", new ArrayList<>(seats.values()));
        response.put("mutualAccountIds", mutualIds);

        Map<String, Object> round = activeRound;
        if (round != null && System.currentTimeMillis() < ((Number) round.get("expiresAtMs")).longValue()) {
            response.put("activeRound", round);
        }

        return ResponseEntity.ok(response);
    }

    @PostMapping("/leave")
    public ResponseEntity<Map<String, Object>> leaveTable(@RequestParam("accountId") Long accountId) {
        seats.entrySet().removeIf(e -> accountId.equals(e.getValue().get("accountId")));
        return ResponseEntity.ok(Map.of("error", false));
    }
}