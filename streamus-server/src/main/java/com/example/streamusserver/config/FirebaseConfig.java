package com.example.streamusserver.config;

import com.google.auth.oauth2.GoogleCredentials;
import com.google.firebase.FirebaseApp;
import com.google.firebase.FirebaseOptions;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;

import java.io.FileInputStream;
import java.io.InputStream;

@Slf4j
@Configuration
public class FirebaseConfig {

    @Value("${firebase.credentials.path:}")
    private String externalCredentialsPath;

    @PostConstruct
    public void init() {
        try {
            if (!FirebaseApp.getApps().isEmpty()) {
                return;
            }

            InputStream serviceAccount = null;

            // 1. Проверяем внешний путь (из application.properties или переменной окружения FIREBASE_CREDENTIALS_PATH)
            if (externalCredentialsPath != null && !externalCredentialsPath.isBlank()) {
                serviceAccount = new FileInputStream(externalCredentialsPath);
            } else {
                // 2. Иначе ищем файл в src/main/resources/
                ClassPathResource resource = new ClassPathResource("shoket-4da3b-firebase-adminsdk-fbsvc-b5f2551174.json");
                if (resource.exists()) {
                    serviceAccount = resource.getInputStream();
                }
            }

            if (serviceAccount == null) {
                log.warn("Файл ключей Firebase не найден. Сервер запущен, но отправка push-уведомлений отключена.");
                return;
            }

            try (InputStream is = serviceAccount) {
                FirebaseOptions options = FirebaseOptions.builder()
                        .setCredentials(GoogleCredentials.fromStream(is))
                        .build();
                FirebaseApp.initializeApp(options);
                log.info("Firebase Admin SDK успешно инициализирован");
            }
        } catch (Exception e) {
            log.error("Не удалось инициализировать Firebase Admin SDK: {}", e.getMessage());
        }
    }
}
