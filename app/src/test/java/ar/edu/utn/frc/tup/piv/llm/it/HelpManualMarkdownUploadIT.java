package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.support.GatewayHeaders;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

/** Subida real de un manual Markdown: validación, registro con imágenes y reporte, indexación y activación. */
class HelpManualMarkdownUploadIT extends AbstractIntegrationIT {

  private static final String COVER = "MANUAL DE AYUDA PARA ESTUDIANTES";
  private static final int IMAGES = 9;

  private final ObjectMapper json = new ObjectMapper();

  @BeforeEach
  void clean() {
    jdbc.update("delete from llm.help_manuals");
  }

  @AfterEach
  void restore() {
    jdbc.update("delete from llm.help_manuals");
  }

  @Test
  void uploadingThePackageActivatesItAndTheListingReturnsTheReport() throws Exception {
    JsonNode accepted = upload("STUDENT", "ManualTESTAlumno.zip", canonicalZip(true), 202);

    assertThat(accepted.get("source_format").asText()).isEqualTo("MARKDOWN");
    assertThat(accepted.get("status").asText()).isEqualTo("INDEXING");
    assertThat(accepted.get("report").get("published_features").asInt()).isEqualTo(49);
    assertThat(accepted.get("report").get("skipped_features").asInt()).isEqualTo(26);
    assertThat(accepted.get("report").get("image_count").asInt()).isEqualTo(IMAGES);
    String id = accepted.get("id").asText();
    awaitStatus(id, "ACTIVE");

    assertThat(jdbc.queryForObject(
        "select count(*) from llm.help_manual_images where manual_id = ?", Integer.class, UUID.fromString(id)))
        .isEqualTo(IMAGES);
    assertThat(jdbc.queryForObject(
        "select min(page_number) from llm.help_manual_chunks where manual_id = ?", Integer.class,
        UUID.fromString(id))).isZero();

    mvc.perform(GatewayHeaders.humanAs(TEACHER, "PLATFORM_SUPER_ADMIN")
            .apply(get("/api/llm/v1/help/manuals").param("audience", "STUDENT")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].status").value("ACTIVE"))
        .andExpect(jsonPath("$[0].source_format").value("MARKDOWN"))
        .andExpect(jsonPath("$[0].report.published_features").value(49))
        .andExpect(jsonPath("$[0].report.skipped_features").value(26))
        .andExpect(jsonPath("$[0].report.image_count").value(IMAGES));
  }

  @Test
  void aNewUploadReplacesThePreviousManualAndDeletesItsImages() throws Exception {
    String first = upload("STUDENT", "uno.zip", canonicalZip(true), 202).get("id").asText();
    awaitStatus(first, "ACTIVE");

    String second = upload("STUDENT", "dos.zip", canonicalZip(true), 202).get("id").asText();
    awaitStatus(second, "ACTIVE");

    assertThat(jdbc.queryForObject(
        "select count(*) from llm.help_manuals where id = ?", Integer.class, UUID.fromString(first))).isZero();
    assertThat(jdbc.queryForObject(
        "select count(*) from llm.help_manual_images where manual_id = ?", Integer.class,
        UUID.fromString(first))).isZero();
    assertThat(jdbc.queryForObject(
        "select count(*) from llm.help_manual_images where manual_id = ?", Integer.class,
        UUID.fromString(second))).isEqualTo(IMAGES);
  }

  @Test
  void aMissingImageStillActivatesAndTheReportHasImageMissing() throws Exception {
    JsonNode accepted = upload("STUDENT", "falta.zip", canonicalZip(false), 202);
    awaitStatus(accepted.get("id").asText(), "ACTIVE");

    boolean found = false;
    for (JsonNode entry : accepted.get("report").get("entries")) {
      found |= "IMAGE_MISSING".equals(entry.get("code").asText());
    }
    assertThat(found).isTrue();
  }

  @Test
  void theOriginalMarkdownIsServedAsTextMarkdown() throws Exception {
    JsonNode accepted = upload("STUDENT", "ManualTESTAlumno.zip", canonicalZip(true), 202);
    String id = accepted.get("id").asText();
    awaitStatus(id, "ACTIVE");

    mvc.perform(GatewayHeaders.humanAs(TEACHER, "PLATFORM_SUPER_ADMIN")
            .apply(get("/api/llm/v1/help/manuals/" + id + "/file")))
        .andExpect(status().isOk())
        .andExpect(header().string("Content-Type", "text/markdown;charset=utf-8"))
        .andExpect(header().string("Content-Disposition",
            org.hamcrest.Matchers.containsString("ManualTESTAlumno.md")))
        .andExpect(content().bytes(canonicalMarkdown().getBytes(StandardCharsets.UTF_8)));
  }

  @Test
  void aCoverForAnotherAudienceIsRejectedWith400AndNothingIsStored() throws Exception {
    JsonNode problem = upload("GESTOR", "m.zip", canonicalZip(true), 400);

    assertThat(problem.get("detail").asText()).contains("GESTOR");
    assertNothingStored();
  }

  @Test
  void aPackageWithoutValidFeaturesIsRejectedWith400AndNothingIsStored() throws Exception {
    byte[] zip = zip(Map.of("manual.md", (COVER + "\n\nSolo texto\n").getBytes(StandardCharsets.UTF_8)));

    JsonNode problem = upload("STUDENT", "m.zip", zip, 400);

    assertThat(problem.get("detail").asText()).isNotBlank();
    assertNothingStored();
  }

  @Test
  void aPackageWithHtmlIsRejectedWith400AndNothingIsStored() throws Exception {
    byte[] zip = zip(Map.of("manual.md", canonicalMarkdown().getBytes(StandardCharsets.UTF_8),
        "ManualTESTAlumno.html", "<html/>".getBytes(StandardCharsets.UTF_8)));

    JsonNode problem = upload("STUDENT", "m.zip", zip, 400);

    assertThat(problem.get("detail").asText()).contains("html");
    assertNothingStored();
  }

  @Test
  void anOversizedPackageIsRejectedWith413AndNothingIsStored() throws Exception {
    byte[] huge = new byte[25 * 1024 * 1024 + 1];
    huge[0] = 'P';
    huge[1] = 'K';
    huge[2] = 3;
    huge[3] = 4;

    JsonNode problem = upload("STUDENT", "enorme.zip", huge, 413);

    assertThat(problem.get("detail").asText()).contains("25 MB");
    assertNothingStored();
  }

  private void assertNothingStored() {
    assertThat(jdbc.queryForObject("select count(*) from llm.help_manuals", Integer.class)).isZero();
    assertThat(jdbc.queryForObject("select count(*) from llm.help_manual_images", Integer.class)).isZero();
  }

  private JsonNode upload(String audience, String fileName, byte[] bytes, int expectedStatus) throws Exception {
    var result = mvc.perform(GatewayHeaders.humanAs(TEACHER, "PLATFORM_SUPER_ADMIN")
            .apply(multipart("/api/llm/v1/help/manuals")
                .file(new MockMultipartFile("file", fileName, "application/zip", bytes))
                .param("audience", audience)))
        .andExpect(status().is(expectedStatus))
        .andReturn();
    return json.readTree(result.getResponse().getContentAsString());
  }

  // La indexación (embeddings) corre en segundo plano: se espera al estado final.
  private void awaitStatus(String id, String expected) throws Exception {
    long deadline = System.currentTimeMillis() + 60_000;
    String status = statusOf(id);
    while (!expected.equals(status) && !"FAILED".equals(status) && System.currentTimeMillis() < deadline) {
      Thread.sleep(100);
      status = statusOf(id);
    }
    assertThat(status).as("estado final del manual").isEqualTo(expected);
  }

  private String statusOf(String id) {
    return jdbc.queryForObject(
        "select status from llm.help_manuals where id = ?", String.class, UUID.fromString(id));
  }

  private static String canonicalMarkdown() {
    try (InputStream in = HelpManualMarkdownUploadIT.class.getResourceAsStream(
        "/help/manual-test-alumno.canonical.md")) {
      String text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
      return COVER + text.substring(text.indexOf('\n'));
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private static byte[] canonicalZip(boolean withAllImages) {
    Map<String, byte[]> entries = new LinkedHashMap<>();
    entries.put("manual.md", canonicalMarkdown().getBytes(StandardCharsets.UTF_8));
    for (int i = 1; i <= IMAGES; i++) {
      if (withAllImages || i != 3) {
        entries.put(String.format("img/%03d.webp", i), webp(i, i));
      }
    }
    return zip(entries);
  }

  // WebP sin pérdida mínimo con esas dimensiones en la cabecera.
  private static byte[] webp(int width, int height) {
    byte[] bytes = new byte[32];
    System.arraycopy("RIFF".getBytes(StandardCharsets.US_ASCII), 0, bytes, 0, 4);
    bytes[4] = 24;
    System.arraycopy("WEBP".getBytes(StandardCharsets.US_ASCII), 0, bytes, 8, 4);
    System.arraycopy("VP8L".getBytes(StandardCharsets.US_ASCII), 0, bytes, 12, 4);
    bytes[16] = 12;
    bytes[20] = 0x2f;
    int bits = (width - 1) | ((height - 1) << 14);
    for (int i = 0; i < 4; i++) {
      bytes[21 + i] = (byte) (bits >>> (8 * i));
    }
    return bytes;
  }

  private static byte[] zip(Map<String, byte[]> entries) {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    try (ZipOutputStream zip = new ZipOutputStream(out)) {
      for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
        zip.putNextEntry(new ZipEntry(entry.getKey()));
        zip.write(entry.getValue());
        zip.closeEntry();
      }
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    return out.toByteArray();
  }
}
