package com.logline.common.error;

import com.logline.common.site.OnSite;
import com.logline.common.site.Site;
import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.webmvc.error.ErrorController;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.RequestMapping;

/** 컨트롤러 밖(필터, 화면 렌더링)에서 난 오류도 같은 형식으로 답한다. */
@Controller
@OnSite({Site.BLOG, Site.APP})
class FallbackErrorController implements ErrorController {

    @RequestMapping("${spring.web.error.path:/error}")
    Object error(HttpServletRequest request) {
        Object attribute = request.getAttribute(RequestDispatcher.ERROR_STATUS_CODE);
        // 속성이 없으면 누군가 /error를 직접 연 것이다.
        int status = attribute instanceof Integer value ? value : HttpStatus.NOT_FOUND.value();
        ErrorCode code = code(request, status);
        if (status >= 500) {
            Throwable cause = (Throwable) request.getAttribute(RequestDispatcher.ERROR_EXCEPTION);
            ErrorPages.alert(request, code, "unexpected_error", cause);
        }
        return ErrorPages.render(request, HttpStatusCode.valueOf(status), code, code.message());
    }

    private static ErrorCode code(HttpServletRequest request, int status) {
        if (status == HttpStatus.NOT_FOUND.value()) {
            return ErrorCode.NOT_FOUND;
        }
        if (status == HttpStatus.METHOD_NOT_ALLOWED.value() && !ErrorPages.onAppSite(request)) {
            return ErrorCode.METHOD_NOT_ALLOWED;
        }
        return status < 500 ? ErrorCode.INVALID_INPUT : ErrorCode.INTERNAL_ERROR;
    }
}
