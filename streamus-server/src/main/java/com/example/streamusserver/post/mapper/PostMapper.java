package com.example.streamusserver.post.mapper;

import com.example.streamusserver.post.dto.response.PostResponse;
import com.example.streamusserver.post.model.Post;


public class PostMapper {

    public static PostResponse mapToDto(Post post) {
        PostResponse response = new PostResponse();

        response.setIsAnonymous(post.getIsAnonymous());

        if (post.getIsAnonymous() == 1) {
            response.setFromUserUsername("Anonym Post");
            response.setFromUserPhotoUrl("");
            response.setFromUserId(0L);
            response.setOwner(null);
        } else {
            response.setFromUserUsername(post.getAccount().getUsername());
            response.setFromUserPhotoUrl(post.getAccount().getPhotoUrl());
            response.setOwner(post.getAccount());
            response.setFromUserId(post.getFromUserId());
        }

        response.setCommentsCount(post.getCommentsCount());
        response.setAllowComments(post.getAllowComments()); // <-- СЮДА (строка 26)
        response.setLikeCount(post.getLikes().size());
        response.setMediaItem(MediaItemMapper.convertToMediaItemDTO(post.getMediaItem()));

        if (post.getMediaItem() != null && !post.getMediaItem().isEmpty()) {
            response.setPreviewImgUrl(post.getMediaItem().get(0).getImageUrl());
        }

        response.setTimeAgo(response.getTimeAgo());
        return response;
    }
}
