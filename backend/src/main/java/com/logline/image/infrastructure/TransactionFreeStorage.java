package com.logline.image.infrastructure;

import com.logline.image.domain.ImageStorage;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 저장소 구현의 공통 부분. 느린 일이 DB 연결을 붙잡지 않게 트랜잭션 안의 호출을 거절하고(설계 1.8),
 * 이미지 키로 만든 이름만 받는다.
 */
public abstract class TransactionFreeStorage implements ImageStorage {

    private static final Pattern NAME = Pattern.compile("images/[A-Za-z0-9_-]{22}/(main|thumb)");

    protected static boolean isObjectName(String name) {
        return NAME.matcher(name).matches();
    }

    @Override
    public final void write(String name, Path file, String contentType) {
        check(name);
        put(name, file, contentType);
    }

    @Override
    public final Optional<Content> read(String name) {
        check(name);
        return get(name);
    }

    @Override
    public final void delete(String name) {
        check(name);
        remove(name);
    }

    @Override
    public final List<StoredFile> list() {
        outsideTransaction();
        return all();
    }

    protected abstract void put(String name, Path file, String contentType);

    protected abstract Optional<Content> get(String name);

    protected abstract void remove(String name);

    protected abstract List<StoredFile> all();

    private static void check(String name) {
        outsideTransaction();
        if (!isObjectName(name)) {
            throw new IllegalArgumentException("invalid object name");
        }
    }

    private static void outsideTransaction() {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("storage must not be called inside a database transaction");
        }
    }
}
