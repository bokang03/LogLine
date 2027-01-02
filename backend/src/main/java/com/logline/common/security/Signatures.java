package com.logline.common.security;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * HMAC 서명(설계 5.4). 쓰임마다 앞에 붙이는 말이 달라 한 곳의 서명을 다른 곳에 쓸 수 없다. 값은 줄바꿈으로
 * 잇는다. 부르는 쪽은 줄바꿈이 없는 값만 넘긴다.
 */
@Component
public class Signatures {

    private static final int BYTES = 16;

    private final SecretKeySpec key;

    Signatures(@Value("${logline.signing-key:}") String encoded) {
        byte[] bytes = Base64.getDecoder().decode(encoded.strip());
        if (bytes.length == 0) {
            // 운영은 값이 없으면 시작하지 않는다(RequiredSettingsCheck). 개발 PC는 켤 때마다 새로 만든다.
            bytes = new byte[32];
            new SecureRandom().nextBytes(bytes);
        }
        this.key = new SecretKeySpec(bytes, "HmacSHA256");
    }

    public String sign(String purpose, String... values) {
        try {
            Mac mac = Mac.getInstance(key.getAlgorithm());
            mac.init(key);
            byte[] full = mac.doFinal((purpose + "\n" + String.join("\n", values)).getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(Arrays.copyOf(full, BYTES));
        } catch (GeneralSecurityException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    /** 상수 시간으로 비교한다. */
    public boolean matches(String signature, String purpose, String... values) {
        return signature != null && MessageDigest.isEqual(sign(purpose, values).getBytes(StandardCharsets.UTF_8),
                signature.getBytes(StandardCharsets.UTF_8));
    }
}
