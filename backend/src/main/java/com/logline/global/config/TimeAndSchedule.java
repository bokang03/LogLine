package com.logline.global.config;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** 배경 작업을 켜고, 시각이 필요한 곳이 같은 시계를 쓰게 한다. 시험은 시계를 바꿔 넣는다. */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
class TimeAndSchedule {

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }
}
