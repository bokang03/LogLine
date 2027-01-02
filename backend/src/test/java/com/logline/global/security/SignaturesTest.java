package com.logline.global.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.logline.domain.reader.ReaderTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** 줄바꿈으로 값을 잇기 때문에 줄바꿈이 있는 값은 서명하지도 비교하지도 않는다. */
class SignaturesTest extends ReaderTestBase {

    @Autowired
    Signatures signatures;

    @Test
    void valuesWithLineBreaksAreRefused() {
        String signature = signatures.sign("image", "a", "b");
        assertThat(signatures.matches(signature, "image", "a", "b")).isTrue();
        for (String broken : new String[] {"a\nb", "a\rb"}) {
            assertThatThrownBy(() -> signatures.sign("image", broken)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> signatures.sign(broken, "a")).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> signatures.matches(signature, "image", broken))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> signatures.matches(null, "image", broken))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }
}
