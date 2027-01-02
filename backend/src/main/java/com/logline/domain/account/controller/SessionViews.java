package com.logline.domain.account.controller;

import com.logline.domain.account.dto.response.MemberView;
import com.logline.domain.account.dto.response.SessionView;
import com.logline.domain.account.repository.AccountQueries;
import com.logline.global.security.AdminAccounts;
import com.logline.global.security.SessionUser;
import com.logline.global.site.SiteAddresses;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.stereotype.Component;

/** 설계 3.3의 세션 응답. */
@Component
class SessionViews {

    private final AccountQueries accounts;
    private final AdminAccounts admins;
    private final SiteAddresses addresses;

    SessionViews(AccountQueries accounts, AdminAccounts admins, SiteAddresses addresses) {
        this.accounts = accounts;
        this.admins = admins;
        this.addresses = addresses;
    }

    /** 토큰을 읽으면 세션이 만들어진다. */
    SessionView of(HttpServletRequest request, SessionUser user) {
        String token = ((CsrfToken) request.getAttribute(CsrfToken.class.getName())).getToken();
        if (user == null) {
            return new SessionView("ANONYMOUS", token, null, null);
        }
        if (!user.isMember()) {
            return new SessionView("SIGNUP", token, user.provider(), null);
        }
        return accounts.profile(user.memberId())
                .map(profile -> new SessionView("MEMBER", token, null, new MemberView(
                        profile.nickname(), profile.handle(),
                        addresses.blogOrigin() + "/@" + profile.handle(),
                        admins.contains(profile.provider(), profile.subject()))))
                .orElseGet(() -> new SessionView("ANONYMOUS", token, null, null));
    }
}
