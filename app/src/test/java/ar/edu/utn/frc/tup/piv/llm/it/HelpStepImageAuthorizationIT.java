package ar.edu.utn.frc.tup.piv.llm.it;

import static org.mockito.ArgumentMatchers.any;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.p4.authz.AuthzProperties;
import ar.edu.utn.frc.tup.p4.authz.PermissionCache;
import ar.edu.utn.frc.tup.p4.authz.PermissionSnapshot;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpStepImagePort;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpBlockType;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpImageContent;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpStepDetail;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpStepImage;
import ar.edu.utn.frc.tup.piv.llm.support.GatewayHeaders;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Contenido de imágenes de paso con el filtro de seguridad real: misma autorización que el chat. */
class HelpStepImageAuthorizationIT extends AbstractIntegrationIT {

  private static final byte[] BYTES = {1, 2, 3, 4};
  private static final String SHA = "0123456789abcdef".repeat(4);

  @Autowired AuthzProperties properties;
  @Autowired PermissionCache cache;
  @Autowired HelpStepImagePort images;

  private final UUID organization = UUID.randomUUID();
  private final UUID user = UUID.randomUUID();
  private int nextVersion = 1;

  private void grant(Set<String> codes) {
    org.mockito.Mockito.doAnswer(call -> new PermissionSnapshot(call.getArgument(0, UUID.class), organization, 1,
        codes)).when(permissions).load(any());
    cache.invalidateAll();
  }

  @BeforeEach
  void on() {
    jdbc.update("delete from llm.help_manuals");
    properties.setMode(AuthzProperties.Mode.ON);
  }

  @AfterEach
  void off() {
    jdbc.update("delete from llm.help_manuals");
    properties.setMode(AuthzProperties.Mode.OFF);
    cache.invalidateAll();
  }

  /** Crea un manual de plataforma con una imagen y devuelve el id de la imagen. */
  private UUID imageOf(String audience, String status) {
    UUID manual = UUID.randomUUID();
    jdbc.update("insert into llm.help_manuals (id, scope, organization_id, audience, version, status, file_name,"
        + " file_size_bytes, page_count, chunk_count, pdf_bytes, uploaded_by, activated_at)"
        + " values (?, 'PLATFORM', null, ?, ?, ?, 'm.md', 1, 1, 0, ?, ?, case when ? = 'ACTIVE' then now() end)",
        manual, audience, nextVersion++, status, new byte[] {1}, UUID.randomUUID(), status);
    UUID imageId = UUID.randomUUID();
    var image = new HelpStepImage(imageId, "alt", List.of(), 10, 10);
    images.saveAll(manual, List.of(new HelpImageContent(imageId, "image/png", SHA, BYTES)),
        List.of(new HelpStepDetail("1.1", HelpBlockType.PROCEDIMIENTO, 1, "paso", image)));
    return imageId;
  }

  private MockHttpServletRequestBuilder fetch(UUID imageId) {
    return GatewayHeaders.humanAs(user, "STUDENT")
        .apply(get("/api/llm/v1/help/step-images/" + imageId + "/content"))
        .header("X-Organization-Id", organization);
  }

  @Test
  void aStudentGetsTheBytesWithEtagAndPrivateCache() throws Exception {
    grant(Set.of("llm.help-student.read"));
    UUID id = imageOf("STUDENT", "ACTIVE");

    mvc.perform(fetch(id))
        .andExpect(status().isOk())
        .andExpect(header().string("Content-Type", "image/png"))
        .andExpect(header().string("ETag", "\"" + SHA + "\""))
        .andExpect(header().string("Cache-Control", "max-age=86400, private"))
        .andExpect(header().string("X-Content-Type-Options", "nosniff"))
        .andExpect(content().bytes(BYTES));
  }

  @Test
  void ifNoneMatchWithTheEtagGets304() throws Exception {
    grant(Set.of("llm.help-student.read"));
    UUID id = imageOf("STUDENT", "ACTIVE");

    mvc.perform(fetch(id).header("If-None-Match", "\"" + SHA + "\""))
        .andExpect(status().isNotModified())
        .andExpect(header().string("ETag", "\"" + SHA + "\""));
  }

  @Test
  void aStudentCannotReadAnImageOfTheProfessorManual() throws Exception {
    grant(Set.of("llm.help-student.read"));
    UUID id = imageOf("PROFESSOR", "ACTIVE");

    mvc.perform(fetch(id)).andExpect(status().isNotFound());
  }

  @Test
  void aUserWithoutAnyHelpPermissionGets403() throws Exception {
    grant(Set.of("llm.agent.read"));
    UUID id = imageOf("STUDENT", "ACTIVE");

    mvc.perform(fetch(id)).andExpect(status().isForbidden());
  }

  @Test
  void anImageOfAManualThatIsNotActiveGets404() throws Exception {
    grant(Set.of("llm.help-student.read"));

    mvc.perform(fetch(imageOf("STUDENT", "INDEXING"))).andExpect(status().isNotFound());
    mvc.perform(fetch(imageOf("STUDENT", "FAILED"))).andExpect(status().isNotFound());
  }

  @Test
  void anIdThatIsNotAUuidGets400() throws Exception {
    grant(Set.of("llm.help-student.read"));

    mvc.perform(GatewayHeaders.humanAs(user, "STUDENT")
            .apply(get("/api/llm/v1/help/step-images/nope/content"))
            .header("X-Organization-Id", organization))
        .andExpect(status().isBadRequest());
  }
}
