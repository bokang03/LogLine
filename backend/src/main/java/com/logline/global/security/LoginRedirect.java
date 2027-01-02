package com.logline.global.security;

import jakarta.servlet.http.HttpServletResponse;

final class LoginRedirect {

    private LoginRedirect() {
    }

    static void seeOther(HttpServletResponse response, String location) {
        response.setStatus(HttpServletResponse.SC_SEE_OTHER);
        response.setHeader("Location", location);
    }
}
