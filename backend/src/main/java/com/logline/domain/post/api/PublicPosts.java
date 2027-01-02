package com.logline.domain.post.api;

import java.util.Optional;
import java.util.function.UnaryOperator;

/**
 * 방문자 화면이 쓰는 것. 볼 수 있는지는 부르는 쪽(reader)이 먼저 확인한다.
 * 본문이 비어 있으면 지금 안전하게 보여 줄 수 없다는 뜻이다.
 */
public interface PublicPosts {

    /** imageQuery는 이미지 키를 받아 주소에 붙일 값(?의 뒤)을 준다. null이면 붙이지 않는다. */
    Optional<String> publishedBody(long blogId, long postId, UnaryOperator<String> imageQuery);

    Optional<String> draftBody(long blogId, long postId, UnaryOperator<String> imageQuery);

    /** 태그를 비교하는 값. 태그로 쓸 수 없는 값이면 빈 값. */
    Optional<String> tagKey(String tag);
}
