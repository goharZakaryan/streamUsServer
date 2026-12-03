package com.example.streamusserver.service;

public interface ContentModerationService {
    boolean containsProhibitedContent(String text);
}
