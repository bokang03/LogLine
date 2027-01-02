package com.logline.domain.post.repository;

import com.logline.domain.post.entity.Post;
import com.logline.domain.post.entity.StoredBody;
import com.logline.domain.post.enums.PostMode;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** 주인이 보는 글 하나(설계 3.5). 한 번에 읽어 버전과 본문이 어긋나지 않게 한다. */
public interface PostDetails {

    /**
     * editing*은 임시저장이 있으면 그 내용, 없으면 발행본이다. body는 화면에 바로 내지 않고 ShownBodies를
     * 거친다.
     */
    record Detail(Post.State post, PostMode mode, String title, StoredBody body, List<String> tags,
            String eventDate, String coverKey) {
    }

    Optional<Detail> find(long blogId, long postId);

    /** 임시저장이 있어도 발행본의 본문이다. 다시 보낸 발행에 답할 때 쓴다. */
    Optional<StoredBody> publishedBody(long blogId, long postId);
}
