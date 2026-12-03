package com.example.streamusserver.service.impl;

import com.example.streamusserver.service.ContentModerationService;
import org.springframework.stereotype.Service;
import java.util.List;

@Service
public class ContentModerationServiceImpl implements ContentModerationService {

    private static final List<String> BANNED_WORDS = List.of(
            "cp", "csam", "цп", "порно", "наркотик", "суицид", "убью"
    );

    @Override
    public boolean containsProhibitedContent(String text) {
        if (text == null || text.isBlank()) {
            return false;
        }
        String normalized = text.toLowerCase().replaceAll("[^a-zа-яё0-9\\s]", "");
        for (String word : BANNED_WORDS) {
            if (normalized.matches(".*\\b" + word + "\\b.*")) {
                return true;
            }
        }
        return false;
    }
}
