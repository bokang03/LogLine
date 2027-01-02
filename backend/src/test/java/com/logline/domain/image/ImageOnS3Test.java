package com.logline.domain.image;

import static org.assertj.core.api.Assertions.assertThat;

import com.logline.domain.image.scheduler.ReconcileStorage;
import com.logline.domain.image.storage.S3ImageStorage;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.S3Object;

/** 시험용 S3 호환 저장소(설계 1.4). 실제 S3에는 요청하지 않는다. */
@Import(ImageOnS3Test.Storage.class)
class ImageOnS3Test extends ImageContract {

    private static final GenericContainer<?> S3 = new GenericContainer<>("adobe/s3mock:5.2.3")
            .withExposedPorts(9090)
            .waitingFor(Wait.forListeningPort());
    private static final String BUCKET = "logline-test";

    static {
        S3.start();
        try (S3Client client = s3()) {
            client.createBucket(request -> request.bucket(BUCKET));
        }
    }

    @Autowired
    ReconcileStorage reconcile;

    /** 콘솔의 폴더 표시나 옛 이름 규칙의 객체는 세지도, 예약하지도, 지우지도 않는다(설계 5.5). */
    @Test
    void objectsWithOtherNamesAreNeitherCountedNorDeleted(CapturedOutput output) {
        List<String> others = List.of("images/", "images/old-name.jpg", "images/AAAAAAAAAAAAAAAAAAAAAA/original",
                "images/short/main");
        try (S3Client client = s3()) {
            others.forEach(name -> client.putObject(request -> request.bucket(BUCKET).key(name),
                    RequestBody.fromString("x")));
            advance(Duration.ofHours(25));

            ReconcileStorage.Result result = reconcile.run();

            assertThat(result).isEqualTo(new ReconcileStorage.Result(0, 0, 0, 0));
            assertThat(count("object_deletions")).isZero();
            assertThat(output.getOut()).contains("storage_unknown_objects");
            assertThat(client.listObjectsV2(request -> request.bucket(BUCKET)).contents())
                    .extracting(S3Object::key).containsExactlyInAnyOrderElementsOf(others);
            others.forEach(name -> client.deleteObject(request -> request.bucket(BUCKET).key(name)));
        }
    }

    private static S3Client s3() {
        return S3Client.builder()
                .endpointOverride(endpoint())
                .region(Region.US_EAST_1)
                .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create("test", "test")))
                .forcePathStyle(true)
                .build();
    }

    private static URI endpoint() {
        return URI.create("http://" + S3.getHost() + ":" + S3.getMappedPort(9090));
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Storage {

        @Bean(REAL)
        S3ImageStorage realStorage() {
            return new S3ImageStorage(endpoint(), "us-east-1", BUCKET, "test", "test");
        }
    }
}
