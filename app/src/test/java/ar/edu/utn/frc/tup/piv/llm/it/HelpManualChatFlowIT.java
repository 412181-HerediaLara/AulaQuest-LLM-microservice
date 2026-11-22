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
      "MANUAL DE AYUDA PARA ESTUDIANTES",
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

  // La organización de prueba tiene sembrada la configuración de embeddings que usa la pregunta del chat.
  private final UUID organization = ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID;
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
    return pdf(PAGE_ONE);
  }

  private byte[] pdf(String... lines) throws Exception {
    try (PDDocument document = new PDDocument()) {
      var font = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
      PDPage page = new PDPage();
      document.addPage(page);
      try (PDPageContentStream stream = new PDPageContentStream(document, page)) {
        stream.beginText();
        stream.setFont(font, 10);
        stream.setLeading(14);
        stream.newLineAtOffset(40, 760);
        for (String line : lines) {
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

  // Sube un PDF (202, queda INDEXING) y espera a que la indexación en segundo plano termine.
  private String upload(String audience, String fileName, byte[] bytes) throws Exception {
    var accepted = mvc.perform(GatewayHeaders.humanAs(TEACHER, "PLATFORM_SUPER_ADMIN")
            .apply(multipart("/api/llm/v1/help/manuals")
                .file(new MockMultipartFile("file", fileName, "application/pdf", bytes))
                .param("audience", audience)))
        .andExpect(status().isAccepted())
        .andExpect(jsonPath("$.status").value("INDEXING"))
        .andReturn();
    String id = json.readTree(accepted.getResponse().getContentAsString()).get("id").asText();
    long deadline = System.currentTimeMillis() + 60_000;
    String status = statusOf(id);
    while ("INDEXING".equals(status) && System.currentTimeMillis() < deadline) {
      Thread.sleep(100);
      status = statusOf(id);
    }
    return id;
  }

  // Sube un PDF que no cumple las reglas: 400 en el pedido, como el ZIP, y devuelve el detalle.
  private String uploadRejected(String audience, String fileName, byte[] bytes) throws Exception {
    var rejected = mvc.perform(GatewayHeaders.humanAs(TEACHER, "PLATFORM_SUPER_ADMIN")
            .apply(multipart("/api/llm/v1/help/manuals")
                .file(new MockMultipartFile("file", fileName, "application/pdf", bytes))
                .param("audience", audience)))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
        .andReturn();
    return json.readTree(rejected.getResponse().getContentAsString()).get("detail").asText();
  }

  // Un intento fallido en segundo plano (embeddings, reaper): hoy solo pasa después del 202.
  private String failedAttempt(String audience) {
    UUID id = UUID.randomUUID();
    jdbc.update("""
        insert into llm.help_manuals(id, scope, organization_id, audience, version, status, file_name,
          file_size_bytes, pdf_bytes, uploaded_by, failure_reason)
        values (?, 'PLATFORM', null, ?, 99, 'FAILED', 'roto.pdf', 10, '\\x25504446'::bytea, ?, 'Error interno')
        """, id, audience, TEACHER);
    return id.toString();
  }

  private String statusOf(String id) {
    return jdbc.queryForObject("select status from llm.help_manuals where id = ?::uuid", String.class, id);
  }

  // Respuesta completa: la primera parte más las que llegan con «seguir».
  private String fullReply(String audience, String session, String message) throws Exception {
    String body = "{\"session_id\":\"" + session + "\",\"message\":\"" + message + "\"}";
    String page = json.readTree(mvc.perform(chat(audience, organization, body)).andReturn()
        .getResponse().getContentAsString()).get("reply").asText();
    StringBuilder whole = new StringBuilder(page);
    for (int i = 0; i < 8 && page.contains("«seguir»"); i++) {
      page = json.readTree(mvc.perform(chat(audience, organization,
              "{\"session_id\":\"" + session + "\",\"message\":\"seguir\"}")).andReturn()
          .getResponse().getContentAsString()).get("reply").asText();
      whole.append('\n').append(page);
    }
    return whole.toString();
  }

  private String sessionOf(org.springframework.test.web.servlet.MvcResult result) throws Exception {
    return json.readTree(result.getResponse().getContentAsString()).get("session_id").asText();
  }

  @Test
  void uploadedManualIsIndexedByFeatureAndBlockAndAnswersTheChat() throws Exception {
    String manualId = upload("STUDENT", "alumnos.pdf", pdf());
    assertThat(statusOf(manualId)).isEqualTo("ACTIVE");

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
            "«Configurar umbrales de alerta»")))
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
    upload("STUDENT", "alumnos.pdf", pdf());

    mvc.perform(chat("PROFESSOR", organization, "{\"message\":\"la 12.2\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.reply").value(org.hamcrest.Matchers.containsString("No encontré la funcionalidad 12.2")));
    mvc.perform(chat("PROFESSOR", organization, "{\"message\":\"¿Cómo configuro los umbrales de alerta?\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.reply").value(HelpChatService.OUT_OF_SCOPE_MESSAGE));
  }

  // PDF con el título de portada pero sin la estructura de funcionalidades: se rechaza en el pedido.
  private byte[] unstructuredPdf(String title) throws Exception {
    try (PDDocument document = new PDDocument()) {
      PDPage page = new PDPage();
      document.addPage(page);
      try (PDPageContentStream stream = new PDPageContentStream(document, page)) {
        stream.beginText();
        stream.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
        stream.newLineAtOffset(40, 700);
        stream.showText(title + " - Texto libre sin la estructura de funcionalidades.");
        stream.endText();
      }
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      document.save(out);
      return out.toByteArray();
    }
  }

  @Test
  void pdfWithoutTheTemplateIsRejectedInTheRequestAndNothingIsStored() throws Exception {
    byte[] plain = unstructuredPdf("MANUAL DE AYUDA PARA ESTUDIANTES");

    String detail = uploadRejected("STUDENT", "libre.pdf", plain);

    assertThat(detail).startsWith("El manual no tiene ninguna funcionalidad válida");
    assertThat(jdbc.queryForObject("select count(*) from llm.help_manuals", Integer.class)).isZero();
  }

  @Test
  void aPdfWithTheUsePhraseCoverIsAcceptedWithItsReportAndActivated() throws Exception {
    String[] lines = PAGE_ONE.clone();
    lines[0] = "MANUAL DE USO DE PLATAFORMA PARA DOCENTES";

    String id = upload("PROFESSOR", "docentes.pdf", pdf(lines));

    assertThat(statusOf(id)).isEqualTo("ACTIVE");
    assertThat(jdbc.queryForObject("select count(*) from llm.help_manual_chunks", Integer.class)).isEqualTo(5);
    assertThat(jdbc.queryForObject(
        "select publish_report ->> 'published_features' from llm.help_manuals where id = ?::uuid", String.class, id))
        .isEqualTo("2");
  }

  @Test
  void aPdfWithARepeatedNumberIsActivatedAndReportsTheSkippedOne() throws Exception {
    String[] lines = java.util.stream.Stream.concat(java.util.Arrays.stream(PAGE_ONE), java.util.stream.Stream.of(
        "12.2 Configurar umbrales otra vez", "3. Procedimiento Paso a Paso", "Toca Guardar.")).toArray(String[]::new);

    var accepted = mvc.perform(GatewayHeaders.humanAs(TEACHER, "PLATFORM_SUPER_ADMIN")
            .apply(multipart("/api/llm/v1/help/manuals")
                .file(new MockMultipartFile("file", "alumnos.pdf", "application/pdf", pdf(lines)))
                .param("audience", "STUDENT")))
        .andExpect(status().isAccepted())
        .andExpect(jsonPath("$.source_format").value("PDF"))
        .andExpect(jsonPath("$.report.published_features").value(2))
        .andExpect(jsonPath("$.report.skipped_features").value(1))
        .andExpect(jsonPath("$.report.image_count").value(0))
        .andExpect(jsonPath("$.report.entries[0].code").value("FEATURE_NUMBER_DUPLICATED"))
        .andExpect(jsonPath("$.report.entries[0].message").value(org.hamcrest.Matchers.containsString("(página 1)")))
        .andReturn();
    String id = json.readTree(accepted.getResponse().getContentAsString()).get("id").asText();
    long deadline = System.currentTimeMillis() + 60_000;
    while ("INDEXING".equals(statusOf(id)) && System.currentTimeMillis() < deadline) {
      Thread.sleep(100);
    }

    assertThat(statusOf(id)).isEqualTo("ACTIVE");
    mvc.perform(GatewayHeaders.humanAs(TEACHER, "PLATFORM_SUPER_ADMIN")
            .apply(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/llm/v1/help/manuals")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].report.skipped_features").value(1));
  }

  @Test
  void aPdfForAnotherAudienceIsRejectedWithTheCommonMessage() throws Exception {
    String detail = uploadRejected("GESTOR", "alumnos.pdf", pdf());

    assertThat(detail).isEqualTo("La portada declara la audiencia STUDENT y elegiste GESTOR");
    assertThat(jdbc.queryForObject("select count(*) from llm.help_manuals", Integer.class)).isZero();
  }

  @Test
  void aPdfWithoutTextIsRejectedInTheRequest() throws Exception {
    byte[] blank;
    try (PDDocument document = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
      document.addPage(new PDPage());
      document.save(out);
      blank = out.toByteArray();
    }

    assertThat(uploadRejected("STUDENT", "escaneado.pdf", blank)).contains("texto extraíble");
    assertThat(jdbc.queryForObject("select count(*) from llm.help_manuals", Integer.class)).isZero();
  }

  @Test
  void oversizedPdfIsRejectedWith413AndNothingIsStored() throws Exception {
    byte[] huge = new byte[25 * 1024 * 1024 + 1];
    System.arraycopy("%PDF-1.4".getBytes(), 0, huge, 0, 8);

    mvc.perform(GatewayHeaders.humanAs(TEACHER, "PLATFORM_SUPER_ADMIN")
            .apply(multipart("/api/llm/v1/help/manuals")
                .file(new MockMultipartFile("file", "enorme.pdf", "application/pdf", huge))
                .param("audience", "STUDENT")))
        .andExpect(status().isPayloadTooLarge())
        .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("25 MB")));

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
        "MANUAL DE AYUDA PARA ADMINISTRADORES\n"
            + ar.edu.utn.frc.tup.piv.llm.application.service.help.HelpManualPdfFixture.adminManualText(), false);

    String manualId = upload("ADMIN", "administradores.pdf", manual);

    assertThat(statusOf(manualId)).isEqualTo("ACTIVE");
    assertThat(jdbc.queryForObject("select page_count || '/' || chunk_count from llm.help_manuals where id = ?::uuid",
        String.class, manualId)).isEqualTo("20/120");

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
            "«Ajustar la Configuración del sistema: idioma, zona horaria, formatos y organización»")))
        .andExpect(jsonPath("$.reply").value(org.hamcrest.Matchers.containsString("Paso a paso:")))
        .andExpect(jsonPath("$.reply").value(org.hamcrest.Matchers.containsString(
            "5. Confirmá en «¿Aplicar el cambio a toda la plataforma?» con «Aplicar a toda la plataforma».")))
        .andExpect(jsonPath("$.reply").value(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("«seguir»"))))
        .andReturn();
    String session = sessionOf(first);

    assertThat(fullReply("ADMIN", session, "¿Qué pasos tiene?"))
        .contains("1. Desplegá el grupo que querés cambiar:\n   - «Idioma y región»;");
    assertThat(fullReply("ADMIN", session, "¿Y si me da error?")).contains("Si el logotipo no se acepta");

    mvc.perform(chat("ADMIN", organization, "{\"message\":\"¿Qué puedo hacer?\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.reply").value(org.hamcrest.Matchers.containsString("» podés consultar:")))
        .andExpect(jsonPath("$.reply").value(org.hamcrest.Matchers.containsString("…y 14 más.")));

    mvc.perform(chat("STUDENT", organization, "{\"message\":\"la 12.16\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.reply").value(org.hamcrest.Matchers.containsString("No encontré la funcionalidad 12.16")));
  }

  @Test
  void aNewUploadReplacesTheCurrentManualAndNoOldVersionRemains() throws Exception {
    String first = upload("STUDENT", "alumnos-v1.pdf", pdf());
    String second = upload("STUDENT", "alumnos-v2.pdf", pdf());

    assertThat(statusOf(second)).isEqualTo("ACTIVE");
    assertThat(jdbc.queryForObject("select count(*) from llm.help_manuals where id = ?::uuid", Integer.class, first))
        .isZero();
    assertThat(jdbc.queryForObject("select count(*) from llm.help_manuals where audience = 'STUDENT'", Integer.class))
        .isEqualTo(1);
    assertThat(jdbc.queryForObject("select count(*) from llm.help_manual_chunks", Integer.class)).isEqualTo(5);
    assertThat(jdbc.queryForObject("select version from llm.help_manuals where id = ?::uuid", Integer.class, second))
        .isEqualTo(2);
  }

  @Test
  void aFailedUploadLeavesTheCurrentManualAnsweringAndIsDeletedByTheNextUpload() throws Exception {
    String active = upload("STUDENT", "alumnos.pdf", pdf());
    uploadRejected("STUDENT", "roto.pdf", unstructuredPdf("MANUAL DE AYUDA PARA ESTUDIANTES"));
    String failed = failedAttempt("STUDENT");

    assertThat(statusOf(active)).isEqualTo("ACTIVE");
    assertThat(statusOf(failed)).isEqualTo("FAILED");
    mvc.perform(chat("STUDENT", organization, "{\"message\":\"la 12.2\"}"))
        .andExpect(jsonPath("$.reply").value(org.hamcrest.Matchers.containsString("«Configurar umbrales de alerta»")));

    upload("STUDENT", "alumnos-v2.pdf", pdf());
    assertThat(jdbc.queryForObject("select count(*) from llm.help_manuals where id = ?::uuid", Integer.class, failed))
        .isZero();
  }

  @Test
  void theActiveManualCannotBeRetiredAndAFailedOneCanBeDeleted() throws Exception {
    String active = upload("STUDENT", "alumnos.pdf", pdf());

    mvc.perform(GatewayHeaders.humanAs(TEACHER, "PLATFORM_SUPER_ADMIN")
            .apply(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .delete("/api/llm/v1/help/manuals/" + active)))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("subí un manual nuevo")));
    assertThat(statusOf(active)).isEqualTo("ACTIVE");

    String failed = failedAttempt("PROFESSOR");
    mvc.perform(GatewayHeaders.humanAs(TEACHER, "PLATFORM_SUPER_ADMIN")
            .apply(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .delete("/api/llm/v1/help/manuals/" + failed)))
        .andExpect(status().isNoContent());
    assertThat(jdbc.queryForObject("select count(*) from llm.help_manuals where id = ?::uuid", Integer.class, failed))
        .isZero();
  }

  @Test
  void aSecondUploadWhileOneIsIndexingIsAConflict() throws Exception {
    jdbc.update("""
        insert into llm.help_manuals(id, scope, organization_id, audience, version, status, file_name,
          file_size_bytes, pdf_bytes, uploaded_by)
        values (gen_random_uuid(), 'PLATFORM', null, 'STUDENT', 1, 'INDEXING', 'en-curso.pdf', 10, '\\x25504446'::bytea, ?)
        """, TEACHER);

    mvc.perform(GatewayHeaders.humanAs(TEACHER, "PLATFORM_SUPER_ADMIN")
            .apply(multipart("/api/llm/v1/help/manuals")
                .file(new MockMultipartFile("file", "otro.pdf", "application/pdf", pdf()))
                .param("audience", "STUDENT")))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("indexándose")));
  }

  @Test
  void greetingsAndChoosingAnOfferedOptionWorkThroughTheEndpoint() throws Exception {
    upload("STUDENT", "alumnos.pdf", pdf());

    mvc.perform(chat("STUDENT", organization, "{\"message\":\"¡Hola!\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.reply").value(org.hamcrest.Matchers.containsString("asistente")));
    var clarification = mvc.perform(chat("STUDENT", organization, "{\"message\":\"alertas\"}"))
        .andExpect(status().isOk()).andReturn();
    String reply = json.readTree(clarification.getResponse().getContentAsString()).get("reply").asText();
    if (reply.contains("¿Cuál te interesa?")) {
      String session = sessionOf(clarification);
      assertThat(jdbc.queryForObject("select pending_options from llm.help_chat_sessions where id = ?::uuid",
          String.class, session)).isNotBlank();
      mvc.perform(chat("STUDENT", organization, "{\"session_id\":\"" + session + "\",\"message\":\"la 1\"}"))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.reply").value(org.hamcrest.Matchers.containsString("(12.")));
      assertThat(jdbc.queryForObject("select pending_options from llm.help_chat_sessions where id = ?::uuid",
          String.class, session)).isNull();
    }
  }
}
