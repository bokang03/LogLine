package com.logline;

import com.logline.image.infrastructure.S3ImageStorage;
import java.net.URI;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;

/** 시험용 S3 호환 저장소(설계 1.4). 실제 S3에는 요청하지 않는다. */
@Import(ImageOnS3Test.Storage.class)
class ImageOnS3Test extends ImageContract {

    private static final GenericContainer<?> S3 = new GenericContainer<>("adobe/s3mock:5.2.3")
            .withExposedPorts(9090)
            .waitingFor(Wait.forListeningPort());
    private static final String BUCKET = "logline-test";

    static {
        S3.start();
        try (S3Client client = S3Client.builder()
                .endpointOverride(endpoint())
                .region(Region.US_EAST_1)
                .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create("test", "test")))
                .forcePathStyle(true)
                .build()) {
            client.createBucket(request -> request.bucket(BUCKET));
        }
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
