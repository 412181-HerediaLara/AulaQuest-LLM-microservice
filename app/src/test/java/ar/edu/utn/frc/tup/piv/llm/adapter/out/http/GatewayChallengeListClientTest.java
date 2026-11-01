package ar.edu.utn.frc.tup.piv.llm.adapter.out.http;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ChallengeListPort.ChallengeSummary;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class GatewayChallengeListClientTest {
  private static final UUID COHORT = UUID.fromString("00000000-0000-4000-8000-000000000201");
  private static final String URL =
      "http://gateway/api/challenge/course-cohorts/00000000-0000-4000-8000-000000000201/challenges";
  private static final CallerIdentity CALLER = new CallerIdentity("gateway", UUID.randomUUID(), "req-1", "tp-1");

  private final RestClient.Builder builder = RestClient.builder();
  private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
  private static final UUID ORG = UUID.fromString("aaaaaaaa-0000-4000-8000-00000000000a");
  private final List<String> requested = new ArrayList<>();
  private final GatewayChallengeListClient client = new GatewayChallengeListClient(
      builder, "http://gateway",
      new OrganizationServiceToken((audience, scopes, onBehalfOf, organizationId) -> {
        requested.add(audience + "|" + scopes + "|" + organizationId);
        return "svc-token";
      }),
      "challenge.catalog.read", CourseCallOrganization.fixed(ORG));

  @Test
  void listsEveryChallengeAndSendsBearerAndCorrelationHeaders() {
    server.expect(requestTo(URL))
        .andExpect(method(HttpMethod.GET))
        .andExpect(header("Authorization", "Bearer svc-token"))
        .andExpect(header("X-Request-Id", "req-1"))
        .andExpect(header("traceparent", "tp-1"))
        .andRespond(withSuccess("""
            [{"id":"00000000-0000-4000-8000-000000000301","title":"A","status":"PUBLISHED","extra":1},
             {"id":"00000000-0000-4000-8000-000000000304","title":"B","status":"DRAFT"}]
            """, MediaType.APPLICATION_JSON));

    var result = client.challengesOf(COHORT, CALLER);

    assertThat(result).extracting(ChallengeSummary::title).containsExactly("A", "B");
    assertThat(result).extracting(ChallengeSummary::status).containsExactly("PUBLISHED", "DRAFT");
    server.verify();
  }

  @Test
  void generatesARequestIdAndOmitsTraceparentWhenTheCallerHasNone() {
    server.expect(requestTo(URL))
        .andExpect(header("X-Request-Id", org.hamcrest.Matchers.not(org.hamcrest.Matchers.emptyOrNullString())))
        .andRespond(withSuccess("[]", MediaType.APPLICATION_JSON));

    assertThat(client.challengesOf(COHORT, new CallerIdentity("gateway", UUID.randomUUID(), null, " "))).isEmpty();
    server.verify();
  }

  @Test
  void aMissingCallerStillGeneratesCorrelation() {
    server.expect(requestTo(URL)).andRespond(withSuccess("[]", MediaType.APPLICATION_JSON));

    assertThat(client.challengesOf(COHORT, null)).isEmpty();
  }

  @Test
  void anEmptyBodyIsAnEmptyList() {
    server.expect(requestTo(URL)).andRespond(withSuccess());

    assertThat(client.challengesOf(COHORT, CALLER)).isEmpty();
  }

  @Test
  void aServerErrorIs503WithoutLeakingTheUpstreamBody() {
    server.expect(requestTo(URL)).andRespond(withServerError().body("stacktrace secreto"));

    assertThatThrownBy(() -> client.challengesOf(COHORT, CALLER))
        .isInstanceOfSatisfying(CodedException.class, ex -> {
          assertThat(LlmErrorCode.statusOf(ex)).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
          assertThat(ex.getMessage()).isEqualTo("Desafíos no está disponible").doesNotContain("secreto");
          assertThat(ex.code()).isEqualTo("SERVICE_UNAVAILABLE");
          assertThat(ex.params()).containsEntry("dependency", "challenges");
        });
  }

  @Test
  void anUpstream403Is503BecauseTheLlmServiceCredentialIsAnOperationalFailure() {
    server.expect(requestTo(URL)).andRespond(withStatus(HttpStatus.FORBIDDEN));

    assertThatThrownBy(() -> client.challengesOf(COHORT, CALLER))
        .isInstanceOfSatisfying(CodedException.class,
            ex -> assertThat(LlmErrorCode.statusOf(ex)).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
  }

  @Test
  void theTokenIsBoundToTheOrganizationThatOwnsTheCohort() {
    server.expect(requestTo(URL)).andRespond(withSuccess("[]", MediaType.APPLICATION_JSON));

    client.challengesOf(COHORT, CALLER);

    assertThat(requested).containsExactly("challenge-service|[challenge.catalog.read]|" + ORG);
  }

  @Test
  void aCohortWithoutAKnownOwnerNeverCallsTheChallengesService() {
    var unowned = new GatewayChallengeListClient(builder, "http://gateway",
        new OrganizationServiceToken((audience, scopes, onBehalfOf, organizationId) -> "never"), "challenge.catalog.read",
        CourseCallOrganization.NONE);

    assertThatThrownBy(() -> unowned.challengesOf(COHORT, CALLER)).isInstanceOf(CodedException.class);
    server.verify();
  }
}
