package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.support.GatewayHeaders;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import java.util.UUID;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Rutas de pantalla de las guías contra Postgres real: persistencia, recargas de manual y permisos. */
class HelpFeatureRouteIT extends AbstractIntegrationIT {

  private static final String ROUTES = "/api/llm/v1/help/routes";
  private static final String FEATURES = "/api/llm/v1/help/features";
  private static final String ALERTS = "{\"items\":[{\"feature_number\":\"12.1\",\"route\":\"/admin/alerts\"}]}";

  private final UUID organization = TestOrganization.ID;
  private final UUID student = UUID.randomUUID();

  @BeforeEach
  void clean() {
    jdbc.update("delete from llm.help_feature_routes");
    jdbc.update("delete from llm.help_manuals");
  }

  @AfterEach
  void restore() {
    clean();
  }

  private MockHttpServletRequestBuilder platform(MockHttpServletRequestBuilder builder) {
    return GatewayHeaders.humanAs(TEACHER, "PLATFORM_SUPER_ADMIN").apply(builder).param("manual_version", "1");
  }

  private MockHttpServletRequestBuilder putRoutes(String audience, String body) {
    return platform(put(ROUTES + "/" + audience)).contentType(MediaType.APPLICATION_JSON).content(body);
  }

  private MockHttpServletRequestBuilder detail() {
    return GatewayHeaders.humanAs(student, "STUDENT").apply(get(FEATURES + "/12.1"))
        .header("X-Organization-Id", organization);
  }

  private UUID manual(int version, String title) {
    UUID id = UUID.randomUUID();
    jdbc.update("insert into llm.help_manuals (id, scope, organization_id, audience, version, status, file_name,"
        + " file_size_bytes, page_count, chunk_count, pdf_bytes, uploaded_by, activated_at)"
        + " values (?, 'PLATFORM', null, 'STUDENT', ?, 'ACTIVE', 'm.pdf', 1, 1, 2, ?, ?, now())",
        id, version, new byte[] {1}, TEACHER);
    chunk(id, 0, "LOGICA", "Propósito y Concepto: Muestra las alertas.", title);
    chunk(id, 1, "PROCEDIMIENTO", "1. Entrá a «Alertas».", title);
    return id;
  }

  private void chunk(UUID manual, int index, String type, String content, String title) {
    jdbc.update("insert into llm.help_manual_chunks (id, manual_id, page_number, chunk_index, content, group_number,"
        + " group_title, feature_number, feature_title, block_type) values (?, ?, 1, ?, ?, 12, 'Monitoreo', '12.1', ?, ?)",
        UUID.randomUUID(), manual, index, content, title, type);
  }

  @Test
  void aSavedRouteComesBackInTheGuideDetailAndIsNullWithout() throws Exception {
    manual(1, "Revisar las alertas");
    mvc.perform(detail()).andExpect(status().isOk()).andExpect(jsonPath("$.route").value(Matchers.nullValue()));

    mvc.perform(putRoutes("STUDENT", ALERTS))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.manual_version").value(1))
        .andExpect(jsonPath("$.items[0].route").value("/admin/alerts"));

    mvc.perform(detail()).andExpect(jsonPath("$.route").value("/admin/alerts"));
    assertThat(jdbc.queryForObject("select updated_by from llm.help_feature_routes", UUID.class)).isEqualTo(TEACHER);
  }

  @Test
  void theRouteSurvivesALoadOfANewManualAndFollowsTheTitleNotTheNumber() throws Exception {
    UUID old = manual(1, "Revisar las alertas");
    mvc.perform(putRoutes("STUDENT", ALERTS)).andExpect(status().isOk());

    // Recarga: el manual anterior se borra con sus fragmentos y entra otro, con la guía renumerada.
    jdbc.update("delete from llm.help_manuals where id = ?", old);
    UUID next = manual(2, "Revisar las alertas");
    jdbc.update("update llm.help_manual_chunks set feature_number = '12.9' where manual_id = ?", next);

    assertThat(jdbc.queryForObject("select count(*) from llm.help_feature_routes", Integer.class)).isEqualTo(1);
    mvc.perform(GatewayHeaders.humanAs(student, "STUDENT").apply(get(FEATURES + "/12.9"))
            .header("X-Organization-Id", organization))
        .andExpect(jsonPath("$.route").value("/admin/alerts"));
  }

  @Test
  void aRenamedGuideLosesTheRouteAndTheOldOneIsReportedAsOrphan() throws Exception {
    UUID old = manual(1, "Revisar las alertas");
    mvc.perform(putRoutes("STUDENT", ALERTS)).andExpect(status().isOk());
    jdbc.update("delete from llm.help_manuals where id = ?", old);
    manual(2, "Consultar las alertas");

    mvc.perform(detail()).andExpect(jsonPath("$.route").value(Matchers.nullValue()));
    mvc.perform(platform(get(ROUTES)).param("audience", "STUDENT"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items[0].route").value(Matchers.nullValue()))
        .andExpect(jsonPath("$.orphans[0].feature_title").value("Revisar las alertas"))
        .andExpect(jsonPath("$.orphans[0].route").value("/admin/alerts"));
  }

  @Test
  void anInvalidRouteOrUnknownGuideIs422AndSavesNothing() throws Exception {
    manual(1, "Revisar las alertas");

    for (String bad : new String[] {"http://evil.example", "//evil.example", "/a/../b", "javascript:alert(1)"}) {
      mvc.perform(putRoutes("STUDENT", "{\"items\":[{\"feature_number\":\"12.1\",\"route\":\"" + bad + "\"}]}"))
          .andExpect(status().isUnprocessableEntity());
    }
    mvc.perform(putRoutes("STUDENT", "{\"items\":[{\"feature_number\":\"12.1\",\"route\":\"/ok\"},"
            + "{\"feature_number\":\"99.9\",\"route\":\"/x\"}]}"))
        .andExpect(status().isUnprocessableEntity());

    assertThat(jdbc.queryForObject("select count(*) from llm.help_feature_routes", Integer.class)).isZero();
  }

  @Test
  void theListingIsPagedByTheServerAndRejectsBadPageParameters() throws Exception {
    manual(1, "Revisar las alertas");
    jdbc.update("insert into llm.help_feature_routes (audience, title_key, feature_title, feature_number, route,"
        + " updated_by) values ('STUDENT', 'vieja', 'Vieja', '9.9', '/vieja', ?)", TEACHER);

    mvc.perform(platform(get(ROUTES)).param("audience", "STUDENT").param("page", "0").param("size", "1"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items.length()").value(1))
        .andExpect(jsonPath("$.items_page.total_items").value(1))
        .andExpect(jsonPath("$.items_page.total_pages").value(1))
        .andExpect(jsonPath("$.orphans_page").doesNotExist());
    mvc.perform(platform(get(ROUTES)).param("audience", "STUDENT").param("orphans_page", "5"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.orphans.length()").value(0))
        .andExpect(jsonPath("$.orphans_page.total_items").value(1))
        .andExpect(jsonPath("$.orphans_page.size").value(50));
    mvc.perform(platform(get(ROUTES)).param("audience", "STUDENT").param("size", "0"))
        .andExpect(status().isBadRequest());
    mvc.perform(platform(get(ROUTES)).param("audience", "STUDENT").param("page", "-1"))
        .andExpect(status().isBadRequest());
    mvc.perform(platform(get(ROUTES)).param("audience", "STUDENT").param("size", "abc"))
        .andExpect(status().isBadRequest());
  }

  @Test
  void deletingAnOrphanByTitleWorksOnceAndTheSecondTimeIsNotFound() throws Exception {
    manual(1, "Revisar las alertas");
    jdbc.update("insert into llm.help_feature_routes (audience, title_key, feature_title, feature_number, route,"
        + " updated_by) values ('STUDENT', 'vieja', 'Vieja', '9.9', '/vieja', ?)", TEACHER);

    mvc.perform(platform(delete(ROUTES + "/STUDENT")).param("title", "Vieja")).andExpect(status().isNoContent());
    mvc.perform(platform(delete(ROUTES + "/STUDENT")).param("title", "Vieja")).andExpect(status().isNotFound());
    assertThat(jdbc.queryForObject("select count(*) from llm.help_feature_routes", Integer.class)).isZero();
  }

  @Test
  void anEmptyRouteAndDeleteRemoveIt() throws Exception {
    manual(1, "Revisar las alertas");
    mvc.perform(putRoutes("STUDENT", ALERTS)).andExpect(status().isOk());
    mvc.perform(putRoutes("STUDENT", "{\"items\":[{\"feature_number\":\"12.1\",\"route\":null}]}"))
        .andExpect(status().isOk());
    assertThat(jdbc.queryForObject("select count(*) from llm.help_feature_routes", Integer.class)).isZero();

    mvc.perform(putRoutes("STUDENT", ALERTS)).andExpect(status().isOk());
    mvc.perform(platform(delete(ROUTES + "/STUDENT/12.1"))).andExpect(status().isNoContent());
    assertThat(jdbc.queryForObject("select count(*) from llm.help_feature_routes", Integer.class)).isZero();
  }

  @Test
  void badAudienceIs400AndWithoutAnActiveManualIs404() throws Exception {
    mvc.perform(platform(get(ROUTES)).param("audience", "NOPE")).andExpect(status().isBadRequest());
    mvc.perform(platform(get(ROUTES)).param("audience", "STUDENT")).andExpect(status().isNotFound());
    mvc.perform(putRoutes("STUDENT", ALERTS)).andExpect(status().isNotFound());
  }

  @Test
  void onlyThePlatformCanReadOrWriteRoutes() throws Exception {
    manual(1, "Revisar las alertas");

    mvc.perform(GatewayHeaders.humanAs(student, "STUDENT").apply(get(ROUTES)).param("audience", "STUDENT"))
        .andExpect(status().isForbidden());
    mvc.perform(GatewayHeaders.humanAs(student, "STUDENT").apply(put(ROUTES + "/STUDENT")).param("manual_version", "1")
            .contentType(MediaType.APPLICATION_JSON).content(ALERTS))
        .andExpect(status().isForbidden());
    mvc.perform(GatewayHeaders.humanAs(student, "STUDENT").apply(delete(ROUTES + "/STUDENT/12.1"))
            .param("manual_version", "1"))
        .andExpect(status().isForbidden());
    assertThat(jdbc.queryForObject("select count(*) from llm.help_feature_routes", Integer.class)).isZero();
  }

  @Test
  void theDatabaseItselfRejectsNonAppRoutesAndDuplicateGuides() {
    String insert = "insert into llm.help_feature_routes (audience, title_key, feature_title, feature_number, route,"
        + " updated_by) values ('STUDENT', ?, 'T', '1.1', ?, ?)";

    assertThatThrownBy(() -> jdbc.update(insert, "a", "http://evil.example", TEACHER))
        .isInstanceOf(DataIntegrityViolationException.class);
    assertThatThrownBy(() -> jdbc.update(insert, "a", "/a//b", TEACHER))
        .isInstanceOf(DataIntegrityViolationException.class);
    assertThatThrownBy(() -> jdbc.update(insert, "a", "/a/../b", TEACHER))
        .isInstanceOf(DataIntegrityViolationException.class);
    jdbc.update(insert, "a", "/ok", TEACHER);
    assertThatThrownBy(() -> jdbc.update(insert, "a", "/otra", TEACHER))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  void thePlatformNeedsNoOrganizationToManageRoutes() throws Exception {
    manual(1, "Revisar las alertas");

    mvc.perform(putRoutes("STUDENT", ALERTS)).andExpect(status().isOk());
  }
}
