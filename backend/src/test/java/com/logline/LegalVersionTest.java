package com.logline;

import static org.assertj.core.api.Assertions.assertThat;

import com.logline.common.legal.DocumentVersions;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import org.junit.jupiter.api.Test;

/**
 * 약관과 방침의 본문을 고치면 버전을 올려야 한다. 올리지 않으면 예전 버전으로 동의가 기록된다.
 * 본문을 고쳤다면 DocumentVersions의 버전을 올리고 아래의 버전과 해시를 함께 바꾼다.
 * 공개하기 전의 초안을 고칠 때만 해시를 바꾸고 버전은 둘 수 있다.
 */
class LegalVersionTest {

    @Test
    void changingADocumentRequiresANewVersion() throws Exception {
        assertThat(DocumentVersions.TERMS + " " + hash("terms")).as("이용약관")
                .isEqualTo("2027-01-01-draft 699059187205dd8f11f86d56c3a5a9d587106509185156811dd136a92f5412fc");
        assertThat(DocumentVersions.PRIVACY + " " + hash("privacy")).as("개인정보처리방침")
                .isEqualTo("2027-01-01-draft 8b5e72b204e2d83f8e75635ac743d8965d8b24adc99da27cf241a3bbbf7a44df");
    }

    private static String hash(String name) throws Exception {
        try (var template = LegalVersionTest.class.getResourceAsStream("/templates/legal/" + name + ".html")) {
            String text = new String(template.readAllBytes(), StandardCharsets.UTF_8).replace("\r\n", "\n");
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        }
    }
}
