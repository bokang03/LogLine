package com.logline;

import com.logline.global.security.SocialProviders;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** 시험 안에서 켜는 소셜 로그인 제공자. 토큰과 공개 키 주소를 흉내 낸다. 키는 실행할 때 만든다. */
public final class FakeProvider {

    public static final String CLIENT_ID = "test-id";

    /** 인가 코드 하나에 대한 답. */
    public record Answer(int status, long delayMillis, String idToken) {
    }

    private final RSAKey key = newKey();
    private final RSAKey otherKey = newKey();
    private final Map<String, Answer> codes = new ConcurrentHashMap<>();
    private final HttpServer server;
    private final ExecutorService executor = Executors.newCachedThreadPool();

    public FakeProvider() {
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        server.setExecutor(executor);
        server.createContext("/jwks", exchange ->
                respond(exchange, 200, new JWKSet(key.toPublicJWK()).toString()));
        server.createContext("/token", this::token);
        server.start();
    }

    public void stop() {
        server.stop(0);
        executor.shutdownNow();
    }

    public String base() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    public SocialProviders providers() {
        SocialProviders.Provider kakao = new SocialProviders.Provider(
                base() + "/authorize", base() + "/token", base() + "/jwks", base(), true);
        SocialProviders.Provider google = new SocialProviders.Provider(
                base() + "/authorize", base() + "/token", base() + "/jwks", base(), false);
        return new SocialProviders(Map.of("kakao", kakao, "google", google));
    }

    public JWTClaimsSet.Builder claims(String subject, String nonce) {
        Instant now = Instant.now();
        return new JWTClaimsSet.Builder()
                .issuer(base())
                .subject(subject)
                .audience(List.of(CLIENT_ID))
                .issueTime(Date.from(now))
                .expirationTime(Date.from(now.plusSeconds(600)))
                .claim("nonce", nonce);
    }

    /** 올바른 ID 토큰을 돌려줄 인가 코드. */
    public String code(String subject, String nonce) {
        return code(new Answer(200, 0, sign(claims(subject, nonce).build(), false)));
    }

    public String code(Answer answer) {
        String code = "code-" + UUID.randomUUID();
        codes.put(code, answer);
        return code;
    }

    public String sign(JWTClaimsSet claims, boolean withWrongKey) {
        try {
            // 틀린 키로 서명해도 키 번호는 공개한 것을 적는다.
            SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.getKeyID()).build(),
                    claims);
            jwt.sign(new RSASSASigner(withWrongKey ? otherKey : key));
            return jwt.serialize();
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
    }

    private void token(HttpExchange exchange) throws IOException {
        String form = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        String code = null;
        for (String pair : form.split("&")) {
            if (pair.startsWith("code=")) {
                code = URLDecoder.decode(pair.substring(5), StandardCharsets.UTF_8);
            }
        }
        Answer answer = code == null ? null : codes.remove(code);
        if (answer == null) {
            respond(exchange, 400, "{\"error\":\"invalid_grant\"}");
            return;
        }
        try {
            Thread.sleep(answer.delayMillis());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        }
        respond(exchange, answer.status(), answer.status() == 200
                ? "{\"access_token\":\"access-" + UUID.randomUUID() + "\",\"token_type\":\"Bearer\","
                        + "\"expires_in\":600,\"scope\":\"openid\",\"id_token\":\"" + answer.idToken() + "\"}"
                : "{\"error\":\"server_error\"}");
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    private static RSAKey newKey() {
        try {
            return new RSAKeyGenerator(2048).keyID(UUID.randomUUID().toString()).generate();
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
    }
}
