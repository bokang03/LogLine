package com.logline.domain.image.storage;

public final class StorageFailure extends RuntimeException {

    private final boolean noResponse;

    /** noResponse: 응답이 없었다(시간 초과, 연결 실패). 거절당한 것과 달리 한 번 다시 해 본다. */
    public StorageFailure(boolean noResponse, Throwable cause) {
        super(noResponse ? "storage did not respond" : "storage rejected the request", cause);
        this.noResponse = noResponse;
    }

    public boolean noResponse() {
        return noResponse;
    }
}
