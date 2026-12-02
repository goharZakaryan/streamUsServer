package com.example.streamusserver.post.postService.impl;

import com.example.streamusserver.dto.MediaItemDTO;
import com.example.streamusserver.exception.PostNotFoundException;
import com.example.streamusserver.exception.UserNotFoundException;
import com.example.streamusserver.model.UserProfile;
import com.example.streamusserver.notification.service.NotificationService;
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
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

import com.example.streamusserver.post.dto.request.BoostRequestDto;
import java.time.LocalDateTime;
import org.springframework.scheduling.annotation.Scheduled;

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
    // В поля PostServiceImpl:
    private final Map<Long, BoostInfo> activeBoosts = new ConcurrentHashMap<>();

    private volatile boolean boostsLoaded = false;

    @Transactional
    @Override
    public PostResponseDto editPost(PostRequestDto postRequest) {
        if (!jwtUtil.isTokenValid(postRequest.getAccessToken())) {
            return createErrorResponse("Invalid access token");
        }

        UserProfile authenticatedUser = userProfileService.findById(postRequest.getAccountId())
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

    @Scheduled(fixedRate = 60000) // проверка каждую минуту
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
    public PostResponseDto savePostToDatabase(PostRequestDto postRequest) {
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
        postRepository.save(post);
        return response;
    }

    @Transactional
    public PostResponseDto saveAudioToDatabase(PostRequestDto postRequest) {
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

        if (!items.isEmpty()) {
            List<Long> ids = items.stream()
                    .map(Post::getId)
                    .collect(Collectors.toList());
            incrementViews(ids);
        }

        List<PostResponse> dtos = postMapper.converttoDto(items);
        System.out.println("SHORTS SEARCH: query='" + trimmed + "', userId=" + userId
                + ", dbFound=" + items.size() + ", dtoSize=" + dtos.size());

        if (items.isEmpty()) {
            postRepository.findAll(PageRequest.of(0, 5)).forEach(p -> {
                String miInfo = p.getMediaItem() == null ? "null" : p.getMediaItem().stream()
                        .map(m -> "{type=" + m.getType() + ", img='" + m.getImageUrl() + "', vid='" + m.getVideoUrl() + "'}")
                        .collect(Collectors.joining(", "));
                System.out.println("SAMPLE POST id=" + p.getId()
                        + " | text='" + p.getPostText() + "'"
                        + " | mediaItems=[" + miInfo + "]");
            });
        }

        response.setError(false);
        response.setItems(dtos);
        response.setViewMore(false);
        return response;
    }

   /* @Override
    public StreamResponseDto getItems(StreamRequestDto request) {
        StreamResponseDto response = new StreamResponseDto();

        if (!jwtUtil.isTokenValid(request.getAccessToken())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "You are not authorized to get post Items ");
        }

        int page = (request.getLimit() > 0 && request.getItemId() > 0)
                ? request.getItemId() / request.getLimit()
                : 0;
        Pageable pageable = PageRequest.of(page, request.getLimit());

        List<Post> items = postRepository.findPostsWithoutMusic(
                request.getAccountId(),
                MediaType.AUDIO,
                pageable
        );

        response.setError(false);
        response.setItems(postMapper.converttoDto(items));
        response.setNotification(notificationService.notificationExists(request.getAccountId()));
        response.setViewMore(items.size() >= request.getLimit());

        if (!items.isEmpty()) {
            response.setItemId(Integer.parseInt(String.valueOf(items.get(items.size() - 1).getId())));
        }

        return response;
    }  */

  /*  @Override
    @Transactional(readOnly = true)
    public StreamResponseDto getItems(StreamRequestDto request) {
        StreamResponseDto response = new StreamResponseDto();

        if (!jwtUtil.isTokenValid(request.getAccessToken())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "You are not authorized to get post Items ");
        }

        int page = (request.getLimit() > 0 && request.getItemId() > 0)
                ? request.getItemId() / request.getLimit()
                : 0;
        Pageable pageable = PageRequest.of(page, request.getLimit());

        List<Post> items = postRepository.findPostsWithoutMusic(
                request.getAccountId(),
                MediaType.AUDIO,
                pageable
        );

        List<PostResponse> feedDtos = postMapper.converttoDto(items);

        // Очищаем истёкшие бусты
        LocalDateTime now = LocalDateTime.now();
        activeBoosts.entrySet().removeIf(entry -> !entry.getValue().expiresAt.isAfter(now));

        List<PostResponse> finalFeed;
        if (activeBoosts.isEmpty()) {
            finalFeed = feedDtos;
        } else {
            List<Post> boostedPosts = postRepository.findAllById(activeBoosts.keySet());
            List<PostResponse> proBoosts = new ArrayList<>();   // $10 / $70
            List<PostResponse> startBoosts = new ArrayList<>(); // $1 / $7

            for (Post bp : boostedPosts) {
                BoostInfo info = activeBoosts.get(bp.getId());
                if (info == null) continue;

                List<PostResponse> converted = postMapper.converttoDto(Collections.singletonList(bp));
                if (!converted.isEmpty()) {
                    if (info.boostLevel >= 2) {
                        proBoosts.add(converted.get(0));
                    } else {
                        startBoosts.add(converted.get(0));
                    }
                }
            }

            finalFeed = new ArrayList<>();
            int proIndex = 0;
            int startIndex = 0;

            for (int i = 0; i < feedDtos.size(); i++) {
                finalFeed.add(feedDtos.get(i));

                int position = i + 1;
                if (!proBoosts.isEmpty() && position % 3 == 0) {
                    finalFeed.add(proBoosts.get(proIndex % proBoosts.size()));
                    proIndex++;
                } else if (!startBoosts.isEmpty() && position % 6 == 0) {
                    finalFeed.add(startBoosts.get(startIndex % startBoosts.size()));
                    startIndex++;
                }
            }
        }

        response.setError(false);
        response.setItems(finalFeed);
        response.setNotification(notificationService.notificationExists(request.getAccountId()));
        response.setViewMore(items.size() >= request.getLimit());

        if (!items.isEmpty()) {
            response.setItemId(Integer.parseInt(String.valueOf(items.get(items.size() - 1).getId())));
        }

        return response;
    }  */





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

    private final Map<Long, Integer> postViewsMap = new ConcurrentHashMap<>();
    private volatile boolean viewsLoaded = false;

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

    @Override
    @Transactional(readOnly = true)
    public StreamResponseDto getItems(StreamRequestDto request) {
        StreamResponseDto response = new StreamResponseDto();

        if (!jwtUtil.isTokenValid(request.getAccessToken())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "You are not authorized to get post Items ");
        }

        int page = (request.getLimit() > 0 && request.getItemId() > 0)
                ? request.getItemId() / request.getLimit()
                : 0;
        Pageable pageable = PageRequest.of(page, request.getLimit());

        List<Post> items = postRepository.findPostsWithoutMusic(
                request.getAccountId(),
                MediaType.AUDIO,
                pageable
        );


        if (!items.isEmpty()) {
            List<Long> viewedPostIds = items.stream()
                    .map(Post::getId)
                    .collect(Collectors.toList());
        }

        List<PostResponse> feedDtos = postMapper.converttoDto(items);
        // Обычные посты всегда: свежие сверху, старые снизу
        feedDtos.sort((a, b) -> Long.compare(b.getId(), a.getId()));

        ensureBoostsLoaded();

        LocalDateTime now = LocalDateTime.now();
        if (activeBoosts.entrySet().removeIf(entry -> !entry.getValue().expiresAt.isAfter(now))) {
            saveBoostsToFile();
        }

        List<PostResponse> finalFeed;
        if (activeBoosts.isEmpty()) {
            finalFeed = feedDtos;
        } else {
            List<Post> boostedPosts = postRepository.findAllById(activeBoosts.keySet());
            List<PostResponse> proBoosts = new ArrayList<>();   // $10 / $70
            List<PostResponse> startBoosts = new ArrayList<>(); // $1 / $7

            for (Post bp : boostedPosts) {
                BoostInfo info = activeBoosts.get(bp.getId());
                if (info == null) continue;

                List<PostResponse> converted = postMapper.converttoDto(Collections.singletonList(bp));
                if (!converted.isEmpty()) {
                    if (info.boostLevel >= 2) {
                        proBoosts.add(converted.get(0));
                    } else {
                        startBoosts.add(converted.get(0));
                    }
                }
            }

            // Оставляем в обычном потоке только НЕ-бустнутые посты,
            // чтобы оригинал не шёл рядом со своей буст-копией
            List<PostResponse> regularDtos = new ArrayList<>();
            for (PostResponse dto : feedDtos) {
                if (!activeBoosts.containsKey(dto.getId())) {
                    regularDtos.add(dto);
                }
            }
            if (regularDtos.isEmpty()) {
                regularDtos = feedDtos;
            }

            finalFeed = new ArrayList<>();
            int proIndex = 0;
            int startIndex = 0;
            int sinceLastBoost = 0;

            int proInterval = 6;   // через каждые 6 обычных постов ($10 / $70)
            int startInterval = 8; // через каждые 8 обычных постов ($1 / $7)

            for (PostResponse postDto : regularDtos) {
                finalFeed.add(postDto);
                sinceLastBoost++;

                if (!proBoosts.isEmpty() && sinceLastBoost >= proInterval) {
                    finalFeed.add(proBoosts.get(proIndex % proBoosts.size()));
                    proIndex++;
                    sinceLastBoost = 0;
                } else if (!startBoosts.isEmpty() && sinceLastBoost >= startInterval) {
                    finalFeed.add(startBoosts.get(startIndex % startBoosts.size()));
                    startIndex++;
                    sinceLastBoost = 0;
                }
            }
        }

        response.setError(false);
        response.setItems(finalFeed);
        response.setNotification(notificationService.notificationExists(request.getAccountId()));
        response.setViewMore(items.size() >= request.getLimit());

        if (!items.isEmpty()) {
            response.setItemId(Integer.parseInt(String.valueOf(items.get(items.size() - 1).getId())));
        }



        return response;
    }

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

        PostResponse postResponse = PostMapper.mapToDto(item);

        List<CommentResponseDto> comments =
                commentService
                        .getCommentsByPostId(itemId);

        postResponse.setComments(comments);

        return postResponse;
    }

    public Post updateItem(Post item) {
        return postRepository.save(item);
    }
}

