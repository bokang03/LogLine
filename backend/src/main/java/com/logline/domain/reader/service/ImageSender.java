package com.logline.domain.reader.service;

import com.logline.global.exception.CutOff;
import com.logline.global.security.RateLimiter;
import jakarta.servlet.AsyncContext;
import jakarta.servlet.AsyncEvent;
import jakarta.servlet.AsyncListener;
import jakarta.servlet.ServletOutputStream;
import jakarta.servlet.WriteListener;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 방문자 이미지의 전송 자리와 전송(설계 5.4). 동시에 100건, 그중 한 IP는 50건까지고 한 건은 2분 안에 끝나야
 * 한다. 조금씩 읽는 연결은 한 번의 쓰기가 끝나지 않으므로, 기다리지 않는 쓰기와 비동기 시간 제한으로 끊는다.
 */
@Component
public class ImageSender {

    static final int TOTAL = 100;
    static final int PER_ADDRESS = 50;

    private final Duration limit;
    private int sending;
    /** 지금 보내고 있는 IP만 담는다. 끝나면 지워서 쌓이지 않는다. */
    private final Map<String, Integer> byAddress = new HashMap<>();

    ImageSender(@Value("${logline.reader.send-time-limit:2m}") Duration limit) {
        this.limit = limit;
    }

    /** 전송 한 건의 자리. 닫으면 자리와 임시 파일을 돌려준다. 여러 번 닫아도 된다. */
    public final class Slot {

        private final String address;
        private final AtomicBoolean closed = new AtomicBoolean();
        private Path file;
        private InputStream content;

        private Slot(String address) {
            this.address = address;
        }

        public void close() {
            if (!closed.compareAndSet(false, true)) {
                return;
            }
            try {
                if (content != null) {
                    content.close();
                }
                if (file != null) {
                    Files.deleteIfExists(file);
                }
            } catch (IOException ignored) {
                // 운영체제의 임시 폴더 정리에 맡긴다.
            } finally {
                release(address);
            }
        }
    }

    /** 자리가 없으면 빈 값. */
    public synchronized Optional<Slot> reserve(String remoteAddress) {
        String address = RateLimiter.key(remoteAddress);
        int mine = byAddress.getOrDefault(address, 0);
        if (sending >= TOTAL || mine >= PER_ADDRESS) {
            return Optional.empty();
        }
        sending++;
        byAddress.put(address, mine + 1);
        return Optional.of(new Slot(address));
    }

    private synchronized void release(String address) {
        sending--;
        byAddress.computeIfPresent(address, (key, count) -> count > 1 ? count - 1 : null);
    }

    /** 헤더를 정한 뒤에 부른다. 자리는 전송이 끝나거나 끊길 때 닫힌다. */
    public void send(Slot slot, Path file, HttpServletRequest request, HttpServletResponse response) throws IOException {
        slot.file = file;
        response.setContentLengthLong(Files.size(file));
        slot.content = Files.newInputStream(file);
        ServletOutputStream out = response.getOutputStream();
        AsyncContext async = request.startAsync(request, response);
        async.setTimeout(limit.toMillis());
        async.addListener(new AsyncListener() {
            @Override
            public void onTimeout(AsyncEvent event) {
                // 끝내지(complete) 않는다. 끝내면 남은 것을 마저 보내려 한다. 오류로 처리되어 연결이 끊긴다.
                request.setAttribute(CutOff.ATTRIBUTE, true);
                slot.close();
            }

            @Override
            public void onError(AsyncEvent event) {
                slot.close();
            }

            @Override
            public void onComplete(AsyncEvent event) {
                slot.close();
            }

            @Override
            public void onStartAsync(AsyncEvent event) {
                // 다시 시작하지 않는다.
            }
        });
        out.setWriteListener(new WriteListener() {
            private final byte[] buffer = new byte[8192];

            @Override
            public void onWritePossible() throws IOException {
                while (out.isReady()) {
                    int read = slot.content.read(buffer);
                    if (read < 0) {
                        slot.close();
                        async.complete();
                        return;
                    }
                    out.write(buffer, 0, read);
                }
            }

            @Override
            public void onError(Throwable gone) {
                // 받는 쪽이 연결을 끊었다. 서버의 오류가 아니라서 알리지 않는다.
                slot.close();
                async.complete();
            }
        });
    }
}
