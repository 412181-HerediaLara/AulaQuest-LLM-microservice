package ar.edu.utn.frc.tup.piv.llm.it;

import static org.mockito.ArgumentMatchers.any;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.p4.authz.AuthzProperties;
import ar.edu.utn.frc.tup.p4.authz.PermissionCache;
import ar.edu.utn.frc.tup.p4.authz.PermissionSnapshot;
import ar.edu.utn.frc.tup.piv.llm.support.GatewayHeaders;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import java.util.Set;
import java.util.UUID;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Lectura de guías con el filtro de seguridad real: cada audiencia ve solo su manual activo. */
class HelpFeatureReadIT extends AbstractIntegrationIT {

  private static final String INDEX = "/api/llm/v1/help/features";

  @Autowired AuthzProperties properties;
  @Autowired PermissionCache cache;

  private final UUID organization = TestOrganization.ID;
  private final UUID user = UUID.randomUUID();

  @BeforeEach
  void clean() {
    jdbc.update("delete from llm.help_manuals");
  }

  @AfterEach
  void restore() {
    jdbc.update("delete from llm.help_manuals");
    properties.setMode(AuthzProperties.Mode.OFF);
    cache.invalidateAll();
  }

  private MockHttpServletRequestBuilder as(String role, String path) {
    return GatewayHeaders.humanAs(user, role).apply(get(path)).header("X-Organization-Id", organization);
  }

  private UUID manual(String audience, int version, String status, String marker) {
    UUID id = UUID.randomUUID();
    jdbc.update("insert into llm.help_manuals (id, scope, organization_id, audience, version, status, file_name,"
        + " file_size_bytes, page_count, chunk_count, pdf_bytes, uploaded_by, activated_at)"
        + " values (?, 'PLATFORM', null, ?, ?, ?, 'm.pdf', 1, 1, 4, ?, ?, case when ? = 'ACTIVE' then now() end)",
        id, audience, version, status, new byte[] {1}, TEACHER, status);
    chunk(id, 0, "12.1", "Resumen " + marker, "LOGICA",
        "Propósito y Concepto: Muestra el estado " + marker + ". Más detalle.\nCondiciones Previas: Rol (ver 12.2).");
    chunk(id, 1, "12.1", "Resumen " + marker, "UBICACION", "Ruta de Navegación Exacta: Menú lateral › «Resumen».");
    chunk(id, 2, "12.1", "Resumen " + marker, "PROCEDIMIENTO", "1. Entrá a «Resumen».\n2. Mirá los indicadores.");
    chunk(id, 3, "12.2", "Umbrales " + marker, "LOGICA", "Propósito y Concepto: Fija umbrales.");
    return id;
  }

  private void chunk(UUID manual, int index, String feature, String title, String type, String content) {
    jdbc.update("insert into llm.help_manual_chunks (id, manual_id, page_number, chunk_index, content, group_number,"
        + " group_title, feature_number, feature_title, block_type) values (?, ?, 1, ?, ?, 12, 'Monitoreo', ?, ?, ?)",
        UUID.randomUUID(), manual, index, content, feature, title, type);
  }

  @Test
  void theIndexListsTheGroupsOfTheActiveManualOfTheCallersAudience() throws Exception {
    manual("STUDENT", 1, "ACTIVE", "alumno");
    manual("PROFESSOR", 1, "ACTIVE", "docente");

    mvc.perform(as("STUDENT", INDEX))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.manual.audience").value("STUDENT"))
        .andExpect(jsonPath("$.manual.version").value(1))
        .andExpect(jsonPath("$.manual.activated_at").isNotEmpty())
        .andExpect(jsonPath("$.manual.id").doesNotExist())
        .andExpect(jsonPath("$.groups[0].number").value(12))
        .andExpect(jsonPath("$.groups[0].features[0].number").value("12.1"))
        .andExpect(jsonPath("$.groups[0].features[0].title").value("Resumen alumno"))
        .andExpect(jsonPath("$.groups[0].features[0].purpose").value("Muestra el estado alumno. Más detalle."))
        .andExpect(jsonPath("$.groups[0].features[1].title").value("Umbrales alumno"));
    mvc.perform(as("PROFESSOR", INDEX))
        .andExpect(jsonPath("$.groups[0].features[0].title").value("Resumen docente"));
  }

  @Test
  void theDetailSplitsBlocksIntoItemsAndOnlyOffersExistingReferences() throws Exception {
    manual("STUDENT", 1, "ACTIVE", "alumno");

    mvc.perform(as("STUDENT", INDEX + "/12.1"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.number").value("12.1"))
        .andExpect(jsonPath("$.purpose").value("Muestra el estado alumno. Más detalle."))
        .andExpect(jsonPath("$.group.title").value("Monitoreo"))
        .andExpect(jsonPath("$.location[0]").value("Menú lateral"))
        .andExpect(jsonPath("$.location[1]").value("«Resumen»"))
        .andExpect(jsonPath("$.blocks[0].type").value("LOGICA"))
        .andExpect(jsonPath("$.blocks[0].label").value("Cómo funciona"))
        .andExpect(jsonPath("$.blocks[0].items[0].label").value("Condiciones Previas"))
        .andExpect(jsonPath("$.blocks[0].items[0].children").isEmpty())
        .andExpect(jsonPath("$.blocks[2].items[0].label").value(Matchers.nullValue()))
        .andExpect(jsonPath("$.blocks[2].items[0].text").value("Entrá a «Resumen»."))
        .andExpect(jsonPath("$.references[0].number").value("12.2"))
        .andExpect(jsonPath("$.references[0].title").value("Umbrales alumno"));
  }

  @Test
  void onlyTheActiveManualIsReadWhateverTheOtherStates() throws Exception {
    manual("STUDENT", 1, "RETIRED", "retirado");
    manual("STUDENT", 2, "INDEXING", "indexando");
    manual("STUDENT", 3, "FAILED", "fallido");

    mvc.perform(as("STUDENT", INDEX))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.manual").value(Matchers.nullValue()))
        .andExpect(jsonPath("$.groups").isEmpty());
    mvc.perform(as("STUDENT", INDEX + "/12.1")).andExpect(status().isNotFound());
  }

  @Test
  void activatingANewVersionChangesTheIndex() throws Exception {
    UUID old = manual("STUDENT", 1, "ACTIVE", "viejo");
    mvc.perform(as("STUDENT", INDEX)).andExpect(jsonPath("$.groups[0].features[0].title").value("Resumen viejo"));

    jdbc.update("update llm.help_manuals set status = 'RETIRED' where id = ?", old);
    manual("STUDENT", 2, "ACTIVE", "nuevo");

    mvc.perform(as("STUDENT", INDEX))
        .andExpect(jsonPath("$.manual.version").value(2))
        .andExpect(jsonPath("$.groups[0].features[0].title").value("Resumen nuevo"));
  }

  @Test
  void aNumberThatDoesNotExistIs404AndABadFormatIs400() throws Exception {
    manual("STUDENT", 1, "ACTIVE", "alumno");

    mvc.perform(as("STUDENT", INDEX + "/99.9"))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.detail").value("Guía de ayuda no encontrada: 99.9"));
    mvc.perform(as("STUDENT", INDEX + "/abc")).andExpect(status().isBadRequest());
    mvc.perform(as("STUDENT", INDEX + "/12")).andExpect(status().isBadRequest());
  }

  @Test
  void anotherAudienceNeverReadsAGuideOfTheStudentManual() throws Exception {
    manual("STUDENT", 1, "ACTIVE", "alumno");

    mvc.perform(as("PROFESSOR", INDEX + "/12.1")).andExpect(status().isNotFound());
  }

  @Test
  void withoutIdentityIs401() throws Exception {
    mvc.perform(get(INDEX)).andExpect(status().isUnauthorized());
    mvc.perform(get(INDEX + "/12.1")).andExpect(status().isUnauthorized());
  }

  @Test
  void aUserWithoutAnyHelpPermissionGets403() throws Exception {
    properties.setMode(AuthzProperties.Mode.ON);
    org.mockito.Mockito.doAnswer(call -> new PermissionSnapshot(call.getArgument(0, UUID.class), organization, 1,
        Set.of("llm.agent.read"))).when(permissions).load(any());
    cache.invalidateAll();

    mvc.perform(as("STUDENT", INDEX)).andExpect(status().isForbidden());
    mvc.perform(as("STUDENT", INDEX + "/12.1")).andExpect(status().isForbidden());
  }
}
