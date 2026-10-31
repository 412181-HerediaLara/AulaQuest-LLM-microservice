package ar.edu.utn.frc.tup.piv.llm.adapter.out.http;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseOwnershipPort.Ownership;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class GatewayCourseOwnershipClientTest {

  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID ORGANIZATION = UUID.randomUUID();

  private MockRestServiceServer server;
  private GatewayCourseOwnershipClient client;

  @BeforeEach
  void setUp() {
    RestClient.Builder builder = RestClient.builder();
    server = MockRestServiceServer.bindTo(builder).build();
    OrganizationServiceToken token = new OrganizationServiceToken((audience, scopes, onBehalfOf, organizationId) -> "service-token");
    client = new GatewayCourseOwnershipClient(builder, "http://gateway", token);
  }

  @Test
  void aCohortOfTheOrganizationIsOwned() {
    server.expect(request -> {
      assertThat(request.getURI().getPath())
          .isEqualTo("/api/course/course-cohorts/" + COURSE);
      assertThat(request.getURI().getQuery()).isEqualTo("organization_id=" + ORGANIZATION);
      assertThat(request.getHeaders().getFirst("Authorization")).isEqualTo("Bearer service-token");
    }).andRespond(withStatus(HttpStatus.OK).contentType(MediaType.APPLICATION_JSON).body("{}"));

    assertThat(client.verify(COURSE, ORGANIZATION)).isEqualTo(Ownership.OWNED);
    server.verify();
  }

  @Test
  void theUniformNotFoundMeansTheOrganizationDoesNotOwnTheCohort() {
    server.expect(request -> { })
        .andRespond(withStatus(HttpStatus.NOT_FOUND));

    assertThat(client.verify(COURSE, ORGANIZATION)).isEqualTo(Ownership.NOT_OWNED);
    server.verify();
  }

  @Test
  void aCoursesFailureIsReportedAsUnavailable() {
    server.expect(request -> { })
        .andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));

    assertThat(client.verify(COURSE, ORGANIZATION)).isEqualTo(Ownership.UNAVAILABLE);
    server.verify();
  }

  @Test
  void aMissingIdentifierIsNeverTreatedAsOwned() {
    assertThat(client.verify(null, ORGANIZATION)).isEqualTo(Ownership.NOT_OWNED);
    assertThat(client.verify(COURSE, null)).isEqualTo(Ownership.NOT_OWNED);
  }

  private static org.springframework.test.web.client.response.DefaultResponseCreator withStatus(
      HttpStatus status) {
    return org.springframework.test.web.client.response.MockRestResponseCreators.withStatus(status);
  }
}
