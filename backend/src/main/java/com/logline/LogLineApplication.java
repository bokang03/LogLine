package com.logline;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class LogLineApplication {

    static {
        // HikariCP는 500ms 안에 다시 쓰는 연결은 검사하지 않고 넘긴다. 그 사이에 DB가 멈추면
        // socketTimeout(10초)까지 기다리게 되므로, 빌릴 때마다 검사한다(검사 제한 1초).
        System.setProperty("com.zaxxer.hikari.aliveBypassWindowMs", "0");
    }

    public static void main(String[] args) {
        SpringApplication.run(LogLineApplication.class, args);
    }
}
