package com.example.streamusserver.post.postService;

import com.example.streamusserver.dto.MediaItemDTO;
import com.example.streamusserver.post.dto.request.BoostRequestDto;
import com.example.streamusserver.post.dto.request.HideItemRequestDto;
import com.example.streamusserver.post.dto.request.PostRequestDto;
import com.example.streamusserver.post.dto.request.StreamRequestDto;
import com.example.streamusserver.post.dto.response.*;
import com.example.streamusserver.post.model.Post;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.Optional;

public interface PostService {

    void incrementViews(List<Long> postIds);

    int getTotalViewsForPosts(List<Long> userPostIds);

    StreamResponseDto searchVideoPosts(String query, Long userId);

    String saveFile(MultipartFile file, Long accountId);

    Post updateItem(Post item);

    @Transactional(readOnly = true)
    PostResponseDto boostPost(BoostRequestDto request);

    void deletePost(HideItemRequestDto itemRequestDto);

    boolean updateRepost(Long itemId, String userId);

    List<MediaItemDTO> getAllSongs();

    StreamResponseDto getItems(StreamRequestDto request);

    StreamResponseDto getItems(StreamRequestDto request, String clientIp, String cfCountry);

    PostResponseDto saveAudioToDatabase(PostRequestDto postRequestDto);

    PostResponseDto saveAudioToDatabase(PostRequestDto postRequestDto, String clientIp, String cfCountry);

    PostResponseDto savePostToDatabase(PostRequestDto postRequest);

    PostResponseDto savePostToDatabase(PostRequestDto postRequest, String clientIp, String cfCountry);

    PostResponseDto editPost(PostRequestDto postRequest);

    UploadResponseDto uploadedFile(MultipartFile file, Long accountId, String accessToken);

    Optional<Post> findById(Long id);

    UploadResponseDto uploadedVideoFile(MultipartFile videoFile, MultipartFile file, long l, String accessToken);

    PostResponse getItemInfo(
            Long accountId,
            String accessToken,
            Long itemId,
            String language);
}