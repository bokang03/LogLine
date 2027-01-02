package com.logline.domain.image.storage;

import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.http.apache5.Apache5HttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.S3Exception;

/** S3 호환 저장소. 버킷은 공개하지 않고 서버만 읽는다(설계 5.4). */
public final class S3ImageStorage extends TransactionFreeStorage implements AutoCloseable {

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(2);
    private static final Duration READ_TIMEOUT = Duration.ofSeconds(5);

    private final S3Client s3;
    private final String bucket;

    public S3ImageStorage(URI endpoint, String region, String bucket, String accessKey, String secretKey) {
        this.bucket = bucket;
        this.s3 = S3Client.builder()
                .endpointOverride(endpoint)
                .region(Region.of(region))
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(accessKey, secretKey)))
                .forcePathStyle(true)
                .httpClientBuilder(Apache5HttpClient.builder()
                        .connectionTimeout(CONNECT_TIMEOUT)
                        .socketTimeout(READ_TIMEOUT)
                        .connectionAcquisitionTimeout(CONNECT_TIMEOUT))
                // SDK의 자동 재시도를 끈다. 다시 하는 곳은 ImageFiles 하나다(설계 6.1).
                .overrideConfiguration(config -> config.retryStrategy(retry -> retry.maxAttempts(1)))
                .build();
    }

    @Override
    protected void put(String name, Path file, String contentType) {
        try {
            s3.putObject(request -> request.bucket(bucket).key(name).contentType(contentType),
                    RequestBody.fromFile(file));
        } catch (SdkException e) {
            throw failure(e);
        }
    }

    @Override
    protected Optional<Content> get(String name) {
        try {
            ResponseInputStream<GetObjectResponse> object = s3.getObject(request -> request.bucket(bucket).key(name));
            return Optional.of(new Content(object, object.response().contentLength()));
        } catch (NoSuchKeyException e) {
            return Optional.empty();
        } catch (SdkException e) {
            throw failure(e);
        }
    }

    @Override
    protected void remove(String name) {
        try {
            s3.deleteObject(request -> request.bucket(bucket).key(name));
        } catch (NoSuchKeyException e) {
            // 이미 없다.
        } catch (SdkException e) {
            throw failure(e);
        }
    }

    @Override
    protected List<StoredFile> all() {
        try {
            List<StoredFile> files = new ArrayList<>();
            s3.listObjectsV2Paginator(request -> request.bucket(bucket).prefix("images/"))
                    .contents()
                    .forEach(object -> files.add(new StoredFile(object.key(), object.lastModified())));
            return files;
        } catch (SdkException e) {
            throw failure(e);
        }
    }

    /** 저장소가 답했으면 거절, 아니면 응답 없음. */
    private static com.logline.domain.image.storage.StorageFailure failure(SdkException e) {
        return new com.logline.domain.image.storage.StorageFailure(!(e instanceof S3Exception), e);
    }

    @Override
    public void close() {
        s3.close();
    }
}
