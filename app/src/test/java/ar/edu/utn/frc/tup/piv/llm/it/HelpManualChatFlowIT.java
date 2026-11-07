package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.application.service.help.HelpChatService;
import ar.edu.utn.frc.tup.piv.llm.support.GatewayHeaders;
import java.io.ByteArrayOutputStream;
import java.util.List;
import java.util.UUID;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;

/** Flujo real: subir un PDF con la estructura del manual, indexarlo y conversar con el chat, sin IA generativa. */
class HelpManualChatFlowIT extends AbstractIntegrationIT {

  private static final String[] PAGE_ONE = {
      "12. Monitoreo, reportes y configuracion",
      "12.2 Configurar umbrales de alerta",
      "1. Logica del Sistema y Reglas de Negocio",
      "Proposito y Concepto: Un umbral fija el rango aceptable de un indicador.",
      "2. Ubicacion en la Interfaz",
      "Ruta de Navegacion Exacta: Menu lateral > Monitoreo > Alertas y umbrales.",
      "3. Procedimiento Paso a Paso",
      "Toca Nuevo umbral.",
      "Elegi el indicador.",
      "5. Errores Comunes, Limites y Reversibilidad",
      "Ya existe un umbral para el indicador: edita el umbral existente.",
      "12.3 Revisar las alertas activas",
      "3. Procedimiento Paso a Paso",
      "Busca la alerta con el campo Buscar alertas.",
  };

  private final UUID organization = UUID.randomUUID();
  private final UUID otherOrganization = UUID.randomUUID();
  private final UUID student = UUID.randomUUID();

  @BeforeEach
  void clean() {
    jdbc.update("delete from llm.help_manuals");
  }

  @AfterEach
  void restore() {
    jdbc.update("delete from llm.help_manuals");
  }

  private byte[] pdf() throws Exception {
    try (PDDocument document = new PDDocument()) {
      var font = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
      PDPage page = new PDPage();
      document.addPage(page);
      try (PDPageContentStream stream = new PDPageContentStream(document, page)) {
        stream.beginText();
        stream.setFont(font, 10);
        stream.setLeading(14);
        stream.newLineAtOffset(40, 760);
        for (String line : PAGE_ONE) {
          stream.showText(line);
          stream.newLine();
        }
        stream.endText();
      }
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      document.save(out);
      return out.toByteArray();
    }
  }

  private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder chat(
      String role, UUID org, String body) {
    return GatewayHeaders.humanAs(student, role).apply(post("/api/llm/v1/help/chat"))
        .header("X-Organization-Id", org).contentType(MediaType.APPLICATION_JSON).content(body);
  }

  private String sessionOf(org.springframework.test.web.servlet.MvcResult result) throws Exception {
    return json.readTree(result.getResponse().getContentAsString()).get("session_id").asText();
  }

  @Test
  void uploadedManualIsIndexedByFeatureAndBlockAndAnswersTheChat() throws Exception {
    mvc.perform(GatewayHeaders.humanAs(TEACHER, "PLATFORM_SUPER_ADMIN")
            .apply(multipart("/api/llm/v1/help/manuals")
                .file(new MockMultipartFile("file", "alumnos.pdf", "application/pdf", pdf()))
                .param("audience", "STUDENT")))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.status").value("ACTIVE"));

    List<String> blocks = jdbc.queryForList(
        "select feature_number || ':' || block_type from llm.help_manual_chunks order by chunk_index",
        String.class);
    assertThat(blocks).containsExactly(
        "12.2:LOGICA", "12.2:UBICACION", "12.2:PROCEDIMIENTO", "12.2:ERRORES", "12.3:PROCEDIMIENTO");
    assertThat(jdbc.queryForObject(
        "select group_title from llm.help_manual_chunks limit 1", String.class))
        .isEqualTo("Monitoreo, reportes y configuracion");

    var first = mvc.perform(chat("STUDENT", organization, "{\"message\":\"la 12.2\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.reply").value(org.hamcrest.Matchers.containsString(
            "Configurar umbrales de alerta (12.2)")))
        .andExpect(jsonPath("$.reply").value(org.hamcrest.Matchers.containsString("1. Toca Nuevo umbral.")))
        .andReturn();
    String sessionId = sessionOf(first);
    assertThat(jdbc.queryForObject("select last_feature_number from llm.help_chat_sessions where id = ?::uuid",
        String.class, sessionId)).isEqualTo("12.2");

    mvc.perform(chat("STUDENT", organization, "{\"session_id\":\"" + sessionId + "\",\"message\":\"¿Y si da error?\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.reply").value(org.hamcrest.Matchers.containsString("Ya existe un umbral")));

    mvc.perform(chat("STUDENT", otherOrganization,
            "{\"session_id\":\"" + sessionId + "\",\"message\":\"¿Y si da error?\"}"))
        .andExpect(status().isNotFound());
  }

  @Test
  void anotherAudienceNeverSeesTheStudentManual() throws Exception {
    mvc.perform(GatewayHeaders.humanAs(TEACHER, "PLATFORM_SUPER_ADMIN")
            .apply(multipart("/api/llm/v1/help/manuals")
                .file(new MockMultipartFile("file", "alumnos.pdf", "application/pdf", pdf()))
                .param("audience", "STUDENT")))
        .andExpect(status().isCreated());

    mvc.perform(chat("PROFESSOR", organization, "{\"message\":\"la 12.2\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.reply").value(org.hamcrest.Matchers.containsString("No encontré la funcionalidad 12.2")));
    mvc.perform(chat("PROFESSOR", organization, "{\"message\":\"¿Cómo configuro los umbrales de alerta?\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.reply").value(HelpChatService.OUT_OF_SCOPE_MESSAGE));
  }

  @Test
  void pdfWithoutTheTemplateIsRejectedWith422AndMarkedFailed() throws Exception {
    byte[] plain;
    try (PDDocument document = new PDDocument()) {
      PDPage page = new PDPage();
      document.addPage(page);
      try (PDPageContentStream stream = new PDPageContentStream(document, page)) {
        stream.beginText();
        stream.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
        stream.newLineAtOffset(40, 700);
        stream.showText("Texto libre sin la estructura de funcionalidades.");
        stream.endText();
      }
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      document.save(out);
      plain = out.toByteArray();
    }

    mvc.perform(GatewayHeaders.humanAs(TEACHER, "PLATFORM_SUPER_ADMIN")
            .apply(multipart("/api/llm/v1/help/manuals")
                .file(new MockMultipartFile("file", "libre.pdf", "application/pdf", plain))
                .param("audience", "STUDENT")))
        .andExpect(status().isUnprocessableEntity());

    assertThat(jdbc.queryForObject(
        "select status from llm.help_manuals where audience = 'STUDENT'", String.class)).isEqualTo("FAILED");
  }

  @Test
  void oversizedPdfIsRejectedWith413AndNothingIsStored() throws Exception {
    byte[] huge = new byte[10 * 1024 * 1024 + 1];
    System.arraycopy("%PDF-1.4".getBytes(), 0, huge, 0, 8);

    mvc.perform(GatewayHeaders.humanAs(TEACHER, "PLATFORM_SUPER_ADMIN")
            .apply(multipart("/api/llm/v1/help/manuals")
                .file(new MockMultipartFile("file", "enorme.pdf", "application/pdf", huge))
                .param("audience", "STUDENT")))
        .andExpect(status().isPayloadTooLarge())
        .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("10 MB")));

    assertThat(jdbc.queryForObject("select count(*) from llm.help_manuals", Integer.class)).isZero();
  }

  @Test
  void uploadWithoutUserIdentityIsRejected() throws Exception {
    mvc.perform(multipart("/api/llm/v1/help/manuals")
            .file(new MockMultipartFile("file", "alumnos.pdf", "application/pdf", pdf()))
            .param("audience", "STUDENT")
            .header("X-Principal-Type", "user")
            .header("X-User-Roles", "PLATFORM_SUPER_ADMIN"))
        .andExpect(status().is4xxClientError());

    assertThat(jdbc.queryForObject("select count(*) from llm.help_manuals", Integer.class)).isZero();
  }

  @Test
  void theRealAdministratorManualIsIndexedWholeAndAnswersAsAnAdministrator() throws Exception {
    byte[] manual = ar.edu.utn.frc.tup.piv.llm.application.service.help.HelpManualPdfFixture.pdf(
        ar.edu.utn.frc.tup.piv.llm.application.service.help.HelpManualPdfFixture.adminManualText(), false);

    var upload = mvc.perform(GatewayHeaders.humanAs(TEACHER, "PLATFORM_SUPER_ADMIN")
            .apply(multipart("/api/llm/v1/help/manuals")
                .file(new MockMultipartFile("file", "administradores.pdf", "application/pdf", manual))
                .param("audience", "ADMIN")))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.status").value("ACTIVE"))
        .andExpect(jsonPath("$.page_count").value(20))
        .andExpect(jsonPath("$.chunk_count").value(120))
        .andReturn();
    String manualId = json.readTree(upload.getResponse().getContentAsString()).get("id").asText();

    assertThat(jdbc.queryForObject("select count(distinct feature_number) from llm.help_manual_chunks", Integer.class))
        .isEqualTo(24);
    assertThat(jdbc.queryForList("select distinct block_type from llm.help_manual_chunks", String.class))
        .containsExactlyInAnyOrder("LOGICA", "UBICACION", "PROCEDIMIENTO", "RESULTADO", "ERRORES");
    assertThat(jdbc.queryForObject("select count(*) from llm.help_manual_chunks where embedding is null", Integer.class))
        .isZero();

    mvc.perform(GatewayHeaders.humanAs(TEACHER, "PLATFORM_SUPER_ADMIN")
            .apply(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .get("/api/llm/v1/help/manuals/" + manualId + "/file")))
        .andExpect(status().isOk())
        .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content().bytes(manual));

    var first = mvc.perform(chat("ADMIN", organization, "{\"message\":\"la 12.16\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.reply").value(org.hamcrest.Matchers.containsString(
            "Ajustar la Configuración del sistema: idioma, zona horaria, formatos y organización (12.16)")))
        .andExpect(jsonPath("$.reply").value(org.hamcrest.Matchers.containsString(
            "1. Desplegá el grupo que querés cambiar:\n   - «Idioma y región»;")))
        .andReturn();
    String session = sessionOf(first);

    mvc.perform(chat("ADMIN", organization, "{\"session_id\":\"" + session + "\",\"message\":\"¿Y si me da error?\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.reply").value(org.hamcrest.Matchers.containsString("Si el logotipo no se acepta")));

    mvc.perform(chat("ADMIN", organization, "{\"message\":\"¿Qué puedo hacer?\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.reply").value(org.hamcrest.Matchers.containsString("(12) podés consultar:")))
        .andExpect(jsonPath("$.reply").value(org.hamcrest.Matchers.containsString("- 12.24 Autorizar el presupuesto")));

    mvc.perform(chat("STUDENT", organization, "{\"message\":\"la 12.16\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.reply").value(org.hamcrest.Matchers.containsString("No encontré la funcionalidad 12.16")));
  }
}
