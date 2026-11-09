package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.p4.authz.AuthzProperties;
import ar.edu.utn.frc.tup.p4.authz.PermissionCache;
import ar.edu.utn.frc.tup.p4.authz.PermissionSnapshot;
import ar.edu.utn.frc.tup.piv.llm.support.GatewayHeaders;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.annotation.DirtiesContext;

/** Vista previa del PDF de un manual y listado, por el filtro de seguridad real. */
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class HelpManualPreviewIT extends AbstractIntegrationIT {
  private static final byte[] PDF = "%PDF-1.4 vista previa".getBytes(StandardCharsets.UTF_8);

  @Autowired AuthzProperties properties;
  @Autowired PermissionCache cache;

  private final UUID manualId = UUID.randomUUID();
  private final AtomicBoolean allowed = new AtomicBoolean(true);

  @BeforeEach
  void fixture() {
    jdbc.update("""
        insert into llm.help_manuals(id, scope, organization_id, audience, version, status,
          file_name, file_size_bytes, pdf_bytes, uploaded_by)
        values (?, 'PLATFORM', null, 'STUDENT', 1, 'RETIRED', 'alumnos ñ.pdf', ?, ?, ?)
        """, manualId, PDF.length, PDF, TEACHER);
    org.mockito.Mockito.doAnswer(call -> new PermissionSnapshot(call.getArgument(0, UUID.class), null, 1,
        allowed.get() ? Set.of("llm.help-manual.read") : Set.of())).when(permissions).load(any());
    cache.invalidateAll();
    properties.setMode(AuthzProperties.Mode.OFF);
  }

  @AfterEach
  void restore() {
    properties.setMode(AuthzProperties.Mode.OFF);
    cache.invalidateAll();
    jdbc.update("delete from llm.help_manuals where id = ?", manualId);
  }

  @Test
  void permittedUserGetsInlinePdf() throws Exception {
    mvc.perform(GatewayHeaders.humanAs(TEACHER, "PLATFORM_SUPER_ADMIN")
            .apply(get("/api/llm/v1/help/manuals/" + manualId + "/file")))
        .andExpect(status().isOk())
        .andExpect(header().string("Content-Type", "application/pdf"))
        .andExpect(header().string("X-Content-Type-Options", "nosniff"))
        .andExpect(header().string("Content-Disposition",
            org.hamcrest.Matchers.startsWith("inline")))
        .andExpect(content().bytes(PDF));
  }

  @Test
  void roleWithoutLegacyAccessGets403() throws Exception {
    mvc.perform(GatewayHeaders.humanAs(TEACHER, "STUDENT")
            .apply(get("/api/llm/v1/help/manuals/" + manualId + "/file")))
        .andExpect(status().isForbidden());
  }

  @Test
  void onModeHonoursThePermissionWhenTheCallerHasAnOrganization() throws Exception {
    properties.setMode(AuthzProperties.Mode.ON);
    UUID organization = UUID.randomUUID();
    org.mockito.Mockito.doAnswer(call -> new PermissionSnapshot(call.getArgument(0, UUID.class), organization, 1,
        allowed.get() ? Set.of("llm.help-manual.read") : Set.of())).when(permissions).load(any());
    cache.invalidateAll();
    var request = GatewayHeaders.humanAs(TEACHER, "STUDENT")
        .apply(get("/api/llm/v1/help/manuals/" + manualId + "/file"))
        .header("X-Organization-Id", organization);
    mvc.perform(request).andExpect(status().isOk());
    allowed.set(false);
    cache.invalidateAll();
    mvc.perform(request).andExpect(status().isForbidden());
  }

  /** Limitación conocida de authz-starter 0.2.0: sin organización la identidad no es válida. */
  @Test
  void onModeDeniesAnAccountWithoutOrganizationEvenWithThePermission() throws Exception {
    properties.setMode(AuthzProperties.Mode.ON);
    cache.invalidateAll();
    mvc.perform(GatewayHeaders.humanAs(TEACHER, "PLATFORM_SUPER_ADMIN")
            .apply(get("/api/llm/v1/help/manuals/" + manualId + "/file")))
        .andExpect(status().isForbidden());
  }

  @Test
  void serviceTokenCannotPreview() throws Exception {
    mvc.perform(GatewayHeaders.serviceAs("backoffice-service", "llm.help-manual.read")
            .apply(get("/api/llm/v1/help/manuals/" + manualId + "/file")))
        .andExpect(status().isForbidden());
  }

  @Test
  void unknownManualGets404() throws Exception {
    mvc.perform(GatewayHeaders.humanAs(TEACHER, "PLATFORM_SUPER_ADMIN")
            .apply(get("/api/llm/v1/help/manuals/" + UUID.randomUUID() + "/file")))
        .andExpect(status().isNotFound());
  }

  @Test
  void listingOmitsPdfBytesButKeepsMetadata() throws Exception {
    mvc.perform(GatewayHeaders.humanAs(TEACHER, "PLATFORM_SUPER_ADMIN")
            .apply(get("/api/llm/v1/help/manuals").param("status", "RETIRED")))
        .andExpect(status().isOk())
        .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
            .jsonPath("$[?(@.id == '" + manualId + "')].file_name").value("alumnos ñ.pdf"));
    assertThat(jdbc.queryForObject(
        "select length(pdf_bytes) from llm.help_manuals where id = ?", Integer.class, manualId))
        .isEqualTo(PDF.length);
  }
}
