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

import com.google.firebase.messaging.FirebaseMessaging;
import com.google.firebase.messaging.Message;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.Map;

@Slf4j
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1")
public class ChatController {

    private static final Map<Long, String> USER_FCM_TOKENS = new ConcurrentHashMap<>();

    private final ContentModerationService contentModerationService;
    private final UserProfileService userProfileService;

    private static final AtomicInteger CHAT_ID_GENERATOR = new AtomicInteger(1000);
    private static final AtomicInteger MSG_ID_GENERATOR = new AtomicInteger(10000);

    private static final Map<String, Integer> PAIR_TO_CHAT_ID = new ConcurrentHashMap<>();
    private static final Map<Integer, List<ChatMessagePayload>> CHAT_MESSAGES = new ConcurrentHashMap<>();

    @Value("${app.upload.dir:uploads}")
    private String uploadDir;

    @PostMapping("/account/setGcmToken")
    public ResponseEntity<Object> setGcmToken(
            @RequestParam("accountId") Long accountId,
            @RequestParam(value = "accessToken", required = false) String accessToken,
            @RequestParam(value = "fcm_regId", required = false) String fcmRegId,
            @RequestParam(value = "gcm_regId", required = false) String gcmRegId
    ) {
        String token = (fcmRegId != null && !fcmRegId.isEmpty()) ? fcmRegId : gcmRegId;

        if (accountId != null && token != null && !token.isEmpty()) {
            USER_FCM_TOKENS.put(accountId, token);
            log.info("Сохранён FCM-токен для пользователя ID={}", accountId);
        } else {
            log.warn("Пустой FCM-токен или accountId при вызове setGcmToken");
        }

        return ResponseEntity.ok(Map.of(
                "error", false,
                "error_code", 0
        ));
    }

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
        msgObj.timeAgo = LocalDateTime.now().format(DateTimeFormatter.ofPattern("HH:mm"));

        CHAT_MESSAGES.computeIfAbsent(resolvedChatId, k -> new CopyOnWriteArrayList<>()).add(msgObj);

        if (peerId != null && !peerId.equals(accountId)) {
            sendFcmPush(peerId, resolvedChatId, newMsgId, accountId, msgObj);
        }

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

    /**
     * 9. Получение списка всех диалогов пользователя (METHOD_DIALOGS_NEW_GET)
     */
    @PostMapping("/dialogs_new/get")
    public ResponseEntity<Object> getDialogs(
            @RequestParam("accountId") Long accountId,
            @RequestParam("accessToken") String accessToken,
            @RequestParam(value = "messageCreateAt", defaultValue = "0") Integer messageCreateAt
    ) {
        // При пагинации (скролле вниз) возвращаем пустой список, т.к. все чаты отдаются сразу
        if (messageCreateAt != null && messageCreateAt > 0) {
            return ResponseEntity.ok(Map.of(
                    "error", false,
                    "error_code", 0,
                    "messageCreateAt", messageCreateAt,
                    "chats", Collections.emptyList()
            ));
        }

       // List> chatsList = new ArrayList<>();
      //  List> chatsList = new ArrayList<>();
        List< Map<String, Object>> chatsList = new ArrayList<>();

        for (Map.Entry<String, Integer> entry : PAIR_TO_CHAT_ID.entrySet()) {
            String pairKey = entry.getKey(); // формат "minId_maxId"
            Integer cId = entry.getValue();

            String[] parts = pairKey.split("_");
            if (parts.length != 2) continue;

            long u1 = Long.parseLong(parts[0]);
            long u2 = Long.parseLong(parts[1]);

            // Проверяем, участвует ли текущий пользователь в этом диалоге
            if (u1 != accountId && u2 != accountId) continue;

            long peerId = (u1 == accountId) ? u2 : u1;
            List<ChatMessagePayload> msgs = CHAT_MESSAGES.getOrDefault(cId, Collections.emptyList());
            if (msgs.isEmpty()) continue;

            ChatMessagePayload lastMsg = msgs.get(msgs.size() - 1);

            // Считаем непрочитанные входящие сообщения
            int unreadCount = 0;
            for (ChatMessagePayload m : msgs) {
                if (m.fromUserId != null && m.fromUserId.equals(peerId) && m.seenAt == 0) {
                    unreadCount++;
                }
            }

            // Получаем данные собеседника из профиля
            String peerUsername = "";
            String peerFullname = "Пользователь #" + peerId;
            String peerPhotoUrl = "";
            int peerState = 0;
            int peerVerify = 0;

            try {
                ProfileDto peerProfile = userProfileService.getProfile(peerId);
                if (peerProfile != null) {
                    if (peerProfile.getUsername() != null) peerUsername = peerProfile.getUsername();
                    if (peerProfile.getFullname() != null && !peerProfile.getFullname().isEmpty()) {
                        peerFullname = peerProfile.getFullname();
                    } else if (!peerUsername.isEmpty()) {
                        peerFullname = peerUsername;
                    }
                    peerState = peerProfile.getState();
                    peerVerify = peerProfile.getVerify();

                    if (peerProfile.getLowPhotoUrl() != null && !peerProfile.getLowPhotoUrl().isEmpty()) {
                        peerPhotoUrl = peerProfile.getLowPhotoUrl();
                    } else if (peerProfile.getNormalPhotoUrl() != null && !peerProfile.getNormalPhotoUrl().isEmpty()) {
                        peerPhotoUrl = peerProfile.getNormalPhotoUrl();
                    } else if (peerProfile.getPhotoUrl() != null && !peerProfile.getPhotoUrl().isEmpty()) {
                        peerPhotoUrl = peerProfile.getPhotoUrl();
                    }

                    if (!peerPhotoUrl.isEmpty() && !peerPhotoUrl.startsWith("http")) {
                        if (!peerPhotoUrl.startsWith("/")) peerPhotoUrl = "/" + peerPhotoUrl;
                        peerPhotoUrl = "https://cabana-contents-creme.ngrok-free.dev" + peerPhotoUrl;
                    }
                }
            } catch (Exception e) {
                log.warn("Не удалось загрузить профиль собеседника ID={}: {}", peerId, e.getMessage());
            }

            // Если последнее сообщение было картинкой или стикером без текста
            String previewText = lastMsg.message;
            if ((previewText == null || previewText.isEmpty()) && lastMsg.imgUrl != null && !lastMsg.imgUrl.isEmpty()) {
                previewText = (lastMsg.stickerId != 0) ? "Стикер" : "Фотография";
            }

            boolean isBlocked = ModerationController.isBlockedBetween(accountId, peerId);

            Map<String, Object> chatItem = new HashMap<>();
            chatItem.put("id", cId);
            chatItem.put("fromUserId", accountId);
            chatItem.put("toUserId", peerId);
            chatItem.put("withUserId", peerId);
            chatItem.put("withUserUsername", peerUsername);
            chatItem.put("withUserFullname", peerFullname);
            chatItem.put("withUserPhotoUrl", peerPhotoUrl);
            chatItem.put("withUserState", peerState);
            chatItem.put("withUserVerify", peerVerify);
            chatItem.put("withUserBlocked", isBlocked);
            chatItem.put("blocked", isBlocked);
            chatItem.put("lastMessage", previewText);
            chatItem.put("lastMessageAgo", lastMsg.timeAgo);
            chatItem.put("lastMessageCreateAt", lastMsg.createAt);
            chatItem.put("newMessagesCount", unreadCount);
            chatItem.put("createAt", lastMsg.createAt);
            chatItem.put("date", lastMsg.date);
            chatItem.put("timeAgo", lastMsg.timeAgo);

            chatItem.put("unreadMessagesCount", unreadCount);
            chatItem.put("messagesCount", msgs.size());

            chatsList.add(chatItem);
        }

        // Сортируем диалоги: самые свежие сверху
        chatsList.sort((a, b) -> Integer.compare(
                ((Number) b.get("lastMessageCreateAt")).intValue(),
                ((Number) a.get("lastMessageCreateAt")).intValue()
        ));

        int lastCreateAt = chatsList.isEmpty() ? 0 : ((Number) chatsList.get(chatsList.size() - 1).get("lastMessageCreateAt")).intValue();

        Map<String, Object> response = new HashMap<>();
        response.put("error", false);
        response.put("error_code", 0);
        response.put("messageCreateAt", lastCreateAt);
        response.put("chats", chatsList);

        return ResponseEntity.ok(response);
    }

    @PostMapping("/chat/unreadCount")
    public ResponseEntity<Object> getUnreadMessagesCount(
            @RequestParam("accountId") Long accountId,
            @RequestParam("accessToken") String accessToken
    ) {
        int totalUnread = 0;
        ChatMessagePayload latestUnread = null;
        int latestChatId = 0;

        for (Map.Entry<String, Integer> entry : PAIR_TO_CHAT_ID.entrySet()) {
            String[] parts = entry.getKey().split("_");
            if (parts.length != 2) continue;

            long u1 = Long.parseLong(parts[0]);
            long u2 = Long.parseLong(parts[1]);
            if (u1 != accountId && u2 != accountId) continue;

            long peerId = (u1 == accountId) ? u2 : u1;
            if (ModerationController.isBlockedBetween(accountId, peerId)) continue;

            List<ChatMessagePayload> msgs = CHAT_MESSAGES.getOrDefault(entry.getValue(), Collections.emptyList());
            for (ChatMessagePayload m : msgs) {
                if (m.fromUserId != null && m.fromUserId.equals(peerId) && m.seenAt == 0) {
                    totalUnread++;
                    if (latestUnread == null || m.id > latestUnread.id) {
                        latestUnread = m;
                        latestChatId = entry.getValue();
                    }
                }
            }
        }

        Map<String, Object> response = new HashMap<>();
        response.put("error", false);
        response.put("error_code", 0);
        response.put("unreadCount", totalUnread);

        if (latestUnread != null) {
            if (latestUnread.fromUserFullname == null || latestUnread.fromUserFullname.isEmpty()) {
                fillSenderInfo(latestUnread, latestUnread.fromUserId);
            }
            String senderName = (latestUnread.fromUserFullname != null && !latestUnread.fromUserFullname.isEmpty())
                    ? latestUnread.fromUserFullname : "Новое сообщение";
            String text = (latestUnread.message != null && !latestUnread.message.isEmpty())
                    ? latestUnread.message
                    : (latestUnread.stickerId != 0 ? "Стикер" : "Фотография");

            response.put("lastMsgId", latestUnread.id);
            response.put("chatId", latestChatId);
            response.put("senderId", latestUnread.fromUserId);
            response.put("senderName", senderName);
            response.put("lastMessage", text);
        }

        return ResponseEntity.ok(response);
    }

    @PostMapping("/chat/remove")
    public ResponseEntity<Object> removeChat(
            @RequestParam("accountId") Long accountId,
            @RequestParam("accessToken") String accessToken,
            @RequestParam(value = "profileId", defaultValue = "0") Long profileId,
            @RequestParam(value = "chatId", defaultValue = "0") Integer chatId
    ) {
        if (chatId != null && chatId > 0) {
            CHAT_MESSAGES.remove(chatId);
            PAIR_TO_CHAT_ID.values().removeIf(val -> val.equals(chatId));
        } else if (profileId != null && profileId > 0) {
            long min = Math.min(accountId, profileId);
            long max = Math.max(accountId, profileId);
            String pairKey = min + "_" + max;
            Integer removedChatId = PAIR_TO_CHAT_ID.remove(pairKey);
            if (removedChatId != null) {
                CHAT_MESSAGES.remove(removedChatId);
            }
        }

        return ResponseEntity.ok(Map.of(
                "error", false,
                "error_code", 0
        ));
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

    private void sendFcmPush(Long recipientId, int chatId, int msgId, Long senderId, ChatMessagePayload msgObj) {
        String recipientToken = USER_FCM_TOKENS.get(recipientId);
        if (recipientToken == null || recipientToken.isEmpty()) {
            log.warn("FCM-токен для получателя ID={} не найден, пуш не отправлен", recipientId);
            return;
        }

        String senderName = (msgObj.fromUserFullname != null && !msgObj.fromUserFullname.isEmpty())
                ? msgObj.fromUserFullname
                : "Новое сообщение";

        String messageText;
        if (msgObj.message != null && !msgObj.message.isEmpty()) {
            messageText = msgObj.message;
        } else if (msgObj.stickerId != 0) {
            messageText = "Стикер";
        } else {
            messageText = "Фотография";
        }

        try {
            Message fcmMessage = Message.builder()
                    .setToken(recipientToken)
                    .putData("chatId", String.valueOf(chatId))
                    .putData("msgId", String.valueOf(msgId))
                    .putData("senderId", String.valueOf(senderId))
                    .putData("senderName", senderName)
                    .putData("messageText", messageText)
                    .build();


            if (com.google.firebase.FirebaseApp.getApps().isEmpty()) {
                log.warn("Firebase не инициализирован, пуш пользователю ID={} пропущен", recipientId);
                return;
            }

            String responseId = FirebaseMessaging.getInstance().send(fcmMessage);
            log.info("FCM пуш успешно отправлен пользователю ID={}, messageId={}", recipientId, responseId);
        }  catch (Exception e) {
        log.error("Ошибка отправки FCM пуша пользователю ID={}: {}", recipientId, e.getMessage(), e);
        if (e.getMessage() != null && (e.getMessage().contains("UNREGISTERED") || e.getMessage().contains("INVALID_ARGUMENT"))) {
            USER_FCM_TOKENS.remove(recipientId);
        }
    }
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