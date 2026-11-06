package ar.edu.utn.frc.tup.piv.llm.adapter.out.http;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.PublicSections;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class GatewayCourseSectionsClientTest {
  private static final UUID COHORT = UUID.fromString("00000000-0000-4000-8000-000000000201");
  private static final UUID ROOT = UUID.fromString("00000000-0000-4000-8000-000000000301");
  private static final UUID CHILD = UUID.fromString("00000000-0000-4000-8000-000000000302");
  private static final String BASE = "http://gateway/api/course/course-cohorts/" + COHORT;

  private final RestClient.Builder builder = RestClient.builder();
  private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
  private static final UUID ORG = UUID.fromString("a0000000-0000-4000-8000-000000000001");
  private static final UUID OTHER_ORG = UUID.fromString("b0000000-0000-4000-8000-000000000002");
  /** Records the audience, scopes and organization each token was requested for. */
  private final List<String> requested = new java.util.ArrayList<>();
  private final GatewayCourseSectionsClient client = new GatewayCourseSectionsClient(
      builder, "http://gateway",
      new OrganizationServiceToken((audience, scopes, onBehalfOf, organizationId) -> {
        requested.add(audience + "|" + scopes + "|" + organizationId);
        return "svc-token";
      }),
      CourseCallOrganization.fixed(ORG));

  @Test
  void readsEveryPageOfSectionsAndTheirRestrictions() {
    server.expect(requestTo(BASE + "/sections?page=0&size=50&organization_id=" + ORG))
        .andExpect(header("Authorization", "Bearer svc-token"))
        .andRespond(withSuccess("{\"content\":[{\"id\":\"" + ROOT + "\",\"is_visible\":true,\"is_active\":true,\"order_index\":1}],"
            + "\"total_pages\":2}", MediaType.APPLICATION_JSON));
    server.expect(requestTo(BASE + "/sections?page=1&size=50&organization_id=" + ORG))
        .andRespond(withSuccess("{\"content\":[{\"id\":\"" + CHILD + "\",\"parent_section_id\":\"" + ROOT + "\","
            + "\"is_visible\":false,\"order_index\":2}],\"total_pages\":2}", MediaType.APPLICATION_JSON));
    server.expect(requestTo(BASE + "/restrictions?organization_id=" + ORG))
        .andRespond(withSuccess("{\"course_cohort_id\":\"" + COHORT + "\",\"sections\":[{\"course_section_id\":\""
            + ROOT + "\",\"restriction\":{\"operator\":\"ALL\",\"on_unmet\":\"HIDDEN\",\"conditions\":"
            + "[{\"type\":\"DATE\",\"from\":\"2026-10-01T00:00:00Z\"}]}},{\"course_section_id\":null}],"
            + "\"activities\":[]}", MediaType.APPLICATION_JSON));

    var structure = client.structure(COHORT);

    assertThat(structure.sections()).containsExactly(
        new PublicSections.Section(ROOT, null, true, true, 1), new PublicSections.Section(CHILD, ROOT, false, true, 2));
    assertThat(structure.restrictions().get(ROOT).conditions())
        .containsExactly(new PublicSections.Condition("DATE", Instant.parse("2026-10-01T00:00:00Z"), null));
    server.verify();
  }

  @Test
  void readsSectionsAloneWithoutRestrictions() {
    server.expect(requestTo(BASE + "/sections?page=0&size=50&organization_id=" + ORG))
        .andExpect(header("Authorization", "Bearer svc-token"))
        .andRespond(withSuccess("{\"content\":[{\"id\":\"" + ROOT + "\",\"is_visible\":true,\"is_active\":true,\"order_index\":1}],"
            + "\"total_pages\":1}", MediaType.APPLICATION_JSON));

    var sections = client.sections(COHORT);

    assertThat(sections).containsExactly(
        new PublicSections.Section(ROOT, null, true, true, 1));
    server.verify();
  }

  @Test
  void anEmptySectionsAnswerMeansNoSections() {
    server.expect(requestTo(BASE + "/sections?page=0&size=50&organization_id=" + ORG))
        .andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));
    server.expect(requestTo(BASE + "/restrictions?organization_id=" + ORG))
        .andRespond(withSuccess("{\"sections\":[]}", MediaType.APPLICATION_JSON));

    var structure = client.structure(COHORT);

    assertThat(structure.sections()).isEmpty();
    assertThat(structure.restrictions()).isEmpty();
  }

  @Test
  void restrictionsWithoutSectionsFailClosed() {
    server.expect(requestTo(BASE + "/sections?page=0&size=50&organization_id=" + ORG))
        .andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));
    server.expect(requestTo(BASE + "/restrictions?organization_id=" + ORG)).andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));

    assertThatThrownBy(() -> client.structure(COHORT)).isInstanceOf(CodedException.class);
  }

  @Test
  void aPageWithoutTotalPagesIsStillRead() {
    server.expect(requestTo(BASE + "/sections?page=0&size=50&organization_id=" + ORG))
        .andRespond(withSuccess("{\"content\":[{\"id\":\"" + ROOT + "\",\"is_visible\":true,\"is_active\":true}]}",
            MediaType.APPLICATION_JSON));
    server.expect(requestTo(BASE + "/restrictions?organization_id=" + ORG))
        .andRespond(withSuccess("{\"sections\":[]}", MediaType.APPLICATION_JSON));

    assertThat(client.structure(COHORT).sections())
        .containsExactly(new PublicSections.Section(ROOT, null, true, true, null));
  }

  @Test
  void mapsEveryMaterialOfTheSectionsToItsSection() {
    server.expect(requestTo(BASE + "/activities?sectionIds=" + ROOT + "," + CHILD + "&organization_id=" + ORG))
        .andRespond(withSuccess("[{\"id\":\"00000000-0000-4000-8000-000000000401\",\"course_section_id\":\"" + ROOT
            + "\"},{\"id\":\"00000000-0000-4000-8000-000000000402\"}]", MediaType.APPLICATION_JSON));

    var bySection = client.materialSections(COHORT, List.of(ROOT, CHILD));

    assertThat(bySection).containsExactly(java.util.Map.entry("00000000-0000-4000-8000-000000000401", ROOT));
  }

  @Test
  void aCoursesFailureIsReportedAsUnavailable() {
    server.expect(requestTo(BASE + "/sections?page=0&size=50&organization_id=" + ORG)).andRespond(withServerError());
    assertThatThrownBy(() -> client.structure(COHORT)).isInstanceOf(CodedException.class);

    server.reset();
    server.expect(requestTo(BASE + "/sections?page=0&size=50&organization_id=" + ORG)).andRespond(withServerError());
    assertThatThrownBy(() -> client.sections(COHORT)).isInstanceOf(CodedException.class);

    server.reset();
    server.expect(requestTo(BASE + "/activities?sectionIds=" + ROOT + "&organization_id=" + ORG)).andRespond(withServerError());
    assertThatThrownBy(() -> client.materialSections(COHORT, List.of(ROOT))).isInstanceOf(CodedException.class);
  }

  @Test
  void theTokenIsBoundToTheOrganizationAndNeverSharedWithAnotherOne() {
    RestClient.Builder scopedBuilder = RestClient.builder();
    MockRestServiceServer scopedServer = MockRestServiceServer.bindTo(scopedBuilder).build();
    List<String> scopedRequests = new java.util.ArrayList<>();
    GatewayCourseSectionsClient scoped = new GatewayCourseSectionsClient(
        scopedBuilder, "http://gateway",
        new OrganizationServiceToken((audience, scopes, onBehalfOf, organizationId) -> {
          scopedRequests.add(audience + "|" + scopes + "|" + organizationId);
          return "svc-token-" + organizationId;
        }),
        CourseCallOrganization.fixed(OTHER_ORG));
    scopedServer.expect(requestTo(BASE + "/sections?page=0&size=50&organization_id=" + OTHER_ORG))
        .andExpect(header("Authorization", "Bearer svc-token-" + OTHER_ORG))
        .andRespond(withSuccess("{\"content\":[],\"total_pages\":0}", MediaType.APPLICATION_JSON));
    scopedServer.expect(requestTo(BASE + "/restrictions?organization_id=" + OTHER_ORG))
        .andRespond(withSuccess("{\"sections\":[]}", MediaType.APPLICATION_JSON));
    scopedServer.expect(requestTo(BASE + "/activities?sectionIds=" + ROOT + "&organization_id=" + OTHER_ORG))
        .andRespond(withSuccess("[]", MediaType.APPLICATION_JSON));

    scoped.structure(COHORT);
    scoped.materialSections(COHORT, List.of(ROOT));

    assertThat(scopedRequests).isNotEmpty().allSatisfy(request -> {
      assertThat(request).startsWith("course-service|[course.sections.read, course.restrictions.read, "
          + "course.activities.read]|");
      assertThat(request).endsWith("|" + OTHER_ORG);
    });
    scopedServer.verify();
  }

  @Test
  void aCohortWithoutAKnownOwnerNeverCallsCourses() {
    GatewayCourseSectionsClient unowned = new GatewayCourseSectionsClient(
        RestClient.builder(), "http://gateway",
        new OrganizationServiceToken((audience, scopes, onBehalfOf, organizationId) -> "never"), CourseCallOrganization.NONE);

    assertThatThrownBy(() -> unowned.structure(COHORT)).isInstanceOf(CodedException.class);
  }

  @Test
  void readsTheUnitTitleTheGroupOfAConditionAndHowAnUnmetSectionIsShown() {
    UUID group = UUID.fromString("00000000-0000-4000-8000-000000000401");
    server.expect(requestTo(BASE + "/sections?page=0&size=50&organization_id=" + ORG))
        .andRespond(withSuccess("{\"content\":[{\"id\":\"" + ROOT + "\",\"title\":\"Unidad 1\","
            + "\"is_visible\":true,\"is_active\":true,\"order_index\":1}],\"total_pages\":1}",
            MediaType.APPLICATION_JSON));
    server.expect(requestTo(BASE + "/restrictions?organization_id=" + ORG))
        .andRespond(withSuccess("{\"sections\":[{\"course_section_id\":\"" + ROOT + "\",\"restriction\":"
            + "{\"operator\":\"ANY\",\"on_unmet\":\"LOCKED\",\"conditions\":[{\"type\":\"GROUP\","
            + "\"cohort_group_id\":\"" + group + "\"}]}}]}", MediaType.APPLICATION_JSON));

    var structure = client.structure(COHORT);

    assertThat(structure.sections()).containsExactly(new PublicSections.Section(ROOT, null, true, true, 1, "Unidad 1"));
    var restriction = structure.restrictions().get(ROOT);
    assertThat(restriction.shownLocked()).isTrue();
    assertThat(restriction.conditions()).containsExactly(new PublicSections.Condition("GROUP", null, null, group));
    server.verify();
  }
}
