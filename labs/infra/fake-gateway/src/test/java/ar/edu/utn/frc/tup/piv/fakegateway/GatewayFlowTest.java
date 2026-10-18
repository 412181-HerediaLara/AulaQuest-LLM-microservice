package ar.edu.utn.frc.tup.piv.fakegateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.fakegateway.identity.Hs256Jwt;
import jakarta.servlet.http.Cookie;
import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@SpringBootTest
@AutoConfigureMockMvc
class GatewayFlowTest {

    private static final String ADMIN_ID = "00000000-0000-4000-8000-000000000001";
    private static final String TEACHER_ID = "00000000-0000-4000-8000-000000000002";
    private static final String TRACEPARENT = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";
    private static final UpstreamStub LLM = upstream();
    private static final UpstreamStub PLATFORM = upstream();
    @Autowired
    private MockMvc mvc;

    @Autowired
    private Hs256Jwt jwt;

    @AfterAll
    static void stopUpstreams() {
        LLM.close();
        PLATFORM.close();
    }

    @DynamicPropertySource
    static void upstreams(DynamicPropertyRegistry registry) {
        registry.add("LLM_SERVICE_URL", LLM::url);
        registry.add("PLATFORM_FIXTURES_URL", PLATFORM::url);
    }

    private static UpstreamStub upstream() {
        try {
            return new UpstreamStub();
        } catch (IOException ex) {
            throw new IllegalStateException("No se pudo arrancar el upstream de prueba", ex);
        }
    }

    @Test
    void loginSetsHttpOnlyLaxCookieForFixturePersona() throws Exception {
        mvc.perform(post("/lab/login").contentType(MediaType.APPLICATION_JSON).content("{\"personaId\":\"profesor\"}"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.SET_COOKIE, org.hamcrest.Matchers.containsString("fu_at=")))
                .andExpect(header().string(HttpHeaders.SET_COOKIE, org.hamcrest.Matchers.containsString("HttpOnly")))
                .andExpect(header().string(HttpHeaders.SET_COOKIE, org.hamcrest.Matchers.containsString("SameSite=Lax")))
                .andExpect(jsonPath("$.sub").value(TEACHER_ID))
                .andExpect(jsonPath("$.roles[0]").value("PROFESSOR"));
    }

    @Test
    void loginWithUnknownPersonaIsProblemDetail400() throws Exception {
        mvc.perform(post("/lab/login").contentType(MediaType.APPLICATION_JSON).content("{\"personaId\":\"nadie\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(header().string(HttpHeaders.CONTENT_TYPE, org.hamcrest.Matchers.containsString("problem+json")));
    }

    @Test
    void loginWithBlankPersonaIsRejectedByValidation() throws Exception {
        mvc.perform(post("/lab/login").contentType(MediaType.APPLICATION_JSON).content("{\"personaId\":\" \"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void logoutExpiresCookie() throws Exception {
        mvc.perform(post("/lab/logout"))
                .andExpect(status().isNoContent())
                .andExpect(header().string(HttpHeaders.SET_COOKIE, org.hamcrest.Matchers.containsString("Max-Age=0")));
    }

    @Test
    void forgedIdentityHeadersAreDiscardedAndReplacedByVerifiedUser() throws Exception {
        ResultActions result = mvc.perform(post("/api/llm/v1/x").cookie(userCookie(ADMIN_ID, "llm-service"))
                .header("X-User-Id", "forged-user")
                .header("X-User-Roles", "FORGED")
                .header("X-Service-Id", "forged-service")
                .header("X-Service-Scopes", "forged:scope")
                .header("X-Delegated-User", "forged")
                .header("X-Teacher-Course-Ids", "forged")
                .header("X-Workbench-Profile", "forged")
                .header("X-Session-Id", "forged")
                .header("X-Principal-Type", "service")
                .content("{\"a\":1}").contentType(MediaType.APPLICATION_JSON));

        result.andExpect(status().isOk());
        UpstreamStub.Recorded seen = LLM.last();
        assertThat(seen.header("X-User-Id")).isEqualTo(ADMIN_ID);
        assertThat(seen.header("X-User-Roles")).isEqualTo("ADMIN");
        assertThat(seen.header("X-Principal-Type")).isEqualTo("user");
        assertThat(seen.header("X-Session-Id")).isNotEqualTo("forged").isNotNull();
        assertThat(seen.header("X-Service-Id")).isNull();
        assertThat(seen.header("X-Service-Scopes")).isNull();
        assertThat(seen.header("X-Delegated-User")).isNull();
        assertThat(seen.header("X-Teacher-Course-Ids")).isNull();
        assertThat(seen.header("X-Workbench-Profile")).isNull();
        assertThat(seen.body()).isEqualTo("{\"a\":1}");
        assertThat(seen.method()).isEqualTo("POST");
    }

    @Test
    void userCookieDoesNotForwardCookieOrBearerToUpstream() throws Exception {
        mvc.perform(get("/api/llm/v1/x").cookie(userCookie(TEACHER_ID, "llm-service")))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Request-Id", org.hamcrest.Matchers.notNullValue()));

        UpstreamStub.Recorded seen = LLM.last();
        assertThat(seen.header("Cookie")).isNull();
        assertThat(seen.header("Authorization")).isNull();
        assertThat(seen.header("X-Principal-Type")).isEqualTo("user");
    }

    @Test
    void bearerServiceInjectsServiceIdentityAndKeepsBearer() throws Exception {
        String bearer = serviceToken("llm-service", "llm.evaluation.run");

        mvc.perform(get("/api/llm/v1/x").header(HttpHeaders.AUTHORIZATION, "Bearer " + bearer))
                .andExpect(status().isOk());

        UpstreamStub.Recorded seen = LLM.last();
        assertThat(seen.header("X-Principal-Type")).isEqualTo("service");
        assertThat(seen.header("X-Service-Id")).isEqualTo("course-service-client");
        assertThat(seen.header("X-Service-Scopes")).isEqualTo("llm.evaluation.run");
        assertThat(seen.header("Authorization")).isEqualTo("Bearer " + bearer);
        assertThat(seen.header("X-User-Id")).isNull();
    }

    @Test
    void bearerWinsOverCookieAndNeverMixesPrincipals() throws Exception {
        String bearer = serviceToken("llm-service", "llm.evaluation.run");

        mvc.perform(get("/api/llm/v1/x").cookie(userCookie(ADMIN_ID, "llm-service"))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + bearer))
                .andExpect(status().isOk());

        UpstreamStub.Recorded seen = LLM.last();
        assertThat(seen.header("X-Principal-Type")).isEqualTo("service");
        assertThat(seen.header("X-User-Id")).isNull();
        assertThat(seen.header("X-User-Roles")).isNull();
        assertThat(seen.header("X-Session-Id")).isNull();
    }

    @Test
    void privateRouteWithoutCredentialIs401() throws Exception {
        mvc.perform(get("/api/llm/v1/x")).andExpect(status().isUnauthorized());
    }

    @Test
    void invalidSignatureOnCookieIs401() throws Exception {
        Hs256Jwt other = new Hs256Jwt("another-lab-secret-that-is-long-enough-123", java.time.Clock.systemUTC());
        String forged = other.issue(userClaims(ADMIN_ID, List.of("llm-service"), "course.enrollment.read", 600));

        mvc.perform(get("/api/llm/v1/x").cookie(new Cookie("fu_at", forged)))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void expiredCookieIs401() throws Exception {
        String expired = jwt.issue(userClaims(ADMIN_ID, List.of("llm-service"), "course.enrollment.read", -60));

        mvc.perform(get("/api/llm/v1/x").cookie(new Cookie("fu_at", expired))).andExpect(status().isUnauthorized());
    }

    @Test
    void userTokenPresentedAsBearerIs401() throws Exception {
        String userAsBearer = jwt.issue(userClaims(ADMIN_ID, List.of("llm-service"), "course.enrollment.read", 600));

        mvc.perform(get("/api/llm/v1/x").header(HttpHeaders.AUTHORIZATION, "Bearer " + userAsBearer))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void nonBearerAuthorizationSchemeIs401() throws Exception {
        mvc.perform(get("/api/llm/v1/x").header(HttpHeaders.AUTHORIZATION, "Basic abc"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void wrongAudienceOnLlmRouteIs403() throws Exception {
        mvc.perform(get("/api/llm/v1/x").cookie(userCookie(ADMIN_ID, "course-service")))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/llm/v1/x").header(HttpHeaders.AUTHORIZATION,
                        "Bearer " + serviceToken("course-service", "course.enrollment.read")))
                .andExpect(status().isForbidden());
    }

    @Test
    void courseRouteRequiresAudienceAndScope() throws Exception {
        mvc.perform(get("/api/course/v1/enrollments").header(HttpHeaders.AUTHORIZATION,
                        "Bearer " + serviceToken("llm-service", "course.enrollment.read")))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/course/v1/enrollments").header(HttpHeaders.AUTHORIZATION,
                        "Bearer " + serviceToken("course-service", "llm.evaluation.run")))
                .andExpect(status().isForbidden());
    }

    @Test
    void courseRouteAcceptsUserWithScopeAndReachesPlatformFixtures() throws Exception {
        mvc.perform(get("/api/course/v1/enrollments").cookie(userCookie(TEACHER_ID, "course-service")))
                .andExpect(status().isOk())
                .andExpect(bodyEquals("upstream-ok"));

        assertThat(PLATFORM.last().target()).isEqualTo("/api/course/v1/enrollments");
        assertThat(PLATFORM.last().header("X-Principal-Type")).isEqualTo("user");
    }

    @Test
    void challengeRouteAcceptsServiceWithAudienceAndScopeAndInjectsServiceIdentity() throws Exception {
        String path = "/api/challenge/course-cohorts/00000000-0000-4000-8000-000000000201/challenges";
        mvc.perform(get(path).header(HttpHeaders.AUTHORIZATION,
                        "Bearer " + serviceToken("challenge-service", "challenge.catalog.read")))
                .andExpect(status().isOk())
                .andExpect(bodyEquals("upstream-ok"));

        assertThat(PLATFORM.last().target()).isEqualTo(path);
        assertThat(PLATFORM.last().header("X-Principal-Type")).isEqualTo("service");
    }

    @Test
    void challengeRouteRejectsWrongAudienceWrongScopeAndNoCredential() throws Exception {
        String path = "/api/challenge/course-cohorts/00000000-0000-4000-8000-000000000201/challenges";
        mvc.perform(get(path).header(HttpHeaders.AUTHORIZATION,
                        "Bearer " + serviceToken("course-service", "challenge.catalog.read")))
                .andExpect(status().isForbidden());
        mvc.perform(get(path).header(HttpHeaders.AUTHORIZATION,
                        "Bearer " + serviceToken("challenge-service", "course.enrollment.read")))
                .andExpect(status().isForbidden());
        mvc.perform(get(path)).andExpect(status().isUnauthorized());
    }

    @Test
    void publicTokenRouteNeedsNoCredentialAndAddsNoIdentity() throws Exception {
        mvc.perform(post("/api/users/public/auth/token").contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .content("grant_type=client_credentials").cookie(userCookie(ADMIN_ID, "course-service")))
                .andExpect(status().isOk());

        UpstreamStub.Recorded seen = PLATFORM.last();
        assertThat(seen.target()).isEqualTo("/api/users/public/auth/token");
        assertThat(seen.header("X-Principal-Type")).isNull();
        assertThat(seen.header("X-User-Id")).isNull();
        assertThat(seen.header("Cookie")).isNull();
    }

    @Test
    void coursesPluralPrefixIsNotSupported() throws Exception {
        mvc.perform(get("/api/courses/v1/enrollments").cookie(userCookie(ADMIN_ID, "course-service")))
                .andExpect(status().isNotFound());
    }

    @Test
    void validTraceparentAndRequestIdArePreserved() throws Exception {
        mvc.perform(get("/api/llm/v1/x").cookie(userCookie(ADMIN_ID, "llm-service"))
                        .header("traceparent", TRACEPARENT).header("X-Request-Id", "req-123"))
                .andExpect(status().isOk())
                .andExpect(header().string("traceparent", TRACEPARENT))
                .andExpect(header().string("X-Request-Id", "req-123"));

        assertThat(LLM.last().header("traceparent")).isEqualTo(TRACEPARENT);
        assertThat(LLM.last().header("X-Request-Id")).isEqualTo("req-123");
    }

    @Test
    void malformedTraceContextIsReplacedWithGeneratedValues() throws Exception {
        mvc.perform(get("/api/llm/v1/x").cookie(userCookie(ADMIN_ID, "llm-service"))
                        .header("traceparent", "no-es-w3c").header("X-Request-Id", "con espacios"))
                .andExpect(status().isOk());

        assertThat(LLM.last().header("traceparent")).matches("^00-[0-9a-f]{32}-[0-9a-f]{16}-01$");
        assertThat(LLM.last().header("X-Request-Id")).isNotBlank().doesNotContain(" ");
    }

    private static org.springframework.test.web.servlet.ResultMatcher bodyEquals(String expected) {
        return result -> assertThat(result.getResponse().getContentAsString()).isEqualTo(expected);
    }

    private Cookie userCookie(String sub, String audience) {
        return new Cookie("fu_at", jwt.issue(userClaims(sub, List.of(audience), "course.enrollment.read", 600)));
    }

    private String serviceToken(String audience, String scope) {
        long now = Instant.now().getEpochSecond();
        return jwt.issue(Map.of("sub", "course-service-client", "aud", List.of(audience), "scope", scope,
                "token_use", "service", "iat", now, "exp", now + 600));
    }

    private static Map<String, Object> userClaims(String sub, List<String> aud, String scope, long ttlSeconds) {
        long now = Instant.now().getEpochSecond();
        return Map.of("sub", sub, "roles", List.of("ADMIN"), "sid", "session-1", "aud", aud,
                "scope", scope, "token_use", "user", "iat", now, "exp", now + ttlSeconds);
    }
}
