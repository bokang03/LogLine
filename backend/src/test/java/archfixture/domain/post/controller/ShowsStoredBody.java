package archfixture.domain.post.controller;

import archfixture.domain.post.service.ShownBodies;

/** 어기는 예: post의 service 밖에서 ShownBodies를 부른다. */
class ShowsStoredBody {

    private final ShownBodies shown = new ShownBodies();
}
