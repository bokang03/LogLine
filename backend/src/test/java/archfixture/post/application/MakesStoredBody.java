package archfixture.post.application;

import archfixture.post.domain.StoredBody;

/** 어기는 예: DB를 읽지 않고 읽은 값처럼 만든다. */
class MakesStoredBody {

    StoredBody made() {
        return new StoredBody(1, "<p>", 1);
    }
}
