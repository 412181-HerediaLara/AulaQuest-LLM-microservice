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
}
