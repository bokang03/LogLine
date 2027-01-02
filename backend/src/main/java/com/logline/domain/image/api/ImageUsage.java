package com.logline.domain.image.api;

import java.util.Collection;
import java.util.Set;

/** 글이 쓰는 이미지(설계 5.3). 글을 저장하는 트랜잭션이 블로그를 잠근 뒤에 부른다. */
public interface ImageUsage {

    /** 이 블로그의 글에 넣을 수 있는 키. 남의 키, 없는 키, 올리기가 끝나지 않은 키는 빠진다. */
    Set<String> usable(long blogId, Collection<String> keys);

    /** 글이 쓰는 이미지를 바꾼다. 둘 다 비우면 연결이 모두 없어진다. 쓸 수 없는 키는 무시한다. */
    void replace(long blogId, long postId, Collection<String> publishedKeys, Collection<String> draftKeys);

    /** 임시저장이 쓰는 이미지만 바꾼다. 발행본의 연결은 그대로다. 임시저장을 버릴 때는 비운다. */
    void replaceDraft(long blogId, long postId, Collection<String> draftKeys);

    /**
     * 이 글만 쓰던 이미지를 지운다. 글을 영구 삭제하는 트랜잭션이 글을 지운 뒤에 부른다. 지우기 전에
     * 글이 쓰던 번호를 imagesOf로 받아 둔다.
     */
    void deleteUnused(long blogId, Collection<Long> imageIds);

    /** 글이 쓰는 이미지의 번호 */
    Set<Long> imagesOf(long postId);
}
