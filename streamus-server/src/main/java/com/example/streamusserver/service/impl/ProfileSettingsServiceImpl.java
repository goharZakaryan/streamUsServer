package com.example.streamusserver.service.impl;

import com.example.streamusserver.dto.ProfileSettingsRequestDto;
import com.example.streamusserver.dto.ProfileSettingsResponseDto;
import com.example.streamusserver.exception.UserNotFoundException;
import com.example.streamusserver.model.UserProfile;
import com.example.streamusserver.repository.UserProfileRepository;
import com.example.streamusserver.security.JwtUtil;
import com.example.streamusserver.service.ProfileSettingsService;
import com.example.streamusserver.service.UserProfileService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class ProfileSettingsServiceImpl implements ProfileSettingsService {
    private final UserProfileService userProfileService;
    private final UserProfileRepository userProfileRepository;
    private final JwtUtil jwtUtil;

    @Override
    @Transactional
    public ProfileSettingsResponseDto updateProfileSettings(ProfileSettingsRequestDto request) {
        ProfileSettingsResponseDto response = new ProfileSettingsResponseDto();

        try {
            if (request == null || request.getAccessToken() == null || !jwtUtil.isTokenValid(request.getAccessToken())) {
                response.setError(true);
                response.setMessage("Invalid or expired access token");
                return response;
            }

            UserProfile profile = userProfileService.findById(request.getAccountId())
                    .orElseThrow(() -> new UserNotFoundException("Profile not found"));

            // Проверка, что токен принадлежит именно этому аккаунту
            String tokenUsername = jwtUtil.extractUsername(request.getAccessToken());
            if (!profile.getUsername().equals(tokenUsername)) {
                response.setError(true);
                response.setMessage("Access denied");
                return response;
            }

            // Проверка и обновление username
            if (request.getUsername() != null && !request.getUsername().trim().isEmpty()) {
                String newUsername = request.getUsername().trim();

                if (!newUsername.matches("^[a-zA-Z0-9._]{3,32}$")) {
                    response.setError(true);
                    response.setErrorCode("INVALID_USERNAME");
                    response.setMessage("Некорректный формат username");
                    return response;
                }

                if (userProfileRepository.existsByUsernameIgnoreCaseAndIdNot(newUsername, profile.getId())) {
                    response.setError(true);
                    response.setErrorCode("USERNAME_TAKEN");
                    response.setMessage("Этот username уже занят");
                    return response;
                }

                profile.setUsername(newUsername);
            }

            // Обновление остальных полей
            profile.setFullname(request.getFullname());
            profile.setLocation(request.getLocation());
            profile.setBio(request.getBio());
            profile.setSex(request.getSex());
            profile.setYear(request.getYear());
            profile.setMonth(request.getMonth());
            profile.setDay(request.getDay());

            // Сохранение в БД
            UserProfile savedProfile = userProfileService.editProfile(profile);

            // Заполнение ответа + новый токен для нового username
            response.setError(false);
            response.setFullname(savedProfile.getFullname());
            response.setUsername(savedProfile.getUsername());
            response.setLocation(savedProfile.getLocation());
            response.setBio(savedProfile.getBio());
            response.setAccessToken(jwtUtil.generateToken(savedProfile.getUsername()));

            return response;
        } catch (Exception e) {
            response.setError(true);
            response.setMessage("Error updating settings");
            return response;
        }
    }
}
