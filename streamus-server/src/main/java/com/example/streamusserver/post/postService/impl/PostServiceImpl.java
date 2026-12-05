package com.example.streamusserver.post.postService.impl;

import com.example.streamusserver.dto.MediaItemDTO;
import com.example.streamusserver.exception.PostNotFoundException;
import com.example.streamusserver.exception.UserNotFoundException;
import com.example.streamusserver.model.UserProfile;
import com.example.streamusserver.notification.service.NotificationService;
import com.example.streamusserver.post.dto.request.BoostRequestDto;
import com.example.streamusserver.post.dto.request.HideItemRequestDto;
import com.example.streamusserver.post.dto.request.PostRequestDto;
import com.example.streamusserver.post.dto.request.StreamRequestDto;
import com.example.streamusserver.post.dto.response.*;
import com.example.streamusserver.post.mapper.MediaItemMapper;
import com.example.streamusserver.post.mapper.PostMap;
import com.example.streamusserver.post.mapper.PostMapper;
import com.example.streamusserver.post.model.Audio;
import com.example.streamusserver.post.model.Media;
import com.example.streamusserver.post.model.MediaItem;
import com.example.streamusserver.post.model.Post;
import com.example.streamusserver.post.model.enums.ImageType;
import com.example.streamusserver.post.model.enums.MediaType;
import com.example.streamusserver.post.postService.CommentService;
import com.example.streamusserver.post.postService.PostService;
import com.example.streamusserver.post.repository.CommentRepository;
import com.example.streamusserver.post.repository.MediaItemRepository;
import com.example.streamusserver.post.repository.MediaRepository;
import com.example.streamusserver.post.repository.PostRepository;
import com.example.streamusserver.repository.UserBlockRepository;
import com.example.streamusserver.security.JwtUtil;
import com.example.streamusserver.service.UserProfileService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class PostServiceImpl implements PostService {
    private final JwtUtil jwtUtil;
    @Value("${file.path}")
    private String uploadDir;
    @Autowired
    private UserProfileService userProfileService;
    private final CommentRepository commentRepository;
    private final PostRepository postRepository;
    private final MediaRepository mediaRepository;
    @Autowired
    private final MediaItemRepository mediaItemRepository;
    @Autowired
    private NotificationService notificationService;
    private final PostMap postMapper;
    @Autowired
    private CommentService commentService;
    private final UserBlockRepository userBlockRepository;

    private final Map<Long, BoostInfo> activeBoosts = new ConcurrentHashMap<>();
    private volatile boolean boostsLoaded = false;

    private final Map<Long, Integer> postViewsMap = new ConcurrentHashMap<>();
    private volatile boolean viewsLoaded = false;

    private final Map<Long, String> postCountriesMap = new ConcurrentHashMap<>();
    private final Map<Long, String> userCountriesMap = new ConcurrentHashMap<>();
    private volatile boolean countriesLoaded = false;

    @Transactional
    @Override
    public PostResponseDto editPost(PostRequestDto postRequest) {
        if (!jwtUtil.isTokenValid(postRequest.getAccessToken())) {
            return createErrorResponse("Invalid access token");
        }

        userProfileService.findById(postRequest.getAccountId())
                .orElseThrow(() -> new UserNotFoundException("User not found"));

        return createSuccessResponse();
    }

    private static class BoostInfo {
        final Long postId;
        final int boostLevel; // 1 = Start ($1/$7), 2 = Pro ($10/$70)
        final LocalDateTime expiresAt;

        BoostInfo(Long postId, int boostLevel, LocalDateTime expiresAt) {
            this.postId = postId;
            this.boostLevel = boostLevel;
            this.expiresAt = expiresAt;
        }
    }

    private Path getBoostsFilePath() {
        return Paths.get(uploadDir).toAbsolutePath().normalize().resolve("active_boosts.txt");
    }

    private synchronized void ensureBoostsLoaded() {
        if (boostsLoaded) return;
        boostsLoaded = true;

        Path filePath = getBoostsFilePath();
        if (!Files.exists(filePath)) return;

        try {
            LocalDateTime now = LocalDateTime.now();
            List<String> lines = Files.readAllLines(filePath);
            boolean removedExpired = false;

            for (String line : lines) {
                if (line == null || line.trim().isEmpty()) continue;
                String[] parts = line.trim().split("\\|");
                if (parts.length != 3) continue;

                Long postId = Long.parseLong(parts[0]);
                int level = Integer.parseInt(parts[1]);
                LocalDateTime expiresAt = LocalDateTime.parse(parts[2]);

                if (expiresAt.isAfter(now)) {
                    activeBoosts.put(postId, new BoostInfo(postId, level, expiresAt));
                } else {
                    removedExpired = true;
                }
            }

            if (removedExpired) {
                saveBoostsToFile();
            }
        } catch (Exception e) {
            System.err.println("Failed to load active boosts: " + e.getMessage());
        }
    }

    private synchronized void saveBoostsToFile() {
        try {
            Path filePath = getBoostsFilePath();
            Files.createDirectories(filePath.getParent());

            List<String> lines = new ArrayList<>();
            for (BoostInfo info : activeBoosts.values()) {
                lines.add(info.postId + "|" + info.boostLevel + "|" + info.expiresAt.toString());
            }
            Files.write(filePath, lines);
        } catch (IOException e) {
            System.err.println("Failed to save active boosts: " + e.getMessage());
        }
    }

    @Scheduled(fixedRate = 60000)
    public void cleanupExpiredBoosts() {
        ensureBoostsLoaded();
        if (activeBoosts.isEmpty()) return;

        LocalDateTime now = LocalDateTime.now();
        boolean removed = activeBoosts.entrySet().removeIf(entry -> {
            boolean expired = !entry.getValue().expiresAt.isAfter(now);
            if (expired) {
                System.out.println("BOOST_EXPIRED: postId=" + entry.getKey());
            }
            return expired;
        });

        if (removed) {
            saveBoostsToFile();
        }
    }

    @Transactional(readOnly = true)
    @Override
    public PostResponseDto boostPost(BoostRequestDto request) {
        if (!jwtUtil.isTokenValid(request.getAccessToken())) {
            return createErrorResponse("Invalid access token");
        }

        userProfileService.findById(request.getAccountId())
                .orElseThrow(() -> new UserNotFoundException("User not found"));

        Post post = null;
        MediaItem mediaItem = null;

        if (request.getItemId() != null) {
            mediaItem = mediaItemRepository.findById(request.getItemId()).orElse(null);
        }
        if (mediaItem == null && request.getItemUrl() != null) {
            if (ImageType.PHOTO.name().equalsIgnoreCase(request.getType())) {
                mediaItem = mediaItemRepository.findByImageUrl(request.getItemUrl());
            } else {
                mediaItem = mediaItemRepository.findByVideoUrl(request.getItemUrl());
            }
        }

        if (mediaItem != null) {
            post = mediaItem.getPost();
        } else if (request.getItemId() != null) {
            post = postRepository.findById(request.getItemId()).orElse(null);
        }

        if (post == null) {
            throw new PostNotFoundException(request.getItemId());
        }

        ensureBoostsLoaded();

        int level = request.getBoostLevel() >= 2 ? 2 : 1;
        int days = request.getDays() >= 7 ? 7 : 1;

        activeBoosts.put(post.getId(), new BoostInfo(
                post.getId(),
                level,
                LocalDateTime.now().plusDays(days)
        ));
        saveBoostsToFile();

        PostResponseDto response = new PostResponseDto();
        response.setError(false);
        response.setMessage("Post boosted");
        response.setPostId(post.getId());
        return response;
    }

    @Transactional
    @Override
    public void deletePost(HideItemRequestDto itemRequestDto) {
        if (!jwtUtil.isTokenValid(itemRequestDto.getAccessToken())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "You are not authorized to delete items");
        }
        UserProfile user = userProfileService.findById(itemRequestDto.getUserId())
                .orElseThrow(() -> new UserNotFoundException(itemRequestDto.getUserId().toString()));

        Long targetId = itemRequestDto.getPostId();
        MediaItem mediaItem = null;
        Post post = null;

        if (targetId != null) {
            mediaItem = mediaItemRepository.findById(targetId).orElse(null);
        }

        if (mediaItem == null && itemRequestDto.getItemUrl() != null) {
            if (ImageType.PHOTO.name().equalsIgnoreCase(itemRequestDto.getType())) {
                mediaItem = mediaItemRepository.findByImageUrl(itemRequestDto.getItemUrl());
            } else {
                mediaItem = mediaItemRepository.findByVideoUrl(itemRequestDto.getItemUrl());
            }
        }

        if (mediaItem != null) {
            post = mediaItem.getPost();
        } else if (targetId != null) {
            post = findById(targetId)
                    .orElseThrow(() -> new PostNotFoundException(targetId));
        }

        if (post == null) {
            throw new PostNotFoundException(targetId);
        }

        if (post.getAccount() != null && !post.getAccount().getId().equals(user.getId())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "You can only delete your own posts");
        }

        if (mediaItem != null) {
            List<MediaItem> mediaList = post.getMediaItem();
            if (mediaList != null) {
                MediaItem finalMediaItem = mediaItem;
                mediaList.removeIf(m -> m.getId().equals(finalMediaItem.getId()));
            }
            mediaItem.setPost(null);
            mediaItemRepository.delete(mediaItem);
            mediaItemRepository.flush();

            if (mediaList == null || mediaList.isEmpty()) {
                deletePostWithDependencies(post);
            } else {
                postRepository.saveAndFlush(post);
            }
        } else {
            deletePostWithDependencies(post);
        }
    }

    private void deletePostWithDependencies(Post post) {
        commentService.deleteAll(commentRepository.findByPostId(post.getId()));
        notificationService.deleteAllByPost(post);

        if (post.getMediaItem() != null && !post.getMediaItem().isEmpty()) {
            for (MediaItem m : post.getMediaItem()) {
                m.setPost(null);
            }
            mediaItemRepository.deleteAll(post.getMediaItem());
            post.getMediaItem().clear();
            mediaItemRepository.flush();
        }

        postRepository.delete(post);
        postRepository.flush();
    }

    @Transactional
    @Override
    public PostResponseDto savePostToDatabase(PostRequestDto postRequest) {
        return savePostToDatabase(postRequest, null, null);
    }

    @Transactional
    @Override
    public PostResponseDto savePostToDatabase(PostRequestDto postRequest, String clientIp, String cfCountry) {
        PostResponseDto response = new PostResponseDto();
        UserProfile authenticatedUser = userProfileService.findById(postRequest.getAccountId())
                .orElseThrow(() -> new UserNotFoundException("Authenticated user not found"));
        if (!jwtUtil.isTokenValid(postRequest.getAccessToken())) {
            response.setError(true);
            response.setMessage("Invalid access token");
            return response;
        }

        Post post = new Post();
        post.setAllowComments(postRequest.getAllowComments());
        post.setAccount(authenticatedUser);
        post.setPostText(postRequest.getPostText());
        post.setVideoUrl(postRequest.getVideoUrl());
        post.setVideoImgUrl(postRequest.getVideoImgUrl());
        post.setIsAnonymous(postRequest.getIsAnonymous());

        List<MediaItem> postImages = postRequest.getMediaItems().stream()
                .map(imageUrl -> {
                    MediaItem mediaItem = new MediaItem();
                    mediaItem.setImageUrl(imageUrl.getImageUrl());
                    mediaItem.setVideoUrl(imageUrl.getVideoUrl() != null ? imageUrl.getVideoUrl() : "");
                    mediaItem.setType(imageUrl.getType());
                    mediaItem.setPost(post);
                    return mediaItem;
                })
                .collect(Collectors.toList());
        mediaItemRepository.saveAll(postImages);
        post.setMediaItem(postImages);
        post.setCreatedAt(LocalDate.now());

        Post savedPost = postRepository.save(post);
        String authorCountry = resolveCountry(clientIp, cfCountry, null);
        recordPostCountry(savedPost.getId(), authenticatedUser.getId(), authorCountry);

        return response;
    }

    @Transactional
    @Override
    public PostResponseDto saveAudioToDatabase(PostRequestDto postRequest) {
        return saveAudioToDatabase(postRequest, null, null);
    }

    @Transactional
    @Override
    public PostResponseDto saveAudioToDatabase(PostRequestDto postRequest, String clientIp, String cfCountry) {
        PostResponseDto response = new PostResponseDto();

        if (!jwtUtil.isTokenValid(postRequest.getAccessToken())) {
            response.setError(true);
            response.setMessage("Invalid access token");
            return response;
        }

        UserProfile user = userProfileService.findById(postRequest.getAccountId())
                .orElseThrow(() -> new UserNotFoundException("User not found"));

        if (postRequest.getMediaItems() == null || postRequest.getMediaItems().isEmpty()) {
            response.setError(true);
            response.setMessage("Audio list is empty");
            return response;
        }

        Post post = new Post();
        post.setAccount(user);
        post.setAllowComments(postRequest.getAllowComments());
        post.setPostText(postRequest.getPostText());
        post.setCreatedAt(LocalDate.now());

        Media media = new Media();
        media.setType(MediaType.AUDIO);

        List<Audio> audios = postRequest.getMediaItems().stream()
                .map(item -> {
                    Audio audio = new Audio();
                    audio.setAudioUrl(item.getAudioUrl());
                    audio.setDuration(item.getDuration());
                    audio.setSelectedAudioFileName(item.getSelectedAudioFileName());
                    audio.setUserProfile(user);
                    audio.setMedia(media);
                    return audio;
                })
                .collect(Collectors.toList());

        media.setAudios(audios);

        Media savedMedia = mediaRepository.save(media);
        post.setMedia(savedMedia);

        Post savedPost = postRepository.save(post);
        String authorCountry = resolveCountry(clientIp, cfCountry, null);
        recordPostCountry(savedPost.getId(), user.getId(), authorCountry);

        response.setError(false);
        response.setMessage("Audio uploaded successfully");
        response.setPostId(savedPost.getId());

        return response;
    }

    @Override
    public UploadResponseDto uploadedFile(MultipartFile file, Long accountId, String accessToken) {
        if (!jwtUtil.isTokenValid(accessToken)) {
            return new UploadResponseDto(true, "Invalid access token", null);
        }

        String imageUrl = "public/" + saveFile(file, accountId);
        return new UploadResponseDto(false, "Upload successful", imageUrl);
    }

    @Override
    public Optional<Post> findById(Long id) {
        return postRepository.findById(id);
    }

    @Override
    public UploadResponseDto uploadedVideoFile(MultipartFile videoFile, MultipartFile file, long l, String accessToken) {
        if (!jwtUtil.isTokenValid(accessToken)) {
            return new UploadResponseDto(true, "Invalid access token", null);
        }

        String imageUrl = "public/" + saveFile(file, l);
        String videoUrl = "public/" + saveFile(videoFile, l);

        return new UploadResponseDto(false, "Upload successful", imageUrl, videoUrl);
    }

    private PostResponseDto createSuccessResponse() {
        PostResponseDto response = new PostResponseDto();
        response.setError(false);
        response.setMessage("Post edited successfully");
        return response;
    }

    private PostResponseDto createErrorResponse(String message) {
        PostResponseDto response = new PostResponseDto();
        response.setError(true);
        response.setMessage(message);
        return response;
    }

    @Override
    @Transactional(readOnly = true)
    public StreamResponseDto searchVideoPosts(String query, Long userId) {
        StreamResponseDto response = new StreamResponseDto();
        String trimmed = query != null ? query.trim() : "";

        if (trimmed.isEmpty()) {
            response.setError(false);
            response.setItems(Collections.emptyList());
            response.setViewMore(false);
            return response;
        }

        List<Post> items = postRepository.searchVideoPostsByText(
                trimmed,
                userId,
                ImageType.VIDEO,
                PageRequest.of(0, 50)
        );



        List<PostResponse> dtos = postMapper.converttoDto(items);
        populateShareCounts(items, dtos);
        response.setError(false);
        response.setItems(dtos);
        response.setViewMore(false);
        return response;
    }

    @Override
    public String saveFile(MultipartFile file, Long accountId) {
        if (file == null || file.isEmpty()) {
            return "";
        }

        try {
            Path uploadPath = Paths.get(uploadDir).toAbsolutePath().normalize();
            Files.createDirectories(uploadPath);

            String fileName = System.currentTimeMillis() + "_" + accountId + "_" + file.getOriginalFilename();
            Path targetLocation = uploadPath.resolve(fileName);

            Files.copy(file.getInputStream(), targetLocation, StandardCopyOption.REPLACE_EXISTING);
            return fileName;
        } catch (IOException ex) {
            throw new RuntimeException("Could not store file " + file.getOriginalFilename(), ex);
        }
    }

    @Override
    public boolean updateRepost(Long itemId, String userId) {
        Post item = postRepository.findById(itemId).orElse(null);
        if (item != null) {
            item.setRePostsCount(item.getRePostsCount() + 1);
            postRepository.save(item);
            return true;
        }
        return false;
    }

    @Override
    public List<MediaItemDTO> getAllSongs() {
        return MediaItemMapper.convertToMediaItemDTOList(mediaItemRepository.findByType(ImageType.MUSIC));
    }

    private Path getViewsFilePath() {
        return Paths.get(uploadDir).toAbsolutePath().normalize().resolve("post_views.txt");
    }

    private synchronized void ensureViewsLoaded() {
        if (viewsLoaded) return;
        viewsLoaded = true;
        Path filePath = getViewsFilePath();
        if (!Files.exists(filePath)) return;
        try {
            for (String line : Files.readAllLines(filePath)) {
                String[] parts = line.trim().split("\\|");
                if (parts.length == 2) {
                    postViewsMap.put(Long.parseLong(parts[0]), Integer.parseInt(parts[1]));
                }
            }
        } catch (Exception e) {
            System.err.println("Failed to load post views: " + e.getMessage());
        }
    }

    private synchronized void saveViewsToFile() {
        try {
            Path filePath = getViewsFilePath();
            Files.createDirectories(filePath.getParent());
            List<String> lines = new ArrayList<>();
            for (Map.Entry<Long, Integer> entry : postViewsMap.entrySet()) {
                lines.add(entry.getKey() + "|" + entry.getValue());
            }
            Files.write(filePath, lines);
        } catch (IOException e) {
            System.err.println("Failed to save post views: " + e.getMessage());
        }
    }

    @Override
    public void incrementViews(List<Long> postIds) {
        if (postIds == null || postIds.isEmpty()) return;
        ensureViewsLoaded();
        for (Long id : postIds) {
            postViewsMap.merge(id, 1, Integer::sum);
        }
        saveViewsToFile();
    }

    @Override
    public int getTotalViewsForPosts(List<Long> userPostIds) {
        ensureViewsLoaded();
        int total = 0;
        for (Long postId : userPostIds) {
            total += postViewsMap.getOrDefault(postId, 0);
        }
        return total;
    }

    private Path getPostCountriesPath() {
        return Paths.get(uploadDir).toAbsolutePath().normalize().resolve("post_countries.txt");
    }

    private Path getUserCountriesPath() {
        return Paths.get(uploadDir).toAbsolutePath().normalize().resolve("user_countries.txt");
    }

    private synchronized void ensureCountriesLoaded() {
        if (countriesLoaded) return;
        countriesLoaded = true;
        loadCountryFile(getPostCountriesPath(), postCountriesMap);
        loadCountryFile(getUserCountriesPath(), userCountriesMap);
    }

    private void loadCountryFile(Path path, Map<Long, String> target) {
        if (!Files.exists(path)) return;
        try {
            for (String line : Files.readAllLines(path)) {
                String[] parts = line.trim().split("\\|");
                if (parts.length == 2 && !parts[1].isBlank()) {
                    target.put(Long.parseLong(parts[0]), parts[1].trim().toUpperCase());
                }
            }
        } catch (Exception e) {
            System.err.println("Failed to load countries from " + path.getFileName() + ": " + e.getMessage());
        }
    }

    private synchronized void saveCountryFile(Path path, Map<Long, String> source) {
        try {
            Files.createDirectories(path.getParent());
            List<String> lines = new ArrayList<>(source.size());
            for (Map.Entry<Long, String> e : source.entrySet()) {
                lines.add(e.getKey() + "|" + e.getValue());
            }
            Files.write(path, lines);
        } catch (IOException e) {
            System.err.println("Failed to save countries to " + path.getFileName() + ": " + e.getMessage());
        }
    }

    private void recordPostCountry(Long postId, Long userId, String countryCode) {
        if (countryCode == null || countryCode.isBlank()) return;
        ensureCountriesLoaded();
        String code = countryCode.trim().toUpperCase();
        if (postId != null) {
            postCountriesMap.put(postId, code);
            saveCountryFile(getPostCountriesPath(), postCountriesMap);
        }
        if (userId != null) {
            userCountriesMap.put(userId, code);
            saveCountryFile(getUserCountriesPath(), userCountriesMap);
        }
    }

    @Override
    @Transactional(readOnly = true)
    public StreamResponseDto getItems(StreamRequestDto request) {
        return getItems(request, null, null);
    }

    @Override
    @Transactional(readOnly = true)
    public StreamResponseDto getItems(StreamRequestDto request, String clientIp, String cfCountry) {
        StreamResponseDto response = new StreamResponseDto();

        if (!jwtUtil.isTokenValid(request.getAccessToken())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "You are not authorized to get post Items ");
        }

        int limit = request.getLimit() > 0 ? request.getLimit() : 100;
        int offset = Math.max(0, request.getItemId());
        int page = offset / limit;

        String viewerCountry = resolveCountry(clientIp, cfCountry, request.getLanguage());
        if (viewerCountry != null) {
            ensureCountriesLoaded();
            if (!viewerCountry.equals(userCountriesMap.get(request.getAccountId()))) {
                userCountriesMap.put(request.getAccountId(), viewerCountry);
                saveCountryFile(getUserCountriesPath(), userCountriesMap);
            }
        }

        int fetchSize = limit * 2;
        Pageable pageable = PageRequest.of(page, fetchSize);
        List<Post> rawPosts = postRepository.findPostsWithoutMusic(
                request.getAccountId(),
                MediaType.AUDIO,
                pageable
        );

        List<Post> items = (viewerCountry != null)
                ? mixLocalAndInternationalInMemory(rawPosts, viewerCountry, limit)
                : rawPosts.stream().limit(limit).collect(Collectors.toList());

        List<PostResponse> feedDtos = postMapper.converttoDto(items);
        populateShareCounts(items, feedDtos);
        List<PostResponse> finalFeed = applyActiveBoosts(feedDtos);

        response.setError(false);
        response.setItems(finalFeed);
        response.setNotification(notificationService.notificationExists(request.getAccountId()));
        response.setViewMore(rawPosts.size() >= fetchSize);

        if (!items.isEmpty()) {
            response.setItemId(Integer.parseInt(String.valueOf(items.get(items.size() - 1).getId())));
        }

        return response;
    }

    private List<Post> mixLocalAndInternationalInMemory(List<Post> rawPosts, String viewerCountry, int limit) {
        ensureCountriesLoaded();
        ensureViewsLoaded();

        List<Post> mediaPosts = rawPosts.stream()
                .filter(p -> (p.getMediaItem() != null && !p.getMediaItem().isEmpty())
                        || (p.getVideoUrl() != null && !p.getVideoUrl().isBlank()))
                .collect(Collectors.toList());

        List<Post> localPosts = new ArrayList<>();
        List<Post> intlPosts = new ArrayList<>();

        for (Post p : mediaPosts) {
            String postCountry = detectPostCountry(p);
            if (viewerCountry.equalsIgnoreCase(postCountry)) {
                localPosts.add(p);
            } else {
                intlPosts.add(p);
            }
        }

        Comparator<Post> byScoreDesc = (a, b) -> Double.compare(scorePost(b), scorePost(a));
        localPosts.sort(byScoreDesc);
        intlPosts.sort(byScoreDesc);

        int half = limit / 2;
        List<Post> pickedLocal = localPosts.subList(0, Math.min(half, localPosts.size()));
        int maxIntl = limit - pickedLocal.size();
        List<Post> pickedIntl = intlPosts.subList(0, Math.min(maxIntl, intlPosts.size()));

        if (pickedLocal.size() + pickedIntl.size() < limit && localPosts.size() > pickedLocal.size()) {
            int extra = Math.min(limit - pickedIntl.size(), localPosts.size());
            pickedLocal = localPosts.subList(0, extra);
        }

        return interleaveOneToOne(pickedLocal, pickedIntl);
    }

    private String detectPostCountry(Post p) {
        String byPost = postCountriesMap.get(p.getId());
        if (byPost != null) return byPost;

        Long authorId = p.getAccount() != null ? p.getAccount().getId() : p.getFromUserId();
        if (authorId != null) {
            String byAuthor = userCountriesMap.get(authorId);
            if (byAuthor != null) return byAuthor;
        }

        if (p.getPostCountry() != null && p.getPostCountry().length() == 2) {
            return p.getPostCountry().toUpperCase();
        }

        String text = p.getPostText();
        if (text != null && !text.isBlank()) {
            if (text.chars().anyMatch(c -> c >= 0x0531 && c <= 0x058F)) return "AM";
            if (text.chars().anyMatch(c -> c >= 0x10A0 && c <= 0x10FF)) return "GE";
            if (text.chars().anyMatch(c -> c >= 0x0400 && c <= 0x04FF)) return "RU";
        }
        return null;
    }

    private double scorePost(Post p) {
        int likes = p.getLikes() != null ? p.getLikes().size() : 0;
        int comments = p.getCommentsCount();
        int views = postViewsMap.getOrDefault(p.getId(), 0);
        long daysOld = p.getCreatedAt() != null
                ? Math.max(0, ChronoUnit.DAYS.between(p.getCreatedAt(), LocalDate.now()))
                : 30;
        return (likes * 2.0 + comments * 3.0 + views * 0.2 + 1.0) / Math.pow(daysOld + 2.0, 1.3);
    }

    private List<Post> interleaveOneToOne(List<Post> local, List<Post> intl) {
        List<Post> result = new ArrayList<>(local.size() + intl.size());
        Set<Long> seenIds = new HashSet<>();

        int max = Math.max(local.size(), intl.size());
        for (int i = 0; i < max; i++) {
            if (i < local.size() && seenIds.add(local.get(i).getId())) {
                result.add(local.get(i));
            }
            if (i < intl.size() && seenIds.add(intl.get(i).getId())) {
                result.add(intl.get(i));
            }
        }
        return result;
    }

    private List<PostResponse> applyActiveBoosts(List<PostResponse> feedDtos) {
        if (feedDtos.isEmpty()) { return feedDtos; }
        ensureBoostsLoaded();

        LocalDateTime now = LocalDateTime.now();
        if (activeBoosts.entrySet().removeIf(entry -> !entry.getValue().expiresAt.isAfter(now))) {
            saveBoostsToFile();
        }

        if (activeBoosts.isEmpty()) {
            return feedDtos;
        }

        List<Post> boostedPosts = postRepository.findAllById(activeBoosts.keySet());
        List<PostResponse> proBoosts = new ArrayList<>();   // $10 / $70
        List<PostResponse> startBoosts = new ArrayList<>(); // $1 / $7

        for (Post bp : boostedPosts) {
            BoostInfo info = activeBoosts.get(bp.getId());
            if (info == null) continue;

            List<PostResponse> converted = postMapper.converttoDto(Collections.singletonList(bp));
            populateShareCounts(Collections.singletonList(bp), converted);
            if (!converted.isEmpty()) {
                if (info.boostLevel >= 2) {
                    proBoosts.add(converted.get(0));
                } else {
                    startBoosts.add(converted.get(0));
                }
            }
        }

        List<PostResponse> regularDtos = new ArrayList<>();
        for (PostResponse dto : feedDtos) {
            if (!activeBoosts.containsKey(dto.getId())) {
                regularDtos.add(dto);
            }
        }

        List<PostResponse> finalFeed = new ArrayList<>();
        Set<Long> insertedBoostIds = new HashSet<>();
        int proIndex = 0;
        int startIndex = 0;
        int sinceLastBoost = 0;

        int proInterval = 6;   // через каждые 6 обычных постов ($10 / $70)
        int startInterval = 8; // через каждые 8 обычных постов ($1 / $7)

        for (PostResponse postDto : regularDtos) {
            finalFeed.add(postDto);
            sinceLastBoost++;

            if (!proBoosts.isEmpty() && sinceLastBoost >= proInterval) {
                PostResponse boostDto = proBoosts.get(proIndex % proBoosts.size());
                finalFeed.add(boostDto);
                insertedBoostIds.add(boostDto.getId());
                proIndex++;
                sinceLastBoost = 0;
            } else if (!startBoosts.isEmpty() && sinceLastBoost >= startInterval) {
                PostResponse boostDto = startBoosts.get(startIndex % startBoosts.size());
                finalFeed.add(boostDto);
                insertedBoostIds.add(boostDto.getId());
                startIndex++;
                sinceLastBoost = 0;
            }
        }

        // Если лента короткая (< 6 или < 8 постов), гарантируем показ всех активных бустов
        for (PostResponse proDto : proBoosts) {
            if (insertedBoostIds.add(proDto.getId())) {
                finalFeed.add(proDto);
            }
        }
        for (PostResponse startDto : startBoosts) {
            if (insertedBoostIds.add(startDto.getId())) {
                finalFeed.add(startDto);
            }
        }

        return finalFeed;
    }

    private String resolveCountry(String clientIp, String cfCountry, String language) {
        if (cfCountry != null && cfCountry.length() == 2 && !"XX".equalsIgnoreCase(cfCountry) && !"T1".equalsIgnoreCase(cfCountry)) {
            return cfCountry.toUpperCase();
        }
        String byIp = resolveCountryByIp(clientIp);
        if (byIp != null) {
            return byIp;
        }
        if (language == null) return null;
        return switch (language.toLowerCase()) {
            case "hy" -> "AM";
            case "ru" -> "RU";
            case "uk" -> "UA";
            case "ka" -> "GE";
            default -> null;
        };
    }

    private String resolveCountryByIp(String clientIp) {
        // Здесь можно подключить MaxMind GeoLite2 Country (DatabaseReader.country(InetAddress.getByName(clientIp)))
        return null;
    }

    @Override
    @Transactional(readOnly = true)
    public PostResponse getItemInfo(
            Long accountId,
            String accessToken,
            Long itemId,
            String language) {

        Post item = postRepository
                .findById(itemId)
                .orElseThrow(() ->
                        new RuntimeException("Item not found: " + itemId));

        incrementViews(Collections.singletonList(item.getId()));

        List<PostResponse> converted = postMapper.converttoDto(Collections.singletonList(item));
        populateShareCounts(Collections.singletonList(item), converted);
        if (converted.isEmpty()) {
            throw new RuntimeException("Item not found: " + itemId);
        }

        return converted.get(0);
    }

    @Override
    public Post updateItem(Post item) {
        return postRepository.save(item);
    }

    private void populateShareCounts(List<Post> posts, List<PostResponse> dtos) {
        for (int i = 0; i < posts.size() && i < dtos.size(); i++) {
            Post p = posts.get(i);
            PostResponse dto = dtos.get(i);
            int dbCount = p.getRePostsCount();
            int memCount = com.example.streamusserver.controller.ChatController.POST_SHARE_COUNTS.getOrDefault(p.getId(), 0);
            dto.setShareCount(Math.max(dbCount, memCount)); // или dto.setRePostsCount(...) — в зависимости от поля в PostResponse
        }
    }
}