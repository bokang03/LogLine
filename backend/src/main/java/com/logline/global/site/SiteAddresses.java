package com.logline.global.site;

import java.net.URI;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** 설정한 두 주소와 요청의 Host를 맞춘다. 전달 헤더(X-Forwarded-Host)는 보지 않는다. */
@Component
public class SiteAddresses {

    private final String blogOrigin;
    private final String appOrigin;
    private final Set<String> blogHosts;
    private final Set<String> appHosts;

    SiteAddresses(@Value("${logline.base-url}") String blogUrl, @Value("${logline.app-url}") String appUrl) {
        URI blog = URI.create(blogUrl);
        URI app = URI.create(appUrl);
        this.blogOrigin = origin(blog);
        this.appOrigin = origin(app);
        this.blogHosts = hosts(blog);
        this.appHosts = hosts(app);
    }

    public Optional<Site> resolve(String hostHeader) {
        if (hostHeader == null) {
            return Optional.empty();
        }
        String host = hostHeader.toLowerCase(Locale.ROOT);
        if (blogHosts.contains(host)) {
            return Optional.of(Site.BLOG);
        }
        return appHosts.contains(host) ? Optional.of(Site.APP) : Optional.empty();
    }

    public String blogOrigin() {
        return blogOrigin;
    }

    public String appOrigin() {
        return appOrigin;
    }

    /** Origin 헤더가 작업 주소인지 본다. 브라우저는 기본 포트를 빼고 보낸다. */
    public boolean isAppOrigin(String origin) {
        if (origin == null) {
            return false;
        }
        String scheme = appOrigin.substring(0, appOrigin.indexOf("://") + 3).toLowerCase(Locale.ROOT);
        String value = origin.toLowerCase(Locale.ROOT);
        return value.startsWith(scheme) && appHosts.contains(value.substring(scheme.length()));
    }

    private static String origin(URI url) {
        return url.getScheme() + "://" + url.getRawAuthority();
    }

    /** 기본 포트는 Host에 적어도, 적지 않아도 같은 주소다. */
    private static Set<String> hosts(URI url) {
        String name = url.getHost().toLowerCase(Locale.ROOT);
        int standard = "https".equalsIgnoreCase(url.getScheme()) ? 443 : 80;
        int port = url.getPort() == -1 ? standard : url.getPort();
        return port == standard ? Set.of(name, name + ":" + port) : Set.of(name + ":" + port);
    }
}
