package com.logline.domain.image;

import com.logline.dev.LocalImageStorage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;

/** 개발 PC의 폴더 저장소 */
@Import(ImageOnFolderTest.Storage.class)
class ImageOnFolderTest extends ImageContract {

    @TestConfiguration(proxyBeanMethods = false)
    static class Storage {

        @Bean(REAL)
        LocalImageStorage realStorage() throws IOException {
            Path directory = Files.createTempDirectory("logline-images-test-");
            directory.toFile().deleteOnExit();
            return new LocalImageStorage(directory);
        }
    }
}
