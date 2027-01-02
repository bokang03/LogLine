package com.logline.domain.reader.controller;

import com.logline.domain.image.api.ImageDownloads;
import com.logline.domain.reader.repository.VisitorQueries;
import com.logline.domain.reader.service.Addresses;
import com.logline.domain.reader.service.ImageLinks;
import com.logline.domain.reader.service.ImageSender;
import com.logline.global.exception.rule.InvalidField.Reason;
import com.logline.global.exception.rule.Rule;
import com.logline.global.exception.rule.RuleViolation;
import com.logline.global.security.PreviewTokens;
import com.logline.global.site.OnSite;
import com.logline.global.site.Site;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Optional;
import java.util.OptionalLong;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * 방문자 이미지(설계 5.4). 권한을 먼저 확인하고 304를 답한다. 저장소에서는 임시 파일로 끝까지 읽은 뒤
 * 보내므로 받는 쪽이 느려도 저장소 연결을 붙잡지 않는다. 전송의 제한은 ImageSender가 한다.
 */
@Controller
@OnSite(Site.BLOG)
class VisitorImageController {

    private final VisitorQueries visitors;
    private final PreviewTokens tokens;
    private final ImageLinks links;
    private final ImageDownloads images;
    private final ImageSender sender;

    VisitorImageController(VisitorQueries visitors, PreviewTokens tokens, ImageLinks links, ImageDownloads images,
            ImageSender sender) {
        this.sender = sender;
        this.visitors = visitors;
        this.tokens = tokens;
        this.links = links;
        this.images = images;
    }

    @GetMapping("/i/{imageKey}")
    void image(@PathVariable String imageKey, @RequestParam(defaultValue = "main") String size,
            @RequestParam(required = false) String p, @RequestParam(required = false) String k,
            @RequestParam(required = false) String v, HttpServletRequest request, HttpServletResponse response)
            throws IOException {
        if (!size.equals("main") && !size.equals("thumb")) {
            throw RuleViolation.invalid("size", Reason.FORMAT);
        }
        String contentType = permitted(Addresses.key(imageKey), p, k, v).orElseThrow(Addresses::notFound);
        boolean thumb = size.equals("thumb");
        String etag = "\"" + imageKey + (thumb ? "-t" : "") + "\"";
        if (etag.equals(request.getHeader(HttpHeaders.IF_NONE_MATCH))) {
            cache(response, etag);
            response.setStatus(HttpServletResponse.SC_NOT_MODIFIED);
            return;
        }
        ImageSender.Slot slot = sender.reserve(request.getRemoteAddr()).orElse(null);
        if (slot == null) {
            response.setHeader(HttpHeaders.RETRY_AFTER, "2");
            throw new RuleViolation(Rule.BUSY);
        }
        boolean handedOver = false;
        try {
            Path file = images.download(imageKey, thumb).orElseThrow(Addresses::notFound);
            cache(response, etag);
            response.setContentType(contentType);
            sender.send(slot, file, request, response);
            handedOver = true;
        } finally {
            if (!handedOver) {
                slot.close();
            }
        }
    }

    /** 볼 수 있으면 형식을 준다. 접근 값이 있으면 그 방법으로만 확인한다. */
    private Optional<String> permitted(String imageKey, String p, String k, String v) {
        if (v != null) {
            return tokens.verify(v)
                    .flatMap(preview -> visitors.previewImage(imageKey, preview.postId(), preview.draft()));
        }
        if (p != null || k != null) {
            OptionalLong postId = Addresses.number(p);
            if (postId.isEmpty()) {
                return Optional.empty();
            }
            return visitors.sharedImage(imageKey, postId.getAsLong())
                    .filter(image -> links.matches(k, imageKey, postId.getAsLong(), image.shareToken()))
                    .map(VisitorQueries.SharedImage::contentType);
        }
        return visitors.publicImage(imageKey);
    }

    private static void cache(HttpServletResponse response, String etag) {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "private, no-cache");
        response.setHeader(HttpHeaders.ETAG, etag);
    }
}
