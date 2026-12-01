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
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

import com.example.streamusserver.repository.UserBlockRepository;
import java.util.HashSet;
import java.util.Set;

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

    @Transactional
    @Override
    public PostResponseDto editPost(PostRequestDto postRequest) {
        // Token validation
        if (!jwtUtil.isTokenValid(postRequest.getAccessToken())) {
            return createErrorResponse("Invalid access token");
        }

        // Fetch user
        UserProfile authenticatedUser = userProfileService.findById(postRequest.getAccountId())
                .orElseThrow(() -> new UserNotFoundException("User not found"));

//        Post post = postMapper.toEntity(postRequest, authenticatedUser);
//        post.setMediaItem(postRequest.getMediaItems());
//
//        postRepository.save(post);

        return createSuccessResponse();
    }

  /*  @Transactional
    public void deletePost(HideItemRequestDto itemRequestDto) {
        if (!jwtUtil.isTokenValid(itemRequestDto.getAccessToken())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "You are not authorized to get post Items ");
        }
        UserProfile user = userProfileService.findById(itemRequestDto.getUserId())
                .orElseThrow(() -> new UserNotFoundException(itemRequestDto.getUserId().toString()));
        Post post = findById(itemRequestDto.getPostId())
                .orElseThrow(() -> new PostNotFoundException(itemRequestDto.getPostId()));

        if (itemRequestDto.getType().equalsIgnoreCase(ImageType.PHOTO.name())) {
            MediaItem mediaItem = mediaItemRepository.findByImageUrl(itemRequestDto.getItemUrl());

            List<MediaItem> mediaList = post.getMediaItem();

            boolean removed = mediaList.remove(mediaItem);
            if (removed) {
                post.setMediaItem(mediaList);
                if (!mediaList.isEmpty()) {

                    postRepository.save(post); // Update the post

                } else {
                    commentService.deleteAll(commentRepository.findByPostId(post.getId()));
                    notificationService.deleteAllByPost(post);
                    postRepository.delete(post);
                }
                mediaItemRepository.delete(mediaItem); // Delete from DB
            }
        } else {
            mediaItemRepository.deleteByVideoUrl(itemRequestDto.getItemUrl());
        }
    }  */

  /*  @Transactional
    public void deletePost(HideItemRequestDto itemRequestDto) {
        if (!jwtUtil.isTokenValid(itemRequestDto.getAccessToken())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "You are not authorized to delete items");
        }
        UserProfile user = userProfileService.findById(itemRequestDto.getUserId())
                .orElseThrow(() -> new UserNotFoundException(itemRequestDto.getUserId().toString()));

        Long targetId = itemRequestDto.getPostId();
        MediaItem mediaItem = null;
        Post post = null;

        // 1. Сначала проверяем, пришёл ли ID медиафайла (из сетки профиля)
        if (targetId != null) {
            mediaItem = mediaItemRepository.findById(targetId).orElse(null);
        }

        // Если по ID не нашли — пробуем найти по URL (photo или video)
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
            // 2. Иначе это удаление целого поста из ленты новостей (передан postId)
            post = findById(targetId)
                    .orElseThrow(() -> new PostNotFoundException(targetId));
        }

        if (post == null) {
            throw new PostNotFoundException(targetId);
        }

        // Проверка прав владельца поста
        if (post.getAccount() != null && !post.getAccount().getId().equals(user.getId())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "You can only delete your own posts");
        }

        if (mediaItem != null) {
            // Удаляем конкретное фото или видео из поста
            List<MediaItem> mediaList = post.getMediaItem();
            if (mediaList != null) {
                mediaList.remove(mediaItem);
            }
            mediaItem.setPost(null);
            mediaItemRepository.delete(mediaItem);

            boolean hasRemainingMedia = mediaList != null && !mediaList.isEmpty();
            boolean hasText = post.getPostText() != null && !post.getPostText().trim().isEmpty();

            if (hasRemainingMedia || hasText) {
                postRepository.save(post);
            } else {
                deletePostWithDependencies(post);
            }
        } else {
            // Удаляем весь пост целиком (из ленты новостей)
            deletePostWithDependencies(post);
        }
    }  */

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

            // Если в посте больше не осталось медиа — удаляем сам пост целиком вместе с описанием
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

        post.setAccount(authenticatedUser);
        post.setPostText(postRequest.getPostText());
        post.setVideoUrl(postRequest.getVideoUrl());
        post.setVideoImgUrl(postRequest.getVideoImgUrl());

        // Process and add images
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

        // ✅ Token validation
        if (!jwtUtil.isTokenValid(postRequest.getAccessToken())) {
            response.setError(true);
            response.setMessage("Invalid access token");
            return response;
        }

        // ✅ User check
        UserProfile user = userProfileService.findById(postRequest.getAccountId())
                .orElseThrow(() -> new UserNotFoundException("User not found"));

        // ❗ Validation media
        if (postRequest.getMediaItems() == null || postRequest.getMediaItems().isEmpty()) {
            response.setError(true);
            response.setMessage("Audio list is empty");
            return response;
        }

        // ✅ Create Post
        Post post = new Post();
        post.setAccount(user);
        post.setPostText(postRequest.getPostText());
        post.setCreatedAt(LocalDate.now());

        // ✅ Create Media
        Media media = new Media();
        media.setType(MediaType.AUDIO);

        // ✅ Create Audio list + կապ Media-ի հետ
        List<Audio> audios = postRequest.getMediaItems().stream()
                .map(item -> {
                    Audio audio = new Audio();
                    audio.setAudioUrl(item.getAudioUrl());
                    audio.setDuration(item.getDuration());
                    audio.setSelectedAudioFileName(item.getSelectedAudioFileName());
                    audio.setUserProfile(user);
                    audio.setMedia(media); // 🔥 ամենակարևորը
                    return audio;
                })
                .collect(Collectors.toList());

        // ✅ Կապ Media ↔ Audio
        media.setAudios(audios);

        // ✅ Save (cascade եթե ունես՝ կպահի նաև audios)
        Media savedMedia = mediaRepository.save(media);

        // ✅ Attach to post
        post.setMedia(savedMedia);

        Post savedPost = postRepository.save(post);

        // ✅ Response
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
    public StreamResponseDto searchVideoPosts(String query) {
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
                ImageType.VIDEO,
                PageRequest.of(0, 50)
        );
        System.out.println("SHORTS SEARCH: query='" + trimmed + "', found=" + items.size());

        response.setError(false);
        response.setItems(postMapper.converttoDto(items));
        response.setViewMore(false);
        return response;
    }

    @Override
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
    }

    public String saveFile(MultipartFile file, Long accountId) {
        if (file == null || file.isEmpty()) {
            return "";
        }

        try {
            // Ensure directory exists
            Path uploadPath = Paths.get(uploadDir).toAbsolutePath().normalize();
            Files.createDirectories(uploadPath);

            // Generate unique filename
            String fileName = System.currentTimeMillis() + "_" + accountId + "_" + file.getOriginalFilename();
            Path targetLocation = uploadPath.resolve(fileName);

            // Copy file to target location
            Files.copy(file.getInputStream(), targetLocation, StandardCopyOption.REPLACE_EXISTING);

            return fileName;
        } catch (IOException ex) {
            throw new RuntimeException("Could not store file " + file.getOriginalFilename(), ex);
        }

    }

  /*  public StreamResponseDto getItems(StreamRequestDto request) {
        StreamResponseDto response = new StreamResponseDto();

        if (!jwtUtil.isTokenValid(request.getAccessToken())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "You are not authorized to get post Items ");
        }

        // Get items with pagination
        Pageable pageable = PageRequest.of(0, request.getLimit());
        List<Post> items;

        if (request.getItemId() == 0) {
            // Fresh load or refresh
            items = postRepository.findPostsWithoutMusic(request.getAccountId(), MediaType.AUDIO, pageable);
        } else {
            // Load more (pagination)
            items = postRepository.findPostsWithoutMusic(
                    Long.valueOf(request.getItemId()),
                    MediaType.AUDIO,
                    pageable
            );
        }


        // Set response
        response.setError(false);
        response.setItems(postMapper.converttoDto(items));
        response.setNotification(notificationService.notificationExists(request.getAccountId()));
        response.setViewMore(items.size() >= request.getLimit());

        // Set last item ID for next pagination
        if (!items.isEmpty()) {
            response.setItemId(Integer.parseInt(String.valueOf(items.get(items.size() - 1).getId())));
        }

        return response;
    }  */

  /*  public StreamResponseDto getItems(StreamRequestDto request) {
        StreamResponseDto response = new StreamResponseDto();

        if (!jwtUtil.isTokenValid(request.getAccessToken())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "You are not authorized to get post Items ");
        }

        Pageable pageable = PageRequest.of(0, request.getLimit());
        List<Post> items;

        if (request.getItemId() == 0) {
            items = postRepository.findPostsWithoutMusic(request.getAccountId(), MediaType.AUDIO, pageable);
        } else {
            items = postRepository.findPostsWithoutMusic(
                    Long.valueOf(request.getItemId()),
                    MediaType.AUDIO,
                    pageable
            );
        }

        // Исключаем посты, фото и видео заблокированных пользователей
        if (false) {
            Set<Long> blockedUserIds = new HashSet<>(
                    userBlockRepository.findAllBlockedUserIds(request.getAccountId())
            );

            if (!blockedUserIds.isEmpty()) {
                items = items.stream()
                        .filter(post -> post.getAccount() == null
                                || !blockedUserIds.contains(post.getAccount().getId()))
                        .collect(Collectors.toList());
            }
        }

        response.setError(false);
        response.setItems(postMapper.converttoDto(items));
        response.setNotification(notificationService.notificationExists(request.getAccountId()));
        response.setViewMore(items.size() >= request.getLimit());

        if (!items.isEmpty()) {
            response.setItemId(Integer.parseInt(String.valueOf(items.get(items.size() - 1).getId())));
        }

        return response;
    }  */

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


        PostResponse postResponse=PostMapper.mapToDto(item);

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

