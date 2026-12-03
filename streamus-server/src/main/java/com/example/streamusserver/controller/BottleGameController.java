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
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/games/bottle")
public class BottleGameController {

    private static final int MAX_SEATS = 8;
    private static final int SPIN_COST = 1;
    private static final long SEAT_TIMEOUT_MS = 12_000L;
    private static final long SPIN_DURATION_MS = 3200L;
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
    private final Random random = new Random();

    private volatile int currentSpinnerSeatIndex = 0;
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

        ensureValidSpinnerSeat();
    }

    private void ensureValidSpinnerSeat() {
        if (seats.isEmpty()) {
            currentSpinnerSeatIndex = 0;
            return;
        }
        if (!seats.containsKey(currentSpinnerSeatIndex)) {
            advanceSpinnerSeatClockwise();
        }
    }

    private void advanceSpinnerSeatClockwise() {
        if (seats.isEmpty()) {
            currentSpinnerSeatIndex = 0;
            return;
        }
        for (int step = 1; step <= MAX_SEATS; step++) {
            int candidate = (currentSpinnerSeatIndex + step) % MAX_SEATS;
            if (seats.containsKey(candidate)) {
                currentSpinnerSeatIndex = candidate;
                return;
            }
        }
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
        for (int i = 0; i < MAX_SEATS; i++) {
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

        ensureValidSpinnerSeat();

        return ResponseEntity.ok(Map.of(
                "error", false,
                "mySeatIndex", mySeat,
                "currentSpinnerSeatIndex", currentSpinnerSeatIndex,
                "myProfile", playerData,
                "seats", new ArrayList<>(seats.values())
        ));
    }

    @PostMapping("/spin")
    public synchronized ResponseEntity<Map<String, Object>> spinBottle(
            @RequestParam("accountId") Long accountId) {

        evictInactivePlayers(accountId);

        if (seats.size() < 2) {
            return ResponseEntity.badRequest()
                    .body(Map.of("error", true, "message", "Р”РѕР¶РґРёС‚РµСЃСЊ С…РѕС‚СЏ Р±С‹ РµС‰С‘ РѕРґРЅРѕРіРѕ РёРіСЂРѕРєР° Р·Р° СЃС‚РѕР»РѕРј"));
        }

        long now = System.currentTimeMillis();
        Map<String, Object> currentRound = activeRound;
        if (currentRound != null && now < ((Number) currentRound.get("spinEndsAtMs")).longValue()) {
            return ResponseEntity.badRequest()
                    .body(Map.of("error", true, "message", "Р‘СѓС‚С‹Р»РєР° СѓР¶Рµ РєСЂСѓС‚РёС‚СЃСЏ"));
        }

        Map<String, Object> spinnerSeat = seats.get(currentSpinnerSeatIndex);
        if (spinnerSeat == null || !accountId.equals(spinnerSeat.get("accountId"))) {
            String expectedUsername = spinnerSeat != null
                    ? String.valueOf(spinnerSeat.get("username"))
                    : "";
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("error", true, "message", "РЎРµР№С‡Р°СЃ С…РѕРґ РёРіСЂРѕРєР° " + expectedUsername));
        }

        int spinnerBalance = ((Number) spinnerSeat.get("balance")).intValue();
        if (spinnerBalance < SPIN_COST) {
            advanceSpinnerSeatClockwise();
            return ResponseEntity.badRequest()
                    .body(Map.of("error", true, "message", "РќРµРґРѕСЃС‚Р°С‚РѕС‡РЅРѕ РѕС‡РєРѕРІ РґР»СЏ РїСЂРѕРєСЂСѓС‚РєРё"));
        }

        long spinnerAccountId = ((Number) spinnerSeat.get("accountId")).longValue();

        // РСЃРєР»СЋС‡Р°РµРј Рё РјРµСЃС‚Рѕ РєСЂСѓС‚СЏС‰РµРіРѕ, Рё РµРіРѕ accountId
        List<Integer> targetCandidates = new ArrayList<>();
        for (Map.Entry<Integer, Map<String, Object>> entry : seats.entrySet()) {
            int seatIdx = entry.getKey();
            long candidateAccountId = ((Number) entry.getValue().get("accountId")).longValue();
            if (seatIdx != currentSpinnerSeatIndex && candidateAccountId != spinnerAccountId) {
                targetCandidates.add(seatIdx);
            }
        }

        if (targetCandidates.isEmpty()) {
            return ResponseEntity.badRequest()
                    .body(Map.of("error", true, "message", "Р”РѕР¶РґРёС‚РµСЃСЊ РµС‰С‘ РѕРґРЅРѕРіРѕ РёРіСЂРѕРєР° Р·Р° СЃС‚РѕР»РѕРј"));
        }

        spinnerSeat.put("balance", spinnerBalance - SPIN_COST);

        int targetSeatIndex = targetCandidates.get(random.nextInt(targetCandidates.size()));
        Map<String, Object> targetSeat = seats.get(targetSeatIndex);

        long targetAccountId = ((Number) targetSeat.get("accountId")).longValue();
        String spinnerUsername = String.valueOf(spinnerSeat.get("username"));
        String targetUsername = String.valueOf(targetSeat.get("username"));

        kissChoices.remove(spinnerAccountId + "_" + targetAccountId);
        kissChoices.remove(targetAccountId + "_" + spinnerAccountId);

        int extraSpins = 4 + random.nextInt(4);

        Map<String, Object> round = new HashMap<>();
        round.put("roundId", roundIdGenerator.getAndIncrement());
        round.put("spinnerSeatIndex", currentSpinnerSeatIndex);
        round.put("targetSeatIndex", targetSeatIndex);
        round.put("spinnerAccountId", spinnerAccountId);
        round.put("targetAccountId", targetAccountId);
        round.put("spinnerUsername", spinnerUsername);
        round.put("targetUsername", targetUsername);
        round.put("extraSpins", extraSpins);
        round.put("spinDurationMs", SPIN_DURATION_MS);
        round.put("kissDurationMs", KISS_WINDOW_MS);
        round.put("spinStartedAtMs", now);
        round.put("spinEndsAtMs", now + SPIN_DURATION_MS);
        round.put("expiresAtMs", now + SPIN_DURATION_MS + KISS_WINDOW_MS);
        activeRound = round;

        // РџРµСЂРµРґР°С‘Рј РїСЂР°РІРѕ СЃР»РµРґСѓСЋС‰РµР№ РїСЂРѕРєСЂСѓС‚РєРё РїРѕ С‡Р°СЃРѕРІРѕР№ СЃС‚СЂРµР»РєРµ
        advanceSpinnerSeatClockwise();

        return ResponseEntity.ok(Map.of(
                "error", false,
                "round", round,
                "currentSpinnerSeatIndex", currentSpinnerSeatIndex,
                "seats", new ArrayList<>(seats.values())
        ));
    }

    @PostMapping("/kiss-response")
    public ResponseEntity<Map<String, Object>> respondToKiss(
            @RequestParam("fromAccountId") Long fromAccountId,
            @RequestParam("toAccountId") Long toAccountId,
            @RequestParam("accept") boolean accept) {

        if (fromAccountId.equals(toAccountId)) {
            return ResponseEntity.badRequest()
                    .body(Map.of("error", true, "message", "РќРµР»СЊР·СЏ РѕС‚РїСЂР°РІРёС‚СЊ РїРѕС†РµР»СѓР№ СЃР°РјРѕРјСѓ СЃРµР±Рµ"));
        }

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
        response.put("currentSpinnerSeatIndex", currentSpinnerSeatIndex);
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
        ensureValidSpinnerSeat();
        return ResponseEntity.ok(Map.of("error", false));
    }
}