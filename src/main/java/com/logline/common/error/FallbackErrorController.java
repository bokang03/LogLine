package com.logline.common.error;

import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.webmvc.error.ErrorController;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.servlet.ModelAndView;

/** 컨트롤러 밖(필터, 화면 렌더링)에서 난 오류도 같은 화면으로 보여준다. */
@Controller
class FallbackErrorController implements ErrorController {

    @RequestMapping("${spring.web.error.path:/error}")
    ModelAndView error(HttpServletRequest request, HttpServletResponse response) {
        response.setContentType(ErrorPages.contentType());
        Object attribute = request.getAttribute(RequestDispatcher.ERROR_STATUS_CODE);
        // 속성이 없으면 누군가 /error를 직접 연 것이다.
        int status = attribute instanceof Integer value ? value : HttpStatus.NOT_FOUND.value();
        ErrorCode code = status == HttpStatus.NOT_FOUND.value() ? ErrorCode.NOT_FOUND
                : status < 500 ? ErrorCode.INVALID_INPUT : ErrorCode.INTERNAL_ERROR;
        if (status >= 500) {
            Throwable cause = (Throwable) request.getAttribute(RequestDispatcher.ERROR_EXCEPTION);
            ErrorPages.alert(request, code, "unexpected_error", cause);
        }
        return ErrorPages.render(request, HttpStatusCode.valueOf(status), code, code.message());
    }
}
