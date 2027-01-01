package com.logline.common.site;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AppScreenTest {

    @Test
    void developmentRereadsTheFileAndToleratesItsAbsence(@TempDir Path directory) throws IOException {
        AppScreen screen = new AppScreen("file:" + directory, true, "a<b@logline.test");
        assertThat(screen.index()).isEmpty();

        Files.writeString(directory.resolve("index.html"), "<p>one __LOGLINE_CONTACT__</p>");
        AppScreen.Index first = screen.index().orElseThrow();
        Files.writeString(directory.resolve("index.html"), "<p>two</p>");
        AppScreen.Index second = screen.index().orElseThrow();

        assertThat(first.html()).isEqualTo("<p>one a&lt;b@logline.test</p>");
        assertThat(first.version()).matches("[0-9a-f]{12}").isNotEqualTo(second.version());
    }

    @Test
    void productionDoesNotStartWithoutTheFile(@TempDir Path directory) {
        assertThatThrownBy(() -> new AppScreen("file:" + directory, false, "c"))
                .hasMessageContaining("화면 파일이 없어 시작할 수 없습니다");
    }
}
