package com.logline.global.exception;

import com.logline.global.site.OnSite;
import com.logline.global.site.Site;
import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.webmvc.error.ErrorController;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.RequestMapping;

/** 컨트롤러 밖(필터, 화면 렌더링)에서 난 오류도 같은 형식으로 답한다. */
@Controller
@OnSite({Site.BLOG, Site.APP})
class FallbackErrorController implements ErrorController {


    @RequestMapping("${spring.web.error.path:/error}")
    Object error(HttpServletRequest request, HttpServletResponse response) {
        // 시간이 지나 일부러 끊은 전송이다. 이미 보내던 응답이라 오류 화면을 그리지 않고 알리지도 않는다.
        if (response.isCommitted() && request.getAttribute(CutOff.ATTRIBUTE) != null) {
            return ResponseEntity.ok().build();
        }
        Object attribute = request.getAttribute(RequestDispatcher.ERROR_STATUS_CODE);
        // 속성이 없으면 누군가 /error를 직접 연 것이다.
        int status = attribute instanceof Integer value ? value : HttpStatus.NOT_FOUND.value();
        ErrorCode code = ErrorCode.ofStatus(status);
        if (status >= 500) {
            Throwable cause = (Throwable) request.getAttribute(RequestDispatcher.ERROR_EXCEPTION);
            // 필터에서 난 DB 장애도 처리기의 장애와 같이 답한다.
            var database = DatabaseFailure.of(cause);
            if (database.isPresent()) {
                code = database.get().code();
                response.setHeader(HttpHeaders.RETRY_AFTER, database.get().retryAfterSeconds());
                ErrorPages.alert(request, code, database.get().event(), cause);
                return ErrorPages.render(request, code.status(), code, database.get().message());
            }
            ErrorPages.alert(request, code, "unexpected_error", cause);
        }
        return ErrorPages.render(request, HttpStatusCode.valueOf(status), code, code.message());
    }
}