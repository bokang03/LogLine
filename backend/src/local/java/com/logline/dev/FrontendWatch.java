package com.logline.dev;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/**
 * bootRun에서 화면 파일 감시 프로세스(frontend/watch.mjs)를 함께 켠다. 표준 입력을 파이프로 잡고 있어
 * 이 JVM이 어떻게 끝나든 파이프가 닫히고 감시 프로세스도 끝난다.
 */
@Component
@ConditionalOnProperty("logline.dev.frontend")
class FrontendWatch implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(FrontendWatch.class);

    private final File directory;
    private Process process;
    private volatile boolean stopping;

    FrontendWatch(@Value("${logline.dev.frontend}") File directory) {
        this.directory = directory;
    }

    @Override
    public void start() {
        try {
            process = new ProcessBuilder("node", "watch.mjs")
                    .directory(directory)
                    .redirectOutput(ProcessBuilder.Redirect.INHERIT)
                    .redirectError(ProcessBuilder.Redirect.INHERIT)
                    .start();
        } catch (IOException e) {
            throw new UncheckedIOException("화면 파일 감시 프로세스를 켤 수 없습니다. Node 설치를 확인하세요.", e);
        }
        process.onExit().thenAccept(ended -> {
            // 감시만 끝나면 화면이 바뀌지 않는 이유를 알 수 없으므로 종료 코드와 상관없이 남긴다.
            if (!stopping) {
                log.warn("화면 파일 감시 프로세스가 종료 코드 {}로 끝났습니다.", ended.exitValue());
            }
        });
    }

    @Override
    public void stop() {
        stopping = true;
        process.destroy();
    }

    @Override
    public boolean isRunning() {
        return process != null && process.isAlive();
    }
}
