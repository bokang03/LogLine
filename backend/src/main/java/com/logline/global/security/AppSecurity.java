package com.logline.global.security;

import com.logline.global.site.Site;
import com.logline.global.site.SiteAddresses;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.http.converter.FormHttpMessageConverter;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.endpoint.RestClientAuthorizationCodeTokenResponseClient;
import org.springframework.security.oauth2.client.http.OAuth2ErrorResponseErrorHandler;
import org.springframework.security.oauth2.client.oidc.authentication.OidcIdTokenDecoderFactory;
import org.springframework.security.oauth2.client.oidc.authentication.OidcIdTokenValidator;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestRedirectFilter;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizedClientRepository;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2AuthorizationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.core.converter.ClaimTypeConverter;
import org.springframework.security.oauth2.core.http.converter.OAuth2AccessTokenResponseHttpMessageConverter;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtDecoderFactory;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextHolderFilter;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.CsrfTokenRequestHandler;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;
import org.springframework.security.web.csrf.XorCsrfTokenRequestAttributeHandler;
import org.springframework.security.web.firewall.RequestRejectedHandler;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestTemplate;

/**
 * Spring Security는 작업 주소에만 적용한다. 헤더를 정하는 곳은 global/site 하나이므로 기본 헤더는 끈다.
 * 블로그 주소에 적용하면 세션을 만들려다 500이 난다(설계 1.3).
 */
@Configuration(proxyBeanMethods = false)
@EnableWebSecurity
class AppSecurity {

    /** 설계 6.5의 제공자 연결과 응답 대기 */
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(3);
    private static final Duration READ_TIMEOUT = Duration.ofSeconds(5);

    /**
     * 방화벽은 체인에 맞지 않는 블로그 주소의 요청도 검사한다. 정리되지 않은 경로처럼 거절한 요청은
     * 기본값인 400이 아니라 지금까지처럼 404로 답한다.
     */
    @Bean
    RequestRejectedHandler rejectedRequests() {
        return (request, response, rejected) -> response.sendError(HttpServletResponse.SC_NOT_FOUND);
    }

    @Bean
    SecurityContextRepository securityContexts() {
        return new HttpSessionSecurityContextRepository();
    }

    @Bean
    HttpSessionCsrfTokenRepository csrfTokens() {
        return new HttpSessionCsrfTokenRepository();
    }

    @Bean
    CsrfTokenRequestHandler csrfTokenHandler() {
        XorCsrfTokenRequestAttributeHandler standard = new XorCsrfTokenRequestAttributeHandler();
        return new CsrfTokenRequestHandler() {
            @Override
            public void handle(HttpServletRequest request, HttpServletResponse response, Supplier<CsrfToken> token) {
                standard.handle(request, response, token);
            }

            @Override
            public String resolveCsrfTokenValue(HttpServletRequest request, CsrfToken token) {
                // API는 헤더로만 받는다(설계 3.1). 그 밖의 폼(개발용 로그인)은 폼 값도 받는다.
                if (Site.isApi(request) && request.getHeader(token.getHeaderName()) == null) {
                    return null;
                }
                return standard.resolveCsrfTokenValue(request, token);
            }
        };
    }

    @Bean
    LoginSession loginSession(SecurityContextRepository contexts, HttpSessionCsrfTokenRepository tokens,
            CsrfTokenRequestHandler handler) {
        return new LoginSession(contexts, tokens, handler);
    }

    /** 설계 3.3. GET /api/session은 IP마다 1분 120회. 저장하는 IP는 1만 개까지. */
    @Bean
    RateLimiter sessionRateLimiter() {
        return new RateLimiter(120, 10_000, Clock.systemUTC());
    }

    /** 설계 3.3. 로그인 시작은 IP마다 1분 30회. */
    @Bean
    LoginStartLimit loginStartLimit() {
        return new LoginStartLimit(new RateLimiter(30, 10_000, Clock.systemUTC()));
    }

    /** 키가 있는 제공자만 등록한다. 운영은 키가 없으면 시작하지 않는다(RequiredSettingsCheck). */
    @Bean
    ClientRegistrationRepository clientRegistrations(Environment environment, SiteAddresses addresses,
            ObjectProvider<SocialProviders> override) {
        SocialProviders providers = override.getIfAvailable(SocialProviders::real);
        Map<String, ClientRegistration> registrations = providers.byId().entrySet().stream()
                .filter(entry -> !environment.getProperty("logline." + entry.getKey() + ".client-id", "").isBlank()
                        && !environment.getProperty("logline." + entry.getKey() + ".client-secret", "").isBlank())
                .collect(Collectors.toUnmodifiableMap(Map.Entry::getKey, entry -> registration(
                        entry.getKey(), entry.getValue(), environment, addresses)));
        return new Registrations(registrations);
    }

    record Registrations(Map<String, ClientRegistration> byId) implements ClientRegistrationRepository {
        @Override
        public ClientRegistration findByRegistrationId(String id) {
            return byId.get(id);
        }

        /** 비밀값이 로그에 남지 않게 한다. */
        @Override
        public String toString() {
            return "Registrations" + byId.keySet();
        }
    }

    private static ClientRegistration registration(String id, SocialProviders.Provider provider,
            Environment environment, SiteAddresses addresses) {
        return ClientRegistration.withRegistrationId(id)
                .clientId(environment.getProperty("logline." + id + ".client-id"))
                .clientSecret(environment.getProperty("logline." + id + ".client-secret"))
                .clientAuthenticationMethod(provider.secretInBody()
                        ? ClientAuthenticationMethod.CLIENT_SECRET_POST
                        : ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                // 요청의 Host가 아니라 설정한 작업 주소를 쓴다.
                .redirectUri(addresses.appOrigin() + "/login/oauth2/code/" + id)
                .scope("openid")
                .authorizationUri(provider.authorizationUri())
                .tokenUri(provider.tokenUri())
                .jwkSetUri(provider.jwkSetUri())
                .issuerUri(provider.issuer())
                .userNameAttributeName("sub")
                .build();
    }

    /** ID 토큰의 서명, 발급자, 대상, 만료를 확인한다. 공개 키 요청에도 시간 제한을 둔다. */
    @Bean
    // NimbusJwtDecoder는 아직 RestOperations만 받는다.
    @SuppressWarnings("removal")
    JwtDecoderFactory<ClientRegistration> idTokenDecoders() {
        RestTemplate rest = new RestTemplate(requests());
        Map<String, JwtDecoder> decoders = new ConcurrentHashMap<>();
        return registration -> decoders.computeIfAbsent(registration.getRegistrationId(), id -> {
            NimbusJwtDecoder decoder = NimbusJwtDecoder
                    .withJwkSetUri(registration.getProviderDetails().getJwkSetUri())
                    .restOperations(rest)
                    .build();
            decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                    new JwtTimestampValidator(), new OidcIdTokenValidator(registration),
                    // 빈 sub로는 로그인한 사람을 만들 수 없어 500이 된다. 토큰 오류로 거절한다.
                    new JwtClaimValidator<String>("sub", sub -> sub != null && !sub.isBlank())));
            decoder.setClaimSetConverter(
                    new ClaimTypeConverter(OidcIdTokenDecoderFactory.createDefaultClaimTypeConverters()));
            return decoder;
        });
    }

    /** 인가 코드는 한 번만 쓸 수 있으므로 자동으로 다시 보내지 않는 클라이언트를 쓴다. */
    private static JdkClientHttpRequestFactory requests() {
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                .connectTimeout(CONNECT_TIMEOUT)
                .build());
        factory.setReadTimeout(READ_TIMEOUT);
        return factory;
    }

    private static RestClientAuthorizationCodeTokenResponseClient tokenClient() {
        RestClientAuthorizationCodeTokenResponseClient client = new RestClientAuthorizationCodeTokenResponseClient();
        OAuth2ErrorResponseErrorHandler errors = new OAuth2ErrorResponseErrorHandler();
        client.setRestClient(RestClient.builder()
                .requestFactory(requests())
                .configureMessageConverters(converters -> converters
                        .addCustomConverter(new FormHttpMessageConverter())
                        .addCustomConverter(new OAuth2AccessTokenResponseHttpMessageConverter()))
                .defaultStatusHandler(HttpStatusCode::isError, (request, response) -> {
                    // 본문과 상관없이 제공자 장애와 클라이언트 인증 오류를 알아볼 수 있게 한다.
                    if (response.getStatusCode().is5xxServerError()) {
                        throw new OAuth2AuthorizationException(new OAuth2Error(OAuth2ErrorCodes.SERVER_ERROR));
                    }
                    if (response.getStatusCode().value() == HttpStatus.UNAUTHORIZED.value()) {
                        throw new OAuth2AuthorizationException(new OAuth2Error(OAuth2ErrorCodes.INVALID_CLIENT));
                    }
                    errors.handleError(request.getURI(), request.getMethod(), response);
                })
                .build());
        return client;
    }

    @Bean
    SecurityFilterChain app(HttpSecurity http, SiteAddresses addresses, SecurityContextRepository contexts,
            HttpSessionCsrfTokenRepository tokens, CsrfTokenRequestHandler tokenHandler,
            ClientRegistrationRepository registrations, ObjectProvider<MemberDirectory> directory,
            LoginSession loginSession, LoginStartLimit loginStarts) throws Exception {
        MemberDirectory members = directory.getObject();
        SocialLoginHandlers login = new SocialLoginHandlers(members, loginSession);
        http.securityMatcher(request -> Site.of(request) == Site.APP)
                // 권한은 처리기마다 확인한다(AccessInterceptor). 없는 주소가 401이 아니라 404여야 한다.
                .authorizeHttpRequests(requests -> requests.anyRequest().permitAll())
                .headers(headers -> headers.disable())
                .requestCache(cache -> cache.disable())
                .logout(logout -> logout.disable())
                .securityContext(context -> context.securityContextRepository(contexts))
                .csrf(csrf -> csrf.csrfTokenRepository(tokens).csrfTokenRequestHandler(tokenHandler))
                // 오류 형식은 global/exception이 만든다. sendError로 넘긴다.
                .exceptionHandling(errors -> errors
                        .accessDeniedHandler((request, response, denied) ->
                                response.sendError(HttpServletResponse.SC_FORBIDDEN))
                        .authenticationEntryPoint((request, response, failed) ->
                                response.sendError(HttpServletResponse.SC_UNAUTHORIZED)))
                .oauth2Login(oauth -> oauth
                        .loginPage("/login")
                        .clientRegistrationRepository(registrations)
                        .authorizedClientRepository(new NoAuthorizedClients())
                        .tokenEndpoint(token -> token.accessTokenResponseClient(tokenClient()))
                        .successHandler(login::success)
                        .failureHandler(login::failure))
                .addFilterAfter(new MemberHandle(), SecurityContextHolderFilter.class)
                .addFilterBefore(new OriginFilter(addresses), CsrfFilter.class)
                .addFilterAfter(new MemberExistsFilter(members), CsrfFilter.class)
                .addFilterBefore(
                        new UnavailableProviderFilter(((Registrations) registrations).byId().keySet()),
                        OAuth2AuthorizationRequestRedirectFilter.class)
                // 알 수 없는 제공자와 키 없는 제공자를 거른 뒤, 세션이 만들어지기 전이다.
                .addFilterBefore(new LoginStartFilter(loginStarts.limiter()),
                        OAuth2AuthorizationRequestRedirectFilter.class);
        return http.build();
    }

    /** 제공자의 접근 토큰은 쓰지 않으므로 저장하지 않는다. */
    private static final class NoAuthorizedClients implements OAuth2AuthorizedClientRepository {

        @Override
        public <T extends OAuth2AuthorizedClient> T loadAuthorizedClient(String registrationId,
                Authentication principal, HttpServletRequest request) {
            return null;
        }

        @Override
        public void saveAuthorizedClient(OAuth2AuthorizedClient client, Authentication principal,
                HttpServletRequest request, HttpServletResponse response) {
        }

        @Override
        public void removeAuthorizedClient(String registrationId, Authentication principal,
                HttpServletRequest request, HttpServletResponse response) {
        }
    }
}
