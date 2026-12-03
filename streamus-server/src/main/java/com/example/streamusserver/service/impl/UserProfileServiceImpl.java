package com.example.streamusserver.service.impl;

import com.example.streamusserver.config.EmailConfig;
import com.example.streamusserver.dto.*;
import com.example.streamusserver.dto.reduest.FollowersRequestDto;
import com.example.streamusserver.mapper.UserProfileMapper;
import com.example.streamusserver.model.UserProfile;
import com.example.streamusserver.post.dto.response.UploadResponseDto;
import com.example.streamusserver.post.mapper.MediaItemMapper;
import com.example.streamusserver.post.model.Audio;
import com.example.streamusserver.post.model.Media;
import com.example.streamusserver.post.model.MediaItem;
import com.example.streamusserver.post.model.Post;
import com.example.streamusserver.post.model.enums.ImageType;
import com.example.streamusserver.post.postService.PostService;
import com.example.streamusserver.post.repository.MediaItemRepository;
import com.example.streamusserver.post.repository.PostRepository;
import com.example.streamusserver.repository.UserProfileRepository;
import com.example.streamusserver.security.JwtUtil;
import com.example.streamusserver.service.FollowRequestService;
import com.example.streamusserver.service.UserProfileService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Lazy;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.*;
import java.util.stream.Collectors;

import org.springframework.data.domain.PageRequest;
import java.util.Collections;

import com.example.streamusserver.post.repository.AudioRepository;
import com.example.streamusserver.post.repository.CommentRepository;
import com.example.streamusserver.post.repository.LikeRepository;
import com.example.streamusserver.post.repository.MediaRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

import com.example.streamusserver.post.repository.UserAudioRepository;


@Service
@RequiredArgsConstructor
public class UserProfileServiceImpl implements UserProfileService {

    private final UserAudioRepository userAudioRepository;

    private final LikeRepository likeRepository;
    private final CommentRepository commentRepository;
    private final AudioRepository audioRepository;
    private final MediaRepository mediaRepository;

    @PersistenceContext
    private EntityManager entityManager;

    private final EmailConfig emailConfig;
    private final MediaItemMapper mediaItemMapper;
    @Autowired
    @Lazy
    private  PostService postService;
    private final AuthenticationManager authenticationManager;
    private final JwtUtil jwtUtil;
    private final UserProfileRepository userProfileRepository;
    private final PasswordEncoder passwordEncoder;
    private final UserProfileMapper userProfileMapper;
    private final MediaItemRepository mediaItemRepository;
    @Autowired
    @Lazy
    private FollowRequestService followRequestService;

    private final PostRepository postRepository;

    @Value("${file.path}")
    private String uploadDir;

    @Value("${file.path}")
    private String sourceDir;

    /**
     * Retrieves the current user's profile.
     *
     * @return UserProfile of the current user or null if no user is authenticated
     */
    @Override
    public UserProfile getUserProfile() {
        // TODO: Implement actual user profile retrieval logic
        // Typically, this would involve getting the current authenticated user from SecurityContextHolder
        return null;
    }

    @Override
    @Transactional
    public void deleteAccountCompletely(Long accountId, String accessToken) {
        UserProfile user = userProfileRepository.findById(accountId)
                .orElseThrow(() -> new NoSuchElementException("User not found"));

        // 1. Собираем все URL медиафайлов и ID до удаления
        List<String> fileUrls = new ArrayList<>();
        fileUrls.add(user.getPhotoUrl());

        List<Post> userPosts = postRepository.findAllByAccountId(accountId);
        List<Long> mediaIds = new ArrayList<>();

        for (Post post : userPosts) {
            fileUrls.add(post.getPostImg());
            fileUrls.add(post.getVideoImgUrl());
            fileUrls.add(post.getVideoUrl());

            if (post.getMedia() != null) {
                Long mediaId = post.getMedia().getId();
                mediaIds.add(mediaId);

                List<String> videoUrls = entityManager.createQuery(
                                "SELECT v.videoUrl FROM Video v WHERE v.post.id = :mediaId", String.class)
                        .setParameter("mediaId", mediaId)
                        .getResultList();
                fileUrls.addAll(videoUrls);
            }

            // Очищаем join-таблицу post_media_item, если она есть
            if (post.getMediaItem() != null) {
                post.getMediaItem().clear();
            }
        }

        List<Audio> userAudios = audioRepository.findAllByUserProfileId(accountId);
        for (Audio audio : userAudios) {
            fileUrls.add(audio.getAudioUrl());
        }

        // Сбрасываем очистку join-таблицы и очищаем кэш Hibernate, чтобы не было TransientObjectException
        entityManager.flush();
        entityManager.clear();

        // 2. Удаляем все лайки
        likeRepository.deleteByCommentPostAccountId(accountId);
        likeRepository.deleteByCommentUserId(accountId);
        likeRepository.deleteByPostAccountId(accountId);
        likeRepository.deleteByUserId(accountId);

        // 3. Удаляем комментарии (сначала ответы, затем корневые)
        entityManager.createQuery(
                        "DELETE FROM Comment c WHERE c.parentComment IS NOT NULL AND (c.user.id = :accountId OR c.post.account.id = :accountId)")
                .setParameter("accountId", accountId)
                .executeUpdate();
        entityManager.createQuery(
                        "DELETE FROM Comment c WHERE c.user.id = :accountId OR c.post.account.id = :accountId")
                .setParameter("accountId", accountId)
                .executeUpdate();

        // 4. Удаляем аудио, видео, MediaItem, посты и Media
        audioRepository.deleteAllByUserProfileId(accountId);
        if (!mediaIds.isEmpty()) {
            entityManager.createQuery("DELETE FROM Audio a WHERE a.media.id IN :mediaIds")
                    .setParameter("mediaIds", mediaIds)
                    .executeUpdate();
            entityManager.createQuery("DELETE FROM Video v WHERE v.post.id IN :mediaIds")
                    .setParameter("mediaIds", mediaIds)
                    .executeUpdate();
        }

        entityManager.createQuery("DELETE FROM MediaItem m WHERE m.post.account.id = :accountId")
                .setParameter("accountId", accountId)
                .executeUpdate();

     /*   entityManager.createNativeQuery(
                        "DELETE FROM notifications WHERE post_id IN (SELECT id FROM post WHERE account_id = ?1)")
                .setParameter(1, accountId)
                .executeUpdate(); */

        entityManager.createNativeQuery(
                        "DELETE FROM notifications WHERE user_profile_id = ?1 " +
                                "OR sender_id = ?1 " +
                                "OR recipient_id = ?1 " +
                                "OR post_id IN (SELECT id FROM post WHERE account_id = ?1) " +
                                "OR comment_id IN (SELECT id FROM comment WHERE user_id = ?1 OR post_id IN (SELECT id FROM post WHERE account_id = ?1))")
                .setParameter(1, accountId)
                .executeUpdate();

        entityManager.createQuery("DELETE FROM Post p WHERE p.account.id = :accountId")
                .setParameter("accountId", accountId)
                .executeUpdate();

        if (!mediaIds.isEmpty()) {
            entityManager.createQuery("DELETE FROM Media m WHERE m.id IN :mediaIds")
                    .setParameter("mediaIds", mediaIds)
                    .executeUpdate();
        }

      /*  entityManager.createQuery(
                        "DELETE FROM FollowRequest f WHERE f.follower.id = :accountId OR f.following.id = :accountId")
                .setParameter("accountId", accountId)
                .executeUpdate();  */

        entityManager.createNativeQuery(
                        "DELETE FROM friend_requests WHERE follower_id = ?1 OR following_id = ?1")
                .setParameter(1, accountId)
                .executeUpdate();

        entityManager.createNativeQuery(
                        "DELETE FROM friend_requests WHERE follower_id = ?1 OR following_id = ?1")
                .setParameter(1, accountId)
                .executeUpdate();

        entityManager.createNativeQuery(
                        "DELETE FROM guests WHERE guest_to_id = ?1 OR guest_user_id = ?1")
                .setParameter(1, accountId)
                .executeUpdate();

        List<String> storyUrls = entityManager.createQuery(
                        "SELECT s.mediaUrl FROM Story s WHERE s.userId = :accountId", String.class)
                .setParameter("accountId", accountId)
                .getResultList();
        fileUrls.addAll(storyUrls);

        entityManager.createNativeQuery(
                        "DELETE FROM likes WHERE story_id IN (SELECT id FROM stories WHERE user_id = ?1)")
                .setParameter(1, accountId)
                .executeUpdate();

        entityManager.createNativeQuery(
                        "DELETE FROM stories_viewed_by WHERE viewed_by_id = ?1 OR story_id IN (SELECT id FROM stories WHERE user_id = ?1)")
                .setParameter(1, accountId)
                .executeUpdate();

        entityManager.createNativeQuery(
                        "DELETE FROM stories WHERE user_id = ?1")
                .setParameter(1, accountId)
                .executeUpdate();


        // 5. Удаляем профиль пользователя
        entityManager.createQuery("DELETE FROM UserProfile u WHERE u.id = :accountId")
                .setParameter("accountId", accountId)
                .executeUpdate();

        // 6. Удаляем физические файлы с диска
        for (String fileUrl : fileUrls) {
            deletePhysicalFile(fileUrl);
        }
    }

    private void deletePhysicalFile(String fileUrl) {
        if (fileUrl == null || fileUrl.isBlank()) return;
        try {
            String relativePath = fileUrl.contains("/public/")
                    ? fileUrl.substring(fileUrl.indexOf("/public/") + "/public/".length())
                    : Paths.get(URI.create(fileUrl).getPath()).getFileName().toString();

            Path baseDir = Paths.get(uploadDir).toAbsolutePath().normalize();
            Path target = baseDir.resolve(relativePath).normalize();
            if (target.startsWith(baseDir)) {
                Files.deleteIfExists(target);
            }
        } catch (Exception e) {
            System.err.println("Failed to delete file: " + fileUrl + " -> " + e.getMessage());
        }
    }

    @Override
    public UserProfile editProfile(UserProfile userProfile) {
        return userProfileRepository.save(userProfile);
    }

    /**
     * Save a new user profile with image upload.
     *
     * @param profileRequestDto User profile details
     * @return ProfileResponseDto with saved user details
     */
    @Override
    public ProfileResponseDto save(ProfileRequestDto profileRequestDto) {
        // Validate input
        if (profileRequestDto == null) {
            throw new IllegalArgumentException("Profile request cannot be null");
        }

        // Check if username already exists
        if (userProfileRepository.findByUsername(profileRequestDto.getUsername()).isPresent()) {
            throw new RuntimeException("Username already exists");
        }


        // Encode password before saving
        profileRequestDto.setPassword(passwordEncoder.encode(profileRequestDto.getPassword()));

        // Create and save user profile
        UserProfile userProfile = userProfileMapper.toEntity(profileRequestDto);
        UserProfile savedProfile = userProfileRepository.save(userProfile);
        String token = jwtUtil.generateToken(userProfile.getUsername());

        // Map to response DTO
        return mapToDto(savedProfile, false, -1, token);
    }

    /**
     * Authenticate user and generate JWT token.
     *
     * @param loginRequestDto Login credentials
     * @return ProfileResponseDto with user details and token
     */
    @Override
    public ProfileResponseDto signIn(LoginRequestDto loginRequestDto) {
        // Validate input
        if (loginRequestDto == null) {
            throw new IllegalArgumentException("Login request cannot be null");
        }

        // Find user by username
        UserProfile userProfile = userProfileRepository.findByUsername(loginRequestDto.getUsername())
                .orElseThrow(() -> new BadCredentialsException("Invalid username or password"));

        // Verify password
        if (!passwordEncoder.matches(loginRequestDto.getPassword(), userProfile.getPassword())) {
            throw new BadCredentialsException("Invalid username or password");
        }

        // Authenticate user
        Authentication authentication = authenticationManager.authenticate(
                new UsernamePasswordAuthenticationToken(
                        loginRequestDto.getUsername(),
                        loginRequestDto.getPassword()
                )
        );

        // Generate JWT token
        String token = jwtUtil.generateToken(userProfile.getUsername());

        // Build response
        ProfileResponseDto.AccountDetails accountDetails = new ProfileResponseDto.AccountDetails();
        accountDetails.setId(userProfile.getId());
        accountDetails.setUsername(userProfile.getUsername());
        accountDetails.setFullname(userProfile.getFullname());
        accountDetails.setEmail(userProfile.getEmail());

        return new ProfileResponseDto(false, 200, token, Collections.singletonList(accountDetails), userProfile.getId());
    }

    /**
     * Find user by username.
     *
     * @param username Username to search for
     * @return Optional of UserProfile
     */
    @Override
    public Optional<UserProfile> findByUsername(String username) {
        return userProfileRepository.findByUsername(username);
    }

    /**
     * Retrieve user profile by ID.
     *
     * @param id User profile ID
     * @return ProfileDto with user details
     */
  /*  @Override
    public ProfileDto getProfile(Long id) {
        return userProfileRepository.findById(id)
                .map(userProfile -> {
                    userProfile.setFollowingsCount(followRequestService.countByFollowing(userProfile));
                    userProfile.setFollowersCount(followRequestService.countByFollower(userProfile));
                    ProfileDto dto = userProfileMapper.toProfileDto(userProfile);

                    dto.setLikesCount((int) postRepository.countTotalLikesByUserId(id));
                 //   dto.setViewsCount((int) postRepository.countTotalViewsByUserId(id)); // сюда подставим подсчёт просмотров

                    List<Long> userPostIds = postRepository.findByAccountId(id).stream()
                            .map(com.example.streamusserver.post.model.Post::getId)
                            .collect(Collectors.toList());
                    dto.setViewsCount(postService.getTotalViewsForPosts(userPostIds));

                    return dto;
                })
                .orElseThrow(() -> new NoSuchElementException("User profile not found"));
    }  */

 /*   @Override
    public ProfileDto getProfile(Long id) {
        return userProfileRepository.findById(id)
                .map(userProfile -> {
                    userProfile.setFollowingsCount(followRequestService.countByFollowing(userProfile));
                    userProfile.setFollowersCount(followRequestService.countByFollower(userProfile));
                    ProfileDto dto = userProfileMapper.toProfileDto(userProfile);

                    dto.setLikesCount(postRepository.countTotalLikesByUserId(id));
                   // List<Long> userPostIds = postRepository.findByAccountId(id).stream()
                    List<Long> userPostIds = postRepository.findAllPostIdsByUserId(id);

                    dto.setViewsCount(postService.getTotalViewsForPosts(userPostIds));

                    return dto;
                })
                .orElseThrow(() -> new NoSuchElementException("User profile not found"));
    }  */

    @Override
    public ProfileDto getProfile(Long id) {
        return userProfileRepository.findById(id)
                .map(userProfile -> {
                    userProfile.setFollowingsCount(followRequestService.countByFollowing(userProfile));
                    userProfile.setFollowersCount(followRequestService.countByFollower(userProfile));
                    ProfileDto dto = userProfileMapper.toProfileDto(userProfile);

                    int postLikes = postRepository.countTotalLikesByUserId(id);
                    int audioLikes = userAudioRepository.countTotalAudioLikesByUserId(id);
                    dto.setLikesCount(postLikes + audioLikes);

                    List<Long> userPostIds = postRepository.findAllPostIdsByUserId(id);
                    dto.setViewsCount(postService.getTotalViewsForPosts(userPostIds));

                    return dto;
                })
                .orElseThrow(() -> new NoSuchElementException("User profile not found"));
    }

    @Override
    public boolean isUsernameTaken(String username) {
        return userProfileRepository.existsByUsernameIgnoreCase(username);
    }

    @Override
    @Transactional
    public ProfileSettingsResponseDto updateProfileSettings(ProfileSettingsRequestDto request) {
        ProfileSettingsResponseDto response = new ProfileSettingsResponseDto();

        if (request == null || request.getAccessToken() == null || !jwtUtil.isTokenValid(request.getAccessToken())) {
            response.setError(true);
            response.setMessage("Invalid or expired access token");
            return response;
        }

        UserProfile userProfile = userProfileRepository.findById(request.getAccountId())
                .orElseThrow(() -> new NoSuchElementException("User profile not found"));

        // Проверяем, что токен принадлежит именно этому пользователю
        String tokenUsername = jwtUtil.extractUsername(request.getAccessToken());
        if (!userProfile.getUsername().equals(tokenUsername)) {
            response.setError(true);
            response.setMessage("Access denied");
            return response;
        }

        boolean usernameChanged = false;

        // Проверяем новый username, если он передан
        if (request.getUsername() != null && !request.getUsername().trim().isEmpty()) {
            String newUsername = request.getUsername().trim();

            if (!newUsername.matches("^[a-zA-Z0-9._]{3,32}$")) {
                response.setError(true);
                response.setErrorCode("INVALID_USERNAME");
                response.setMessage("Некорректный формат username");
                return response;
            }

            if (userProfileRepository.existsByUsernameIgnoreCaseAndIdNot(newUsername, userProfile.getId())) {
                response.setError(true);
                response.setErrorCode("USERNAME_TAKEN");
                response.setMessage("Этот username уже занят");
                return response;
            }

            if (!newUsername.equals(userProfile.getUsername())) {
                userProfile.setUsername(newUsername);
                usernameChanged = true;
            }
        }

        // Проверяем и обновляем email
        if (request.getEmail() != null) {
            String newEmail = request.getEmail().trim();

            if (!newEmail.isEmpty()) {
                if (!newEmail.matches("^[A-Za-z0-9+_.-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$")) {
                    response.setError(true);
                    response.setErrorCode("INVALID_EMAIL");
                    response.setMessage("Некорректный формат e-mail");
                    return response;
                }

                if (userProfileRepository.existsByEmailIgnoreCaseAndIdNot(newEmail, userProfile.getId())) {
                    response.setError(true);
                    response.setErrorCode("EMAIL_TAKEN");
                    response.setMessage("Этот e-mail уже привязан к другому аккаунту");
                    return response;
                }

                userProfile.setEmail(newEmail);
            } else {
                // Если пользователь очистил поле — отвязываем email (или запретите, если email обязателен)
                userProfile.setEmail(null);
            }
        }

        if (request.getFullname() != null) {
            userProfile.setFullname(request.getFullname().trim());
        }
        if (request.getLocation() != null) {
            userProfile.setLocation(request.getLocation().trim());
        }
        if (request.getBio() != null) {
            userProfile.setBio(request.getBio().trim());
        }
        userProfile.setSex(request.getSex());
        userProfile.setYear(request.getYear());
        userProfile.setMonth(request.getMonth());
        userProfile.setDay(request.getDay());

        UserProfile saved = userProfileRepository.save(userProfile);

        response.setError(false);
        response.setFullname(saved.getFullname());
        response.setUsername(saved.getUsername());
        response.setEmail(saved.getEmail());
        response.setLocation(saved.getLocation());
        response.setBio(saved.getBio());

        if (usernameChanged) {
            response.setAccessToken(jwtUtil.generateToken(saved.getUsername()));
        }

        return response;
    }


    @Override
    public ProfileResponseDto authorize(AuthenticationRequestDto requestDto) {
        String username = jwtUtil.extractUsername(requestDto.getAccessToken());

        // Find user by username
        UserProfile userProfile = userProfileRepository.findByUsername(username)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "User not found"));

        // Validate client ID
        if (!userProfile.getId().equals(requestDto.getAccountId())) {
            return new ProfileResponseDto(true, 403, "Invalid client ID", null, null);
        }

        // Validate JWT token
        if (!jwtUtil.isTokenValid(requestDto.getAccessToken())) {
            return new ProfileResponseDto(true, 401, "Invalid or expired token", null, null);
        }

        // Extract claims from the token

        // Optionally update FCM token
//        if (requestDto.getFcmRegId() != null && !requestDto.getFcmRegId().isEmpty()) {
//            userProfile.setFcmRegId(requestDto.getFcmRegId());
//            userProfileRepository.save(userProfile);
//        }

        // Build response
        ProfileResponseDto.AccountDetails accountDetails = new ProfileResponseDto.AccountDetails();
        accountDetails.setId(userProfile.getId());
        accountDetails.setUsername(userProfile.getUsername());
        accountDetails.setFullname(userProfile.getFullname());
        accountDetails.setEmail(userProfile.getEmail());
        accountDetails.setFollowersCount(followRequestService.countByFollower(userProfile));
        accountDetails.setFollowingsCount(followRequestService.countByFollowing(userProfile));

        return new ProfileResponseDto(false, 200, "Authorization successful", Collections.singletonList(accountDetails), userProfile.getId());
    }

    @Override
    public List<UserProfile> getFollowers(FollowersRequestDto requestDto) {
        Long profileId = requestDto.getProfileId();
        List<UserProfile> followersSet =  followRequestService.findAllFollowers(profileId);

        return new ArrayList<>(followersSet);
    }  @Override
    public List<UserProfile> getFollowings(FollowersRequestDto requestDto) {
        Long profileId = requestDto.getProfileId();
        List<UserProfile> followersSet =  followRequestService.findAllFollowings(profileId);

        return new ArrayList<>(followersSet);
    }

//

    /**
     * Save uploaded profile image.
     *
     * @param file Uploaded image file
     * @return Image file name or empty string if no file
     */

    /**
     * Map UserProfile to ProfileResponseDto.
     *
     * @param userProfile Source UserProfile
     * @param error       Error flag
     * @param errorCode   Error code
     * @param accessToken Access token
     * @return Mapped ProfileResponseDto
     */
    private ProfileResponseDto mapToDto(UserProfile userProfile, boolean error, int errorCode, String accessToken) {
        List<ProfileResponseDto.AccountDetails> accountDetailsList = new ArrayList<>();
        ProfileResponseDto.AccountDetails accountDetails = new ProfileResponseDto.AccountDetails();

        accountDetails.setId(userProfile.getId());
        accountDetails.setUsername(userProfile.getUsername());
        accountDetails.setFullname(userProfile.getFullname());
        accountDetails.setEmail(userProfile.getEmail());
        accountDetails.setAccountId(userProfile.getId());
        accountDetailsList.add(accountDetails);

        ProfileResponseDto dto = new ProfileResponseDto();
        dto.setAccessToken(accessToken);
        dto.setAccount(accountDetailsList);
        dto.setAccountId(userProfile.getId());
        return dto;
    }

    public List<MediaItemDTO> getUserMedia(Long userId, int page, int size, String mediaType) {
        List<MediaItem> mediaItems = new ArrayList<>();
        if (!mediaType.equalsIgnoreCase(ImageType.MUSIC.name())) {


            if (!mediaType.equalsIgnoreCase(ImageType.MUSIC.name())) {
                mediaItems = mediaItemRepository.findByPostAccountIdAndTypeIn(
                        userId,
                        List.of(ImageType.PHOTO, ImageType.VIDEO)
                );

                List<Long> postIds = mediaItems.stream()
                        .filter(m -> m.getPost() != null)
                        .map(m -> m.getPost().getId())
                        .distinct()
                        .collect(Collectors.toList());
                postService.incrementViews(postIds);
            }

            mediaItems = mediaItemRepository.findByPostAccountIdAndTypeIn(
                    userId,
                    List.of(ImageType.PHOTO, ImageType.VIDEO)
            );

        } else  {

            mediaItems = mediaItemRepository.findByPostAccountIdAndType(
                    userId,
                    ImageType.MUSIC
            );
        }
        // Filter by media type (e.g., 1 for images, 2 for videos)

        return mediaItems.stream()
                .map(mediaItemMapper::convertToMediaItemDTO)
                .collect(Collectors.toList());
    }

    /**
     * Send email confirmation with random verification code.
     *
     * @param email Recipient email address
     * @return Generated verification code
     */
    @Override
    public int confirmEmail(String email) {
        // Validate email
        if (email == null || email.trim().isEmpty()) {
            throw new IllegalArgumentException("Email cannot be null or empty");
        }

        // Generate registration ID and verification code
        String registrationId = UUID.randomUUID().toString();
        Random random = new Random();
        int verificationCode = random.nextInt(900000) + 100000; // 6-digit code

        // Prepare and send email
        SendEmailRequestDto emailRequest = SendEmailRequestDto.builder()
                .subject("Email Verification")
                .body("Your verification code is: " + verificationCode)
                .receiver(email)
                .build();

        emailConfig.sendEmail(emailRequest);

        return verificationCode;
    }

    @Override
    public SearchResponse searchProfiles(SearchRequest searchRequest) {
        SearchResponse searchResponse = new SearchResponse();
        String query = (searchRequest != null && searchRequest.getQuery() != null)
                ? searchRequest.getQuery().trim()
                : "";

        if (query.isEmpty()) {
            searchResponse.setItemCount(0);
            searchResponse.setItems(Collections.emptyList());
            return searchResponse;
        }

        List<UserProfile> profiles = userProfileRepository.searchAvailableProfiles(
                query,
                searchRequest.getAccountId(), // проверьте имя параметра метода выше (например, request.getAccountId())
                PageRequest.of(0, 50)
        );

        searchResponse.setItemCount(profiles.size());
        searchResponse.setItems(profiles);
        return searchResponse;
    }

    @Override
    public SearchResponse searchProfilesPreload(SearchRequest searchRequest) {
        SearchResponse searchResponse = new SearchResponse();
        searchResponse.setItemCount(0);
        searchResponse.setItems(Collections.emptyList());
        return searchResponse;
    }

    @Override
    public UploadResponseDto uploadProfilePic(MultipartFile file, Long accountId, String accessToken) {
        if (!jwtUtil.isTokenValid(accessToken)) {
            return new UploadResponseDto(true, "Invalid access token", null);
        }

        String imageUrl = "public/" + postService.saveFile(file, accountId);
        UserProfile byId = userProfileRepository.findById(accountId).get();
        byId.setPhotoUrl(imageUrl);

        userProfileRepository.save(byId);

        return new UploadResponseDto(false, "Upload successful", imageUrl);
    }

    public Optional<UserProfile> findById(Long id) {
        return userProfileRepository.findById(id);
    }

    @Override
    @Transactional

    public Map<String, Object> setPassword(Long accountId,
                                           String accessToken,
                                           String currentPassword,
                                           String newPassword,
                                           String login) {
        Map<String, Object> response = new HashMap<>();

        if (accessToken == null || !jwtUtil.isTokenValid(accessToken)) {
            response.put("error", true);
            response.put("error_type", 1);
            return response;
        }

        UserProfile userProfile = userProfileRepository.findById(accountId).orElse(null);
        if (userProfile == null) {
            response.put("error", true);
            response.put("error_type", 1);
            return response;
        }

        String tokenUsername = jwtUtil.extractUsername(accessToken);
        if (!userProfile.getUsername().equals(tokenUsername)) {
            response.put("error", true);
            response.put("error_type", 1);
            return response;
        }

        if (newPassword == null || newPassword.length() < 6) {
            response.put("error", true);
            response.put("error_type", 1);
            return response;
        }

        // Если передан новый login (режим создания логина и пароля)
        if (login != null && !login.trim().isEmpty()) {
            String trimmedLogin = login.trim();
            if (trimmedLogin.length() < 5 || isUsernameTaken(trimmedLogin)) {
                response.put("error", true);
                response.put("error_type", 0);
                return response;
            }

            userProfile.setUsername(trimmedLogin);



            userProfile.setPassword(passwordEncoder.encode(newPassword));
            userProfileRepository.save(userProfile);

            response.put("error", false);
            return response;
        }


        System.out.println("DEBUG setPassword -> accountId=" + accountId
                + ", username=" + userProfile.getUsername()
                + ", currentPassword=" + currentPassword
                + ", dbPassword=" + userProfile.getPassword());
        // Обычная смена пароля: проверяем старый пароль
        if (currentPassword == null || !passwordEncoder.matches(currentPassword, userProfile.getPassword())) {
            // Без error_type, чтобы ChangePasswordFragment показал label_password_old_error
            response.put("error", true);
            return response;
        }

        userProfile.setPassword(passwordEncoder.encode(newPassword));
        userProfileRepository.save(userProfile);

        response.put("error", false);
        return response;
    }
}