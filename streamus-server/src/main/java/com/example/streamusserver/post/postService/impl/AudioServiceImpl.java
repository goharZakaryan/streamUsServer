package com.example.streamusserver.post.postService.impl;

import com.example.streamusserver.model.UserProfile;
import com.example.streamusserver.post.dto.response.AudioItemResponseDto;
import com.example.streamusserver.post.dto.response.LikeResponse;
import com.example.streamusserver.post.mapper.AudioItemMapper;
import com.example.streamusserver.post.model.Audio;
import com.example.streamusserver.post.model.UserAudio;
import com.example.streamusserver.post.postService.AudioService;
import com.example.streamusserver.post.repository.AudioRepository;
import com.example.streamusserver.post.repository.UserAudioRepository;
import com.example.streamusserver.service.UserProfileService;
import jakarta.transaction.Transactional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.PageRequest;
import java.util.Collections;

import com.example.streamusserver.repository.UserBlockRepository;
import java.util.HashSet;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class AudioServiceImpl implements AudioService {

    private Long authorId;
    private String authorName;
    private String authorAvatarUrl;

    private final AudioRepository audioRepository;
    private final AudioItemMapper audioItemMapper;
    private final UserProfileService userProfileService;
    private final UserAudioRepository userAudioRepository;

    private final UserBlockRepository userBlockRepository;

   /* @Override
    public List<AudioItemResponseDto> getUserAudios(Long id) {
        List<Audio> allByUserProfileId = audioRepository.findAllByUserProfileId(id);
        List<Audio> favoriteAudios=getFavoriteAudios(id);
        allByUserProfileId.addAll(favoriteAudios);
        return audioItemMapper.toDtoList(allByUserProfileId);
    }  */

    @Override
    public List<AudioItemResponseDto> getUserAudios(Long id) {
        List<Audio> ownAudios = audioRepository.findAllByUserProfileId(id);
        List<Audio> favoriteAudios = getFavoriteAudios(id);

        java.util.LinkedHashMap<Long, Audio> uniqueAudios = new java.util.LinkedHashMap<>();
        for (Audio a : ownAudios) {
            uniqueAudios.put(a.getId(), a);
        }
        for (Audio a : favoriteAudios) {
            uniqueAudios.putIfAbsent(a.getId(), a);
        }

        return audioItemMapper.toDtoList(new java.util.ArrayList<>(uniqueAudios.values()));
    }

  /*  @Transactional
    public void deleteAudio(Long userId, Long audioId) {
        UserProfile user = userProfileService.findById(userId).orElseThrow();
        Audio audio = audioRepository.findById(audioId).orElseThrow();

        // 1. Всегда убираем трек из избранного/сохранённых текущего пользователя
        userAudioRepository.findByUserAndAudio(user, audio)
                .ifPresent(userAudioRepository::delete);

        // 2. Если текущий пользователь — владелец загруженного трека, удаляем сам трек
        if (audio.getUserProfile() != null && audio.getUserProfile().getId().equals(userId)) {
            userAudioRepository.deleteUserAudioByAudio(audio);

            if (audio.getMedia() != null && audio.getMedia().getAudios() != null) {
                audio.getMedia().getAudios().remove(audio);
                audio.setMedia(null);
            }
            audio.setUserProfile(null);
            audioRepository.delete(audio);
            audioRepository.flush();
        }
    }  */

    @Transactional
    public void deleteAudio(Long userId, Long audioId) {
        UserProfile user = userProfileService.findById(userId).orElseThrow();
        Audio audio = audioRepository.findById(audioId).orElseThrow();

        // 1. Убираем трек из избранного текущего пользователя
        userAudioRepository.findByUserAndAudio(user, audio)
                .ifPresent(ua -> {
                    userAudioRepository.delete(ua);
                    userAudioRepository.flush();
                });

        // 2. Проверяем, является ли пользователь владельцем трека (напрямую или через пост/медиа)
        boolean isDirectOwner = audio.getUserProfile() != null
                && audio.getUserProfile().getId().equals(userId);
        boolean isMediaOwner = audio.getMedia() != null
                && audio.getMedia().getPost() != null
                && audio.getMedia().getPost().getAccount() != null
                && audio.getMedia().getPost().getAccount().getId().equals(userId);

        if (isDirectOwner || isMediaOwner) {
            userAudioRepository.deleteUserAudioByAudio(audio);
            userAudioRepository.flush();

            if (audio.getMedia() != null) {
                var media = audio.getMedia();
                if (media.getAudios() != null) {
                    media.getAudios().remove(audio);
                }
                audio.setMedia(null);
            }

            audio.setUserProfile(null);
            audioRepository.delete(audio);
            audioRepository.flush();
        }
    }

   /* @Override
    public List<AudioItemResponseDto> searchAudios(String query, Long userId) {
        if (query == null || query.trim().isEmpty()) {
            return Collections.emptyList();
        }
        List<Audio> found = audioRepository.findBySelectedAudioFileNameContainingIgnoreCase(
                query.trim(),
                PageRequest.of(0, 50)
        );

        java.util.LinkedHashMap<String, Audio> uniqueByName = new java.util.LinkedHashMap<>();
        for (Audio audio : found) {
            String key = audio.getSelectedAudioFileName() != null
                    ? audio.getSelectedAudioFileName().trim().toLowerCase()
                    : String.valueOf(audio.getId());
            uniqueByName.putIfAbsent(key, audio);
        }

        return audioItemMapper.toDtoList(new java.util.ArrayList<>(uniqueByName.values()));
    }  */

    @Override
    public List<AudioItemResponseDto> searchAudios(String query, Long userId) {
        if (query == null || query.trim().isEmpty()) {
            return Collections.emptyList();
        }
        List<Audio> found = audioRepository.findBySelectedAudioFileNameContainingIgnoreCase(
                query.trim(),
                PageRequest.of(0, 50)
        );

        Set<Long> blockedUserIds = (userId != null)
                ? new HashSet<>(userBlockRepository.findAllBlockedUserIds(userId))
                : Collections.emptySet();

        java.util.LinkedHashMap<String, Audio> uniqueByName = new java.util.LinkedHashMap<>();
        for (Audio audio : found) {
            if (!blockedUserIds.isEmpty()) {
                Long ownerId = null;
                if (audio.getUserProfile() != null) {
                    ownerId = audio.getUserProfile().getId();
                } else if (audio.getMedia() != null
                        && audio.getMedia().getPost() != null
                        && audio.getMedia().getPost().getAccount() != null) {
                    ownerId = audio.getMedia().getPost().getAccount().getId();
                }

                if (ownerId != null && blockedUserIds.contains(ownerId)) {
                    continue;
                }
            }

            String key = audio.getSelectedAudioFileName() != null
                    ? audio.getSelectedAudioFileName().trim().toLowerCase()
                    : String.valueOf(audio.getId());
            uniqueByName.putIfAbsent(key, audio);
        }

       // return audioItemMapper.toDtoList(new java.util.ArrayList<>(uniqueByName.values()));
     //   return mapWithAuthor(new java.util.ArrayList<>(uniqueByName.values()));
        return mapWithAuthor(new java.util.ArrayList<>(uniqueByName.values()), userId);
    }

  /*  @Transactional
    public LikeResponse likeAudio(Long userId, Long audioId) {
        UserProfile user = userProfileService.findById(userId).orElseThrow();
        Audio audio = audioRepository.findById(audioId).orElseThrow();

        Optional<UserAudio> existing = userAudioRepository.findByUserAndAudio(user, audio);

        if (existing.isPresent()) {
            if (existing.get().isFavorite()) {
                userAudioRepository.delete(existing.get());
                return new LikeResponse(false, 0);
            } else {
                existing.get().setFavorite(true);
                userAudioRepository.save(existing.get());
                return new LikeResponse(true, 0);
            }
        } else {
            UserAudio ua = new UserAudio();
            ua.setUser(user);
            ua.setAudio(audio);
            ua.setFavorite(true);
            userAudioRepository.save(ua);
            return new LikeResponse(true, 0);
        }
    }  */

    @Transactional
    public LikeResponse likeAudio(Long userId, Long audioId) {
        UserProfile user = userProfileService.findById(userId).orElseThrow();
        Audio audio = audioRepository.findById(audioId).orElseThrow();

        Optional<UserAudio> existing = userAudioRepository.findByUserAndAudio(user, audio);
        boolean isLiked;

        if (existing.isPresent()) {
            if (existing.get().isFavorite()) {
                userAudioRepository.delete(existing.get());
                userAudioRepository.flush();
                isLiked = false;
            } else {
                existing.get().setFavorite(true);
                userAudioRepository.save(existing.get());
                isLiked = true;
            }
        } else {
            UserAudio ua = new UserAudio();
            ua.setUser(user);
            ua.setAudio(audio);
            ua.setFavorite(true);
            userAudioRepository.save(ua);
            isLiked = true;
        }

        long count = userAudioRepository.countByAudioAndFavoriteTrue(audio);
        return new LikeResponse(isLiked, (int) count);
    }



    @Override
    public List<AudioItemResponseDto> getAudios() {
        return audioItemMapper.toDtoList(audioRepository.findAll());
    }
 /*   @Transactional
    public void deleteAudio(Long userId, Long audioId) {

        UserProfile user = userProfileService.findById(userId).orElseThrow();
        Audio audio = audioRepository.findById(audioId).orElseThrow();

        if (audio.getUserProfile() != null && audio.getUserProfile().getId().equals(userId)) {

            userAudioRepository.deleteUserAudioByAudio(audio);

            return;
        }
        userAudioRepository.findByUserAndAudio(user, audio)
                .ifPresent(userAudioRepository::delete);
    }  */

    public List<Audio> getFavoriteAudios(Long userId) {

        UserProfile user = userProfileService.findById(userId).orElseThrow();

        return userAudioRepository.findByUserAndFavoriteTrue(user)
                .stream()
                .map(UserAudio::getAudio)
                .toList();
    }

  /*  private List<AudioItemResponseDto> mapWithAuthor(List<Audio> audios, Long userId) {
        List<AudioItemResponseDto> result = new java.util.ArrayList<>();
        for (Audio audio : audios) {
            AudioItemResponseDto dto = audioItemMapper.toDto(audio);

            UserProfile author = null;
            if (audio.getUserProfile() != null) {
                author = audio.getUserProfile();
            } else if (audio.getMedia() != null
                    && audio.getMedia().getPost() != null
                    && audio.getMedia().getPost().getAccount() != null) {
                author = audio.getMedia().getPost().getAccount();
            }

            if (author != null) {
                dto.setAuthorId(author.getId());
                dto.setAuthorName(author.getFullname()); // если в UserProfile метод называется иначе (например, getUsername() или getLogin()), подставь его
                dto.setAuthorAvatarUrl(author.getPhotoUrl()); // или getPhotoUrl() / getAvatarUrl()
            }
            result.add(dto);
        }
        return result;
    }  */

    private List<AudioItemResponseDto> mapWithAuthor(List<Audio> audios, Long currentUserId) {
        UserProfile currentUser = (currentUserId != null)
                ? userProfileService.findById(currentUserId).orElse(null)
                : null;

        List<AudioItemResponseDto> result = new java.util.ArrayList<>();
        for (Audio audio : audios) {
            AudioItemResponseDto dto = audioItemMapper.toDto(audio);

            UserProfile author = null;
            if (audio.getUserProfile() != null) {
                author = audio.getUserProfile();
            } else if (audio.getMedia() != null
                    && audio.getMedia().getPost() != null
                    && audio.getMedia().getPost().getAccount() != null) {
                author = audio.getMedia().getPost().getAccount();
            }

            if (author != null) {
                dto.setAuthorId(author.getId());
                dto.setAuthorName(author.getFullname());
                dto.setAuthorAvatarUrl(author.getPhotoUrl());
            }

            dto.setLikesCount(userAudioRepository.countByAudioAndFavoriteTrue(audio));
            dto.setLiked(currentUser != null && userAudioRepository.existsByUserAndAudioAndFavoriteTrue(currentUser, audio));

            result.add(dto);
        }
        return result;
    }

}
