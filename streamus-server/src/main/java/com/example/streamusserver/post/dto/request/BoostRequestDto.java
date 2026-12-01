package com.example.streamusserver.post.dto.request;

import lombok.Data;

@Data
public class BoostRequestDto {
    private Long accountId;
    private String accessToken;
    private Long itemId;
    private String itemUrl;
    private String type;
    private int days;
    private int boostLevel;
}
