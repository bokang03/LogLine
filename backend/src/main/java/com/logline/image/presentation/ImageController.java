package com.logline.image.presentation;

import com.logline.common.rule.InvalidField.Reason;
import com.logline.common.rule.Rule;
import com.logline.common.rule.RuleViolation;
import com.logline.common.security.RateLimiter;
import com.logline.common.security.SessionUser;
import com.logline.common.site.OnSite;
import com.logline.common.site.Site;
import com.logline.image.application.UploadImage;
import com.logline.image.application.ViewImage;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.Part;
import java.io.IOException;
import java.io.InputStream;
import java.time.Clock;
import java.time.Duration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** 설계 3.5. 권한은 붙이지 않았으므로 회원만 부를 수 있다. */
@RestController
@OnSite(Site.APP)
class ImageController {

    record Uploaded(String imageKey, String src, int width, int height, long usedBytes, long quotaBytes) {
    }

    private static final int UPLOADS = 100;
    private static final Duration UPLOAD_WINDOW = Duration.ofMinutes(10);

    private final UploadImage uploads;
    private final ViewImage views;
    private final RateLimiter uploadLimit;

    ImageController(UploadImage uploads, ViewImage views, Clock clock) {
        this.uploads = uploads;
        this.views = views;
        this.uploadLimit = new RateLimiter(UPLOADS, UPLOAD_WINDOW, 10_000, clock);
    }

    /**
     * 로그인(AccessInterceptor), 횟수, 임시 공간을 확인한 뒤에야 본문의 파일을 읽는다. multipart는
     * 늦게 해석하도록 설정했으므로(resolve-lazily) 여기의 getPart 전에는 아무것도 디스크에 쓰지 않는다.
     */
    @PostMapping("/api/images")
    @ResponseStatus(HttpStatus.CREATED)
    Uploaded upload(HttpServletRequest request, HttpServletResponse response) {
        long memberId = SessionUser.current().memberId();
        long wait = uploadLimit.tryAcquire("member:" + memberId);
        if (wait > 0) {
            response.setHeader(HttpHeaders.RETRY_AFTER, Long.toString(wait));
            throw new RuleViolation(Rule.TOO_MANY_REQUESTS);
        }
        uploads.requireTempSpace();
        Part file = file(request);
        try (InputStream body = file.getInputStream()) {
            return uploads.upload(memberId, body)
                    .map(image -> new Uploaded(image.key(), "/api/images/" + image.key(), image.width(),
                            image.height(), image.usedBytes(), image.quotaBytes()))
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED));
        } catch (IOException e) {
            throw new RuleViolation(Rule.STORAGE_UNAVAILABLE);
        } finally {
            try {
                file.delete();
            } catch (IOException ignored) {
                // 요청이 끝나면 컨테이너가 다시 지운다.
            }
        }
    }

    private static Part file(HttpServletRequest request) {
        try {
            Part file = request.getPart("file");
            if (file == null || file.getSubmittedFileName() == null) {
                throw RuleViolation.invalid("file", Reason.REQUIRED);
            }
            return file;
        } catch (IllegalStateException tooLarge) {
            // 한도를 넘은 파일이나 요청
            throw new RuleViolation(Rule.PAYLOAD_TOO_LARGE);
        } catch (ServletException | IOException notMultipart) {
            throw RuleViolation.invalid("file", Reason.REQUIRED);
        }
    }

    @GetMapping("/api/images/{imageKey}")
    void image(@PathVariable String imageKey, @RequestParam(defaultValue = "main") String size,
            HttpServletRequest request, HttpServletResponse response) throws IOException {
        if (!size.equals("main") && !size.equals("thumb")) {
            throw RuleViolation.invalid("size", Reason.FORMAT);
        }
        // 권한을 먼저 확인한 뒤에 304를 답한다.
        ViewImage.Found image = views.find(SessionUser.current().memberId(), imageKey, size.equals("thumb"))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        String etag = "\"" + image.key() + (image.thumb() ? "-t" : "") + "\"";
        if (etag.equals(request.getHeader(HttpHeaders.IF_NONE_MATCH))) {
            cache(response, etag);
            response.setStatus(HttpServletResponse.SC_NOT_MODIFIED);
            return;
        }
        ViewImage.Body body = views.open(image)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        try (InputStream in = body.stream()) {
            cache(response, etag);
            response.setContentType(image.contentType());
            response.setContentLengthLong(body.length());
            in.transferTo(response.getOutputStream());
        }
    }

    private static void cache(HttpServletResponse response, String etag) {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "private, no-cache");
        response.setHeader(HttpHeaders.ETAG, etag);
    }
}
