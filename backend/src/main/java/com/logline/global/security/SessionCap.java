package com.logline.global.security;

import org.apache.catalina.session.StandardManager;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 살아 있는 세션은 모두 합해 50,000개까지다(설계 1.4). 값을 바꾸는 것은 시험뿐이다. */
@Configuration(proxyBeanMethods = false)
class SessionCap {

    @Bean
    WebServerFactoryCustomizer<TomcatServletWebServerFactory> sessionCapacity(
            @Value("${logline.max-sessions:50000}") int max) {
        return factory -> factory.addContextCustomizers(context -> {
            StandardManager manager = new StandardManager();
            manager.setMaxActiveSessions(max);
            context.setManager(manager);
        });
    }
}
