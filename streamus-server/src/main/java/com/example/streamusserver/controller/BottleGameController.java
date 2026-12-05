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
import java.util.Deque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.atomic.AtomicLong;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/games/bottle")
@SuppressWarnings({"unchecked", "rawtypes"})
public class BottleGameController {

    private static final int MAX_SEATS = 8;
    private static final int SPIN_COST = 1;
    private static final int KISS_COST = 1;
    private static final long SEAT_TIMEOUT_MS = 40_000L;
    private static final long SPIN_DURATION_MS = 3200L;
    private static final long KISS_WINDOW_MS = 10_000L;

    private final UserProfileRepository userProfileRepository;
    private final JwtUtil jwtUtil;

    private final Map tables = new ConcurrentHashMap();
    private final Map playerToTable = new ConcurrentHashMap();
    private final Set mutualKisses = ConcurrentHashMap.newKeySet();

    private final AtomicLong tableIdGenerator = new AtomicLong(1);
    private final AtomicLong roundIdGenerator = new AtomicLong(1);
    private final AtomicLong actionIdGenerator = new AtomicLong(1);
    private final Random random = new Random();

    private static class GameTable {
        final long tableId;
        final Map seats = new ConcurrentHashMap();
        final Map kissChoices = new ConcurrentHashMap();
        final Deque recentActions = new ConcurrentLinkedDeque();
        volatile int currentSpinnerSeatIndex = 0;
        volatile Map activeRound = null;

        GameTable(long tableId) {
            this.tableId = tableId;
        }
    }

    private String pairKey(long id1, long id2) {
        return Math.min(id1, id2) + "_" + Math.max(id1, id2);
    }

    private Map errorResponse(String message) {
        Map res = new HashMap();
        res.put("error", true);
        res.put("message", message);
        return res;
    }

    private void evictInactivePlayers(GameTable table, Long activeAccountId) {
        long now = System.currentTimeMillis();
        Iterator it = table.seats.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry entry = (Map.Entry) it.next();
            Map seat = (Map) entry.getValue();
            Object accObj = seat.get("accountId");
            Long seatAccId = (accObj instanceof Number) ? ((Number) accObj).longValue() : -1L;

            if (activeAccountId != null && activeAccountId.equals(seatAccId)) {
                seat.put("lastSeenMs", now);
                continue;
            }
            Object lastSeenObj = seat.get("lastSeenMs");
            long lastSeen = (lastSeenObj instanceof Number) ? ((Number) lastSeenObj).longValue() : 0L;
            if ((now - lastSeen) > SEAT_TIMEOUT_MS) {
                playerToTable.remove(seatAccId, table.tableId);
                it.remove();
            }
        }

        if (table.seats.isEmpty()) {
            table.recentActions.clear();
            table.activeRound = null;
            table.currentSpinnerSeatIndex = 0;
            tables.remove(table.tableId);
            return;
        }

        ensureValidSpinnerSeat(table);
    }

    private void ensureValidSpinnerSeat(GameTable table) {
        if (table.seats.isEmpty()) {
            table.currentSpinnerSeatIndex = 0;
            return;
        }
        if (!table.seats.containsKey(table.currentSpinnerSeatIndex)) {
            advanceSpinnerSeatClockwise(table);
        }
    }

    private void advanceSpinnerSeatClockwise(GameTable table) {
        if (table.seats.isEmpty()) {
            table.currentSpinnerSeatIndex = 0;
            return;
        }
        for (int step = 1; step <= MAX_SEATS; step++) {
            int candidate = (table.currentSpinnerSeatIndex + step) % MAX_SEATS;
            if (table.seats.containsKey(candidate)) {
                table.currentSpinnerSeatIndex = candidate;
                return;
            }
        }
    }

    private GameTable findTableForPlayer(Long accountId) {
        if (accountId == null) return null;
        Long tableId = (Long) playerToTable.get(accountId);
        if (tableId == null) return null;
        GameTable table = (GameTable) tables.get(tableId);
        if (table == null) {
            playerToTable.remove(accountId);
        }
        return table;
    }

    @PostMapping("/join")
    public synchronized ResponseEntity joinTable(
            @RequestParam("accountId") Long accountId,
            @RequestParam("accessToken") String accessToken) {

        if (accessToken == null || !jwtUtil.isTokenValid(accessToken)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(errorResponse("Invalid token"));
        }

        UserProfile user = userProfileRepository.findById(accountId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found"));

        String tokenUsername = jwtUtil.extractUsername(accessToken);
        if (!user.getUsername().equals(tokenUsername)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(errorResponse("Access denied"));
        }

        List tableSnapshot = new ArrayList(tables.values());
        for (int i = 0; i < tableSnapshot.size(); i++) {
            evictInactivePlayers((GameTable) tableSnapshot.get(i), accountId);
        }

        GameTable targetTable = findTableForPlayer(accountId);

        if (targetTable == null) {
            long minId = Long.MAX_VALUE;
            for (Object obj : tables.values()) {
                GameTable t = (GameTable) obj;
                if (t.seats.size() < MAX_SEATS && t.tableId < minId) {
                    minId = t.tableId;
                    targetTable = t;
                }
            }
        }

        if (targetTable == null) {
            long newTableId = tableIdGenerator.getAndIncrement();
            targetTable = new GameTable(newTableId);
            tables.put(newTableId, targetTable);
        }

        int mySeat = -1;
        int preservedBalance = 10;
        for (int i = 0; i < MAX_SEATS; i++) {
            Map seat = (Map) targetTable.seats.get(i);
            if (seat != null && accountId.equals(seat.get("accountId"))) {
                mySeat = i;
                Object balObj = seat.get("balance");
                if (balObj instanceof Number) {
                    preservedBalance = ((Number) balObj).intValue();
                }
                break;
            }
            if (seat == null && mySeat == -1) {
                mySeat = i;
            }
        }

        Map playerData = new HashMap();
        playerData.put("seatIndex", mySeat);
        playerData.put("accountId", user.getId());
        playerData.put("username", user.getUsername());
        playerData.put("photoUrl", user.getPhotoUrl() != null ? user.getPhotoUrl() : "");
        playerData.put("balance", preservedBalance);
        playerData.put("lastSeenMs", System.currentTimeMillis());

        targetTable.seats.put(mySeat, playerData);
        playerToTable.put(accountId, targetTable.tableId);

        ensureValidSpinnerSeat(targetTable);

        Map response = new HashMap();
        response.put("error", false);
        response.put("tableId", targetTable.tableId);
        response.put("mySeatIndex", mySeat);
        response.put("currentSpinnerSeatIndex", targetTable.currentSpinnerSeatIndex);
        response.put("myProfile", playerData);
        response.put("seats", new ArrayList(targetTable.seats.values()));
        return ResponseEntity.ok(response);
    }

    @PostMapping("/switch-table")
    public synchronized ResponseEntity switchTable(
            @RequestParam("accountId") Long accountId,
            @RequestParam("accessToken") String accessToken) {

        if (accessToken == null || !jwtUtil.isTokenValid(accessToken)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(errorResponse("Invalid token"));
        }

        UserProfile user = userProfileRepository.findById(accountId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found"));

        String tokenUsername = jwtUtil.extractUsername(accessToken);
        if (!user.getUsername().equals(tokenUsername)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(errorResponse("Access denied"));
        }

        List tableSnapshot = new ArrayList(tables.values());
        for (int i = 0; i < tableSnapshot.size(); i++) {
            evictInactivePlayers((GameTable) tableSnapshot.get(i), accountId);
        }

        GameTable oldTable = findTableForPlayer(accountId);
        long oldTableId = (oldTable != null) ? oldTable.tableId : -1L;

        int currentBalance = 10;
        if (oldTable != null) {
            for (Object obj : oldTable.seats.values()) {
                Map seat = (Map) obj;
                if (accountId.equals(seat.get("accountId"))) {
                    Object balObj = seat.get("balance");
                    if (balObj instanceof Number) {
                        currentBalance = ((Number) balObj).intValue();
                    }
                    break;
                }
            }
        }

        playerToTable.remove(accountId);
        if (oldTable != null) {
            Iterator it = oldTable.seats.entrySet().iterator();
            while (it.hasNext()) {
                Map.Entry e = (Map.Entry) it.next();
                Map seat = (Map) e.getValue();
                if (accountId.equals(seat.get("accountId"))) {
                    it.remove();
                }
            }
            if (oldTable.seats.isEmpty()) {
                oldTable.recentActions.clear();
                tables.remove(oldTable.tableId);
            } else {
                ensureValidSpinnerSeat(oldTable);
            }
        }

        GameTable targetTable = null;
        long minId = Long.MAX_VALUE;
        for (Object obj : tables.values()) {
            GameTable t = (GameTable) obj;
            if (t.tableId != oldTableId && t.seats.size() < MAX_SEATS && t.tableId < minId) {
                minId = t.tableId;
                targetTable = t;
            }
        }

        if (targetTable == null) {
            long newTableId = tableIdGenerator.getAndIncrement();
            targetTable = new GameTable(newTableId);
            tables.put(newTableId, targetTable);
        }

        int mySeat = 0;
        for (int i = 0; i < MAX_SEATS; i++) {
            if (!targetTable.seats.containsKey(i)) {
                mySeat = i;
                break;
            }
        }

        Map playerData = new HashMap();
        playerData.put("seatIndex", mySeat);
        playerData.put("accountId", user.getId());
        playerData.put("username", user.getUsername());
        playerData.put("photoUrl", user.getPhotoUrl() != null ? user.getPhotoUrl() : "");
        playerData.put("balance", currentBalance);
        playerData.put("lastSeenMs", System.currentTimeMillis());

        targetTable.seats.put(mySeat, playerData);
        playerToTable.put(accountId, targetTable.tableId);
        ensureValidSpinnerSeat(targetTable);

        Map response = new HashMap();
        response.put("error", false);
        response.put("tableId", targetTable.tableId);
        response.put("mySeatIndex", mySeat);
        response.put("currentSpinnerSeatIndex", targetTable.currentSpinnerSeatIndex);
        response.put("myProfile", playerData);
        response.put("seats", new ArrayList(targetTable.seats.values()));
        return ResponseEntity.ok(response);
    }

    @PostMapping("/spin")
    public ResponseEntity spinBottle(@RequestParam("accountId") Long accountId) {
        GameTable table = findTableForPlayer(accountId);
        if (table == null) {
            return ResponseEntity.badRequest().body(errorResponse("Вы не за столом"));
        }

        synchronized (table) {
            evictInactivePlayers(table, accountId);

            if (table.seats.size() < 2) {
                return ResponseEntity.badRequest()
                        .body(errorResponse("Дождитесь хотя бы ещё одного игрока за столом"));
            }

            long now = System.currentTimeMillis();
            Map currentRound = table.activeRound;
            if (currentRound != null && now < ((Number) currentRound.get("spinEndsAtMs")).longValue()) {
                return ResponseEntity.badRequest().body(errorResponse("Бутылка уже крутится"));
            }

            Map spinnerSeat = (Map) table.seats.get(table.currentSpinnerSeatIndex);
            if (spinnerSeat == null || !accountId.equals(spinnerSeat.get("accountId"))) {
                String expectedUsername = spinnerSeat != null
                        ? String.valueOf(spinnerSeat.get("username"))
                        : "";
                return ResponseEntity.status(HttpStatus.CONFLICT)
                        .body(errorResponse("Сейчас ход игрока " + expectedUsername));
            }

            int spinnerBalance = ((Number) spinnerSeat.get("balance")).intValue();
            if (spinnerBalance < SPIN_COST) {
                advanceSpinnerSeatClockwise(table);
                return ResponseEntity.badRequest()
                        .body(errorResponse("Недостаточно очков для прокрутки"));
            }

            long spinnerAccountId = ((Number) spinnerSeat.get("accountId")).longValue();

            List targetCandidates = new ArrayList();
            for (Object obj : table.seats.entrySet()) {
                Map.Entry entry = (Map.Entry) obj;
                int seatIdx = ((Integer) entry.getKey()).intValue();
                Map seatVal = (Map) entry.getValue();
                long candidateAccountId = ((Number) seatVal.get("accountId")).longValue();
                if (seatIdx != table.currentSpinnerSeatIndex && candidateAccountId != spinnerAccountId) {
                    targetCandidates.add(seatIdx);
                }
            }

            if (targetCandidates.isEmpty()) {
                return ResponseEntity.badRequest()
                        .body(errorResponse("Дождитесь ещё одного игрока за столом"));
            }

            spinnerSeat.put("balance", spinnerBalance - SPIN_COST);

            int targetSeatIndex = ((Integer) targetCandidates.get(random.nextInt(targetCandidates.size()))).intValue();
            Map targetSeat = (Map) table.seats.get(targetSeatIndex);

            long targetAccountId = ((Number) targetSeat.get("accountId")).longValue();
            String spinnerUsername = String.valueOf(spinnerSeat.get("username"));
            String targetUsername = String.valueOf(targetSeat.get("username"));

            table.kissChoices.remove(spinnerAccountId + "_" + targetAccountId);
            table.kissChoices.remove(targetAccountId + "_" + spinnerAccountId);

            int extraSpins = 4 + random.nextInt(4);

            Map round = new HashMap();
            round.put("roundId", roundIdGenerator.getAndIncrement());
            round.put("spinnerSeatIndex", table.currentSpinnerSeatIndex);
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
            table.activeRound = round;

            advanceSpinnerSeatClockwise(table);

            Map response = new HashMap();
            response.put("error", false);
            response.put("tableId", table.tableId);
            response.put("round", round);
            response.put("currentSpinnerSeatIndex", table.currentSpinnerSeatIndex);
            response.put("seats", new ArrayList(table.seats.values()));
            return ResponseEntity.ok(response);
        }
    }

    @PostMapping("/kiss-response")
    public ResponseEntity respondToKiss(
            @RequestParam("fromAccountId") Long fromAccountId,
            @RequestParam("toAccountId") Long toAccountId,
            @RequestParam("accept") boolean accept,
            @RequestParam(value = "paid", defaultValue = "false") boolean paid) {

        if (fromAccountId.equals(toAccountId)) {
            return ResponseEntity.badRequest()
                    .body(errorResponse("Нельзя отправить поцелуй самому себе"));
        }

        GameTable table = findTableForPlayer(fromAccountId);
        if (table == null) {
            return ResponseEntity.badRequest().body(errorResponse("Стол не найден"));
        }

        synchronized (table) {
            Map response = new HashMap();
            response.put("error", false);

            if (!accept) {
                table.kissChoices.remove(fromAccountId + "_" + toAccountId);
                recordTableAction(table, fromAccountId, toAccountId, false);
                response.put("mutual", false);
                return ResponseEntity.ok(response);
            }

            if (paid) {
                Map senderSeat = null;
                Map receiverSeat = null;
                for (Object obj : table.seats.values()) {
                    Map seat = (Map) obj;
                    Object idObj = seat.get("accountId");
                    if (idObj instanceof Number) {
                        long id = ((Number) idObj).longValue();
                        if (id == fromAccountId) senderSeat = seat;
                        if (id == toAccountId) receiverSeat = seat;
                    }
                }
                if (senderSeat != null) {
                    int bal = ((Number) senderSeat.get("balance")).intValue();
                    if (bal < KISS_COST) {
                        return ResponseEntity.badRequest().body(errorResponse("Недостаточно очков"));
                    }
                    senderSeat.put("balance", bal - KISS_COST);
                    if (receiverSeat != null) {
                        int recBal = ((Number) receiverSeat.get("balance")).intValue();
                        receiverSeat.put("balance", recBal + KISS_COST);
                    }
                }
            }

            table.kissChoices.put(fromAccountId + "_" + toAccountId, true);
            recordTableAction(table, fromAccountId, toAccountId, true);

            boolean reverseAccepted = Boolean.TRUE.equals(table.kissChoices.get(toAccountId + "_" + fromAccountId));
            if (reverseAccepted) {
                mutualKisses.add(pairKey(fromAccountId, toAccountId));
            }

            response.put("mutual", reverseAccepted);
            return ResponseEntity.ok(response);
        }
    }

    @GetMapping("/state")
    public ResponseEntity getTableState(
            @RequestParam(value = "accountId", required = false) Long accountId) {

        GameTable table = findTableForPlayer(accountId);
        if (table == null) {
            Map res = errorResponse("Игрок не привязан к столу");
            res.put("needRejoin", true);
            return ResponseEntity.ok(res);
        }

        synchronized (table) {
            evictInactivePlayers(table, accountId);

            List mutualIds = new ArrayList();
            if (accountId != null) {
                for (Object obj : table.seats.values()) {
                    Map seat = (Map) obj;
                    Object otherObj = seat.get("accountId");
                    if (otherObj instanceof Number) {
                        long otherId = ((Number) otherObj).longValue();
                        if (otherId != accountId && mutualKisses.contains(pairKey(accountId, otherId))) {
                            mutualIds.add(otherId);
                        }
                    }
                }
            }

            Map response = new HashMap();
            response.put("error", false);
            response.put("tableId", table.tableId);
            response.put("seats", new ArrayList(table.seats.values()));
            response.put("currentSpinnerSeatIndex", table.currentSpinnerSeatIndex);
            response.put("mutualAccountIds", mutualIds);
            response.put("recentActions", new ArrayList(table.recentActions));

            Map round = table.activeRound;
            if (round != null && System.currentTimeMillis() < ((Number) round.get("expiresAtMs")).longValue()) {
                response.put("activeRound", round);
            }

            return ResponseEntity.ok(response);
        }
    }

    @PostMapping("/leave")
    public ResponseEntity leaveTable(@RequestParam("accountId") Long accountId) {
        GameTable table = findTableForPlayer(accountId);
        playerToTable.remove(accountId);

        if (table != null) {
            synchronized (table) {
                Iterator it = table.seats.entrySet().iterator();
                while (it.hasNext()) {
                    Map.Entry e = (Map.Entry) it.next();
                    Map seat = (Map) e.getValue();
                    if (accountId.equals(seat.get("accountId"))) {
                        it.remove();
                    }
                }
                if (table.seats.isEmpty()) {
                    table.recentActions.clear();
                    tables.remove(table.tableId);
                } else {
                    ensureValidSpinnerSeat(table);
                }
            }
        }
        Map response = new HashMap();
        response.put("error", false);
        return ResponseEntity.ok(response);
    }

    private void recordTableAction(GameTable table, long fromAccountId, long toAccountId, boolean accept) {
        String fromUsername = "Игрок";
        String fromPhotoUrl = "";
        String toUsername = "Игрок";
        String toPhotoUrl = "";

        for (Object obj : table.seats.values()) {
            Map seat = (Map) obj;
            Object idObj = seat.get("accountId");
            if (idObj instanceof Number) {
                long id = ((Number) idObj).longValue();
                if (id == fromAccountId) {
                    fromUsername = String.valueOf(seat.get("username"));
                    fromPhotoUrl = String.valueOf(seat.getOrDefault("photoUrl", ""));
                } else if (id == toAccountId) {
                    toUsername = String.valueOf(seat.get("username"));
                    toPhotoUrl = String.valueOf(seat.getOrDefault("photoUrl", ""));
                }
            }
        }

        Map action = new HashMap();
        action.put("id", actionIdGenerator.getAndIncrement());
        action.put("fromAccountId", fromAccountId);
        action.put("toAccountId", toAccountId);
        action.put("fromUsername", fromUsername);
        action.put("toUsername", toUsername);
        action.put("fromPhotoUrl", fromPhotoUrl);
        action.put("toPhotoUrl", toPhotoUrl);
        action.put("accept", accept);
        action.put("createdAtMs", System.currentTimeMillis());

        table.recentActions.addFirst(action);
        while (table.recentActions.size() > 10) {
            table.recentActions.removeLast();
        }
    }
}