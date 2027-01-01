package com.logline.image.infrastructure;

import com.logline.image.domain.TempSpace;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;

@Configuration(proxyBeanMethods = false)
class StorageSetup {

    @Bean
    TempSpace tempSpace() {
        Path directory = Path.of(System.getProperty("java.io.tmpdir"));
        return () -> {
            try {
                return Files.getFileStore(directory).getUsableSpace();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        };
    }

    /** 개발 PC(local)는 local 소스 세트의 폴더 저장소를 쓴다. */
    @Bean
    @Profile("!local")
    S3ImageStorage s3ImageStorage(Environment environment) {
        return new S3ImageStorage(
                URI.create(environment.getRequiredProperty("logline.s3.endpoint")),
                environment.getRequiredProperty("logline.s3.region"),
                environment.getRequiredProperty("logline.s3.bucket"),
                environment.getRequiredProperty("logline.s3.access-key"),
                environment.getRequiredProperty("logline.s3.secret-key"));
    }
}
