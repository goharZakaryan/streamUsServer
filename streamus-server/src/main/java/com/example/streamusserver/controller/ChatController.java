package com.example.streamusserver.controller;

import com.example.streamusserver.dto.ProfileDto;
import com.example.streamusserver.service.ContentModerationService;
import com.example.streamusserver.service.UserProfileService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

@Slf4j
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1")
public class ChatController {

    private final ContentModerationService contentModerationService;
    private final UserProfileService userProfileService;

    private static final AtomicInteger CHAT_ID_GENERATOR = new AtomicInteger(1000);
    private static final AtomicInteger MSG_ID_GENERATOR = new AtomicInteger(10000);

    private static final Map<String, Integer> PAIR_TO_CHAT_ID = new ConcurrentHashMap<>();
    private static final Map<Integer, List<ChatMessagePayload>> CHAT_MESSAGES = new ConcurrentHashMap<>();

    @Value("${app.upload.dir:uploads}")
    private String uploadDir;

    @PostMapping("/chat/get")
    public ResponseEntity<Object> getChat(
            @RequestParam("accountId") Long accountId,
            @RequestParam("accessToken") String accessToken,
            @RequestParam(value = "profileId", defaultValue = "0") Long profileId,
            @RequestParam(value = "chatId", defaultValue = "0") Integer chatId,
            @RequestParam(value = "msgId", defaultValue = "0") Integer msgId,
            @RequestParam(value = "chatFromUserId", defaultValue = "0") Long chatFromUserId,
            @RequestParam(value = "chatToUserId", defaultValue = "0") Long chatToUserId
    ) {
        Long peerId = resolvePeerId(accountId, profileId, chatFromUserId, chatToUserId);
        int resolvedChatId = getOrCreateChatId(accountId, peerId, chatId);

        List<ChatMessagePayload> allMessages = CHAT_MESSAGES.computeIfAbsent(resolvedChatId, k -> new CopyOnWriteArrayList<>());
        boolean isBlocked = ModerationController.isBlockedBetween(accountId, peerId);

        // Обновляем URL фото отправителей на актуальные из профиля
        for (ChatMessagePayload msg : allMessages) {
            if (msg.fromUserPhotoUrl == null || msg.fromUserPhotoUrl.isEmpty()) {
                fillSenderInfo(msg, msg.fromUserId);
            }
        }

        List<ChatMessagePayload> reversed = new ArrayList<>(allMessages);
        Collections.reverse(reversed);
        if (reversed.size() > 20) {
            reversed = reversed.subList(0, 20);
        }

        int lastMsgId = allMessages.isEmpty() ? 0 : allMessages.get(allMessages.size() - 1).id;

        Map<String, Object> response = new HashMap<>();
        response.put("error", false);
        response.put("error_code", 0);
        response.put("chatId", resolvedChatId);
        response.put("msgId", lastMsgId);
        response.put("messagesCount", allMessages.size());
        response.put("chatFromUserId", accountId);
        response.put("chatToUserId", peerId);
        response.put("newMessagesCount", 0);
        response.put("blocked", isBlocked);
        response.put("messages", reversed);

        return ResponseEntity.ok(response);
    }

    @PostMapping("/chat/getPrevious")
    public ResponseEntity<Object> getPreviousMessages(
            @RequestParam("accountId") Long accountId,
            @RequestParam("accessToken") String accessToken,
            @RequestParam(value = "profileId", defaultValue = "0") Long profileId,
            @RequestParam(value = "chatId", defaultValue = "0") Integer chatId,
            @RequestParam(value = "msgId", defaultValue = "0") Integer msgId
    ) {
        List<ChatMessagePayload> allMessages = CHAT_MESSAGES.getOrDefault(chatId, Collections.emptyList());

        Map<String, Object> response = new HashMap<>();
        response.put("error", false);
        response.put("error_code", 0);
        response.put("chatId", chatId);
        response.put("msgId", msgId);
        response.put("messages", Collections.emptyList());
        response.put("messagesCount", allMessages.size());

        return ResponseEntity.ok(response);
    }

    @PostMapping("/msg/new")
    public ResponseEntity<Object> newMessage(
            @RequestParam("accountId") Long accountId,
            @RequestParam("accessToken") String accessToken,
            @RequestParam(value = "profileId", defaultValue = "0") Long profileId,
            @RequestParam(value = "chatId", defaultValue = "0") Integer chatId,
            @RequestParam(value = "messageText", defaultValue = "") String messageText,
            @RequestParam(value = "messageImg", defaultValue = "") String messageImg,
            @RequestParam(value = "listId", defaultValue = "0") Integer listId,
            @RequestParam(value = "chatFromUserId", defaultValue = "0") Long chatFromUserId,
            @RequestParam(value = "chatToUserId", defaultValue = "0") Long chatToUserId,
            @RequestParam(value = "stickerImgUrl", defaultValue = "") String stickerImgUrl,
            @RequestParam(value = "stickerId", defaultValue = "0") Long stickerId
    ) {
        Long peerId = resolvePeerId(accountId, profileId, chatFromUserId, chatToUserId);

        if (ModerationController.isBlockedBetween(accountId, peerId)) {
            return ResponseEntity.ok(Map.of(
                    "error", true,
                    "error_code", 403,
                    "message", "Отправка сообщений заблокирована"
            ));
        }

        if (contentModerationService.containsProhibitedContent(messageText)) {
            log.warn("[UGC_FILTER] Заблокировано запрещенное сообщение от ID={}", accountId);
            return ResponseEntity.ok(Map.of(
                    "error", true,
                    "error_code", 400,
                    "message", "Сообщение нарушает правила сообщества"
            ));
        }

        int resolvedChatId = getOrCreateChatId(accountId, peerId, chatId);
        int newMsgId = MSG_ID_GENERATOR.incrementAndGet();

        ChatMessagePayload msgObj = new ChatMessagePayload();
        msgObj.id = newMsgId;
        msgObj.fromUserId = accountId;
        msgObj.fromUserState = 0;
        msgObj.fromUserVerify = 0;
        fillSenderInfo(msgObj, accountId);

        msgObj.message = messageText;
        msgObj.imgUrl = stickerId != 0 ? stickerImgUrl : messageImg;
        msgObj.stickerId = stickerId;
        msgObj.stickerImgUrl = stickerImgUrl;
        msgObj.seenAt = 0;
        msgObj.createAt = (int) Instant.now().getEpochSecond();
        msgObj.date = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"));
      //  msgObj.timeAgo = "Только что";
        // Внутри newMessage() замените строку msgObj.timeAgo = "Только что"; на:
        msgObj.timeAgo = LocalDateTime.now().format(DateTimeFormatter.ofPattern("HH:mm"));

        CHAT_MESSAGES.computeIfAbsent(resolvedChatId, k -> new CopyOnWriteArrayList<>()).add(msgObj);

        Map<String, Object> response = new HashMap<>();
        response.put("error", false);
        response.put("error_code", 0);
        response.put("chatId", resolvedChatId);
        response.put("listId", listId);
        response.put("chatFromUserId", accountId);
        response.put("chatToUserId", peerId);
        response.put("message", msgObj);

        return ResponseEntity.ok(response);
    }

    @PostMapping("/msg/uploadImg")
    public ResponseEntity<Object> uploadMessageImage(
            @RequestParam("uploaded_file") MultipartFile file,
            @RequestParam("accountId") Long accountId,
            @RequestParam("accessToken") String accessToken
    ) {
        if (file == null || file.isEmpty()) {
            return ResponseEntity.ok(Map.of("error", true, "error_code", 400));
        }

        try {
            Path dirPath = Paths.get(uploadDir, "chat");
            Files.createDirectories(dirPath);

            String originalName = Objects.requireNonNullElse(file.getOriginalFilename(), "image.jpg");
            String fileName = UUID.randomUUID() + "_" + originalName;
            Path filePath = dirPath.resolve(fileName);
            Files.write(filePath, file.getBytes());

            String imgUrl = "https://cabana-contents-creme.ngrok-free.dev/uploads/chat/" + fileName;

            return ResponseEntity.ok(Map.of(
                    "error", false,
                    "error_code", 0,
                    "imgUrl", imgUrl
            ));
        } catch (IOException e) {
            log.error("Ошибка загрузки изображения в чат", e);
            return ResponseEntity.ok(Map.of("error", true, "error_code", 500));
        }
    }

    @PostMapping("/chat/update")
    public ResponseEntity<Object> updateChat(
            @RequestParam("accountId") Long accountId,
            @RequestParam("accessToken") String accessToken,
            @RequestParam(value = "chatId", defaultValue = "0") Integer chatId
    ) {
        List<ChatMessagePayload> messages = CHAT_MESSAGES.getOrDefault(chatId, Collections.emptyList());
        for (ChatMessagePayload msg : messages) {
            if (msg.fromUserId != null && !msg.fromUserId.equals(accountId)) {
                msg.seenAt = (int) Instant.now().getEpochSecond();
            }
        }
        return ResponseEntity.ok(Map.of("error", false, "error_code", 0));
    }

    /**
     * 8. Получение новых сообщений в реальном времени для открытого чата (Polling)
     */
    @PostMapping("/chat/getNew")
    public ResponseEntity<Object> getNewMessages(
            @RequestParam("accountId") Long accountId,
            @RequestParam("accessToken") String accessToken,
            @RequestParam(value = "chatId", defaultValue = "0") Integer chatId,
            @RequestParam(value = "lastMsgId", defaultValue = "0") Integer lastMsgId,
            @RequestParam(value = "profileId", defaultValue = "0") Long profileId
    ) {
        if (chatId == null || chatId == 0) {
            return ResponseEntity.ok(Map.of(
                    "error", false,
                    "messages", Collections.emptyList(),
                    "seenIds", Collections.emptyList()
            ));
        }

        Long peerId = resolvePeerId(accountId, profileId, 0L, 0L);
        if (ModerationController.isBlockedBetween(accountId, peerId)) {
            return ResponseEntity.ok(Map.of(
                    "error", false,
                    "blocked", true,
                    "messages", Collections.emptyList(),
                    "seenIds", Collections.emptyList()
            ));
        }

        List<ChatMessagePayload> allMessages = CHAT_MESSAGES.getOrDefault(chatId, Collections.emptyList());
        List<ChatMessagePayload> newMessages = new ArrayList<>();
        List<Integer> seenIds = new ArrayList<>();

        for (ChatMessagePayload msg : allMessages) {
            // Собираем новые сообщения от собеседника
            if (msg.id > lastMsgId) {
                if (msg.fromUserPhotoUrl == null || msg.fromUserPhotoUrl.isEmpty()) {
                    fillSenderInfo(msg, msg.fromUserId);
                }
                newMessages.add(msg);
            }
            // Собираем ID наших сообщений, которые собеседник уже прочитал
            if (msg.fromUserId != null && msg.fromUserId.equals(accountId) && msg.seenAt > 0) {
                seenIds.add(msg.id);
            }
        }

        Map<String, Object> response = new HashMap<>();
        response.put("error", false);
        response.put("error_code", 0);
        response.put("messages", newMessages);
        response.put("seenIds", seenIds);

        return ResponseEntity.ok(response);
    }

    @PostMapping("/chat/remove")
    public ResponseEntity<Object> removeChat(
            @RequestParam("accountId") Long accountId,
            @RequestParam("accessToken") String accessToken,
            @RequestParam(value = "chatId", defaultValue = "0") Integer chatId
    ) {
        CHAT_MESSAGES.remove(chatId);
        return ResponseEntity.ok(Map.of("error", false, "error_code", 0));
    }

    @PostMapping("/chat/notify")
    public ResponseEntity<Object> sendNotify(
            @RequestParam("accountId") Long accountId,
            @RequestParam("accessToken") String accessToken,
            @RequestParam(value = "chatId", defaultValue = "0") Integer chatId,
            @RequestParam(value = "notifyId", defaultValue = "0") Integer notifyId
    ) {
        return ResponseEntity.ok(Map.of("error", false, "error_code", 0));
    }

    // --- Подтягиваем фото и имя отправителя из существующего UserProfileService ---

    private void fillSenderInfo(ChatMessagePayload msgObj, Long userId) {
        msgObj.fromUserUsername = "";
        msgObj.fromUserFullname = "";
        msgObj.fromUserPhotoUrl = "";

        if (userId == null || userId == 0) return;

        try {
            ProfileDto profile = userProfileService.getProfile(userId);
            if (profile != null) {
                if (profile.getUsername() != null) msgObj.fromUserUsername = profile.getUsername();
                if (profile.getFullname() != null) msgObj.fromUserFullname = profile.getFullname();

                String photo = "";
                if (profile.getLowPhotoUrl() != null && !profile.getLowPhotoUrl().isEmpty()) {
                    photo = profile.getLowPhotoUrl();
                } else if (profile.getNormalPhotoUrl() != null && !profile.getNormalPhotoUrl().isEmpty()) {
                    photo = profile.getNormalPhotoUrl();
                } else if (profile.getPhotoUrl() != null && !profile.getPhotoUrl().isEmpty()) {
                    photo = profile.getPhotoUrl();
                }

                // Если путь относительный (например, "/public/photo.jpg"), добавляем домен сервера
                if (!photo.isEmpty() && !photo.startsWith("http")) {
                    if (!photo.startsWith("/")) {
                        photo = "/" + photo;
                    }
                    photo = "https://cabana-contents-creme.ngrok-free.dev" + photo;
                }

                msgObj.fromUserPhotoUrl = photo;
            }
        } catch (Exception e) {
            log.warn("Не удалось получить фото профиля для userId={}: {}", userId, e.getMessage());
        }
    }

    private Long resolvePeerId(Long accountId, Long profileId, Long fromUserId, Long toUserId) {
        if (profileId != null && profileId != 0 && !profileId.equals(accountId)) {
            return profileId;
        }
        if (toUserId != null && toUserId != 0 && !toUserId.equals(accountId)) {
            return toUserId;
        }
        if (fromUserId != null && fromUserId != 0 && !fromUserId.equals(accountId)) {
            return fromUserId;
        }
        return 0L;
    }

    private int getOrCreateChatId(Long userA, Long userB, Integer requestedChatId) {
        if (requestedChatId != null && requestedChatId > 0) {
            return requestedChatId;
        }
        long min = Math.min(userA, userB);
        long max = Math.max(userA, userB);
        String pairKey = min + "_" + max;

        return PAIR_TO_CHAT_ID.computeIfAbsent(pairKey, k -> CHAT_ID_GENERATOR.incrementAndGet());
    }

    public static class ChatMessagePayload {
        public int id;
        public Long fromUserId;
        public int fromUserState;
        public int fromUserVerify;
        public String fromUserUsername;
        public String fromUserFullname;
        public String fromUserPhotoUrl;
        public String message;
        public String imgUrl;
        public long stickerId;
        public String stickerImgUrl;
        public int seenAt;
        public int createAt;
        public String date;
        public String timeAgo;
    }
}