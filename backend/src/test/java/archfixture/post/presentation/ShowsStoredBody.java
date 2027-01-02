package archfixture.post.presentation;

import archfixture.post.application.ShownBodies;

/** 어기는 예: post의 application 밖에서 ShownBodies를 부른다. */
class ShowsStoredBody {

    private final ShownBodies shown = new ShownBodies();
}
