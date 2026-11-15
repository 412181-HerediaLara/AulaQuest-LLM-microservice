package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.support.GatewayHeaders;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import com.fasterxml.jackson.databind.JsonNode;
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
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Circuito completo del manual Markdown con imágenes: subida del paquete, activación, guía del chat,
 * detalle de la funcionalidad y descarga de la imagen con caché condicional.
 */
class HelpManualMarkdownEndToEndIT extends AbstractIntegrationIT {

  private static final String COVER = "MANUAL DE AYUDA PARA ESTUDIANTES";
  private static final int IMAGES = 9;
  private static final String FEATURE = "15.20";
  private static final String FEATURE_WITHOUT_IMAGES = "3.1";
  private static final String IMAGE_PATH = "/api/llm/v1/help/step-images/%s/content";
  private static final String[] EXPECTED_STEP_TEXTS = {
      "1. En «Estilo de experiencia», elegí «Arcade» o «Sobrio».",
      "2. En «Tema visual», elegí «Oscuro» o «Claro».",
      "3. En «Idioma», elegí el idioma de la plataforma.",
      "4. Si lo necesitás, activá «Modo daltonismo» o «Modo dislexia».",
      "5. Elegí un color en «Paletas recomendadas»",
      "6. Revisá la «Previsualización de zonas clave» (botón, menú lateral y foco).",
      "7. Tocá «Guardar». Para volver al color del tema, tocá «Restablecer».",
  };
  private static final String[] EXPECTED_ALTS = {
      "Menú de tu cuenta abierto con «Mi perfil» resaltado",
      "Pestañas de Mi perfil con «Apariencia y color» resaltada",
      "Opciones Arcade y Sobrio resaltadas",
      "Opciones Oscuro y Claro resaltadas",
      "Selector de idioma resaltado",
      "Interruptores Modo daltonismo y Modo dislexia resaltados",
      "Paletas recomendadas y selector libre de color resaltados",
      "Previsualización de zonas clave resaltada",
      "Botones Restablecer y Guardar resaltados",
  };

  private final UUID organization = TestOrganization.ID;
  private final UUID student = UUID.randomUUID();

  @BeforeEach
  void clean() {
    jdbc.update("delete from llm.help_manuals");
  }

  @AfterEach
  void restore() {
    jdbc.update("delete from llm.help_manuals");
  }

  @Test
  void aUploadedPackageGivesAGuideWithNineStepsAndServesItsImagesWithEtag() throws Exception {
    String manualId = uploadAndActivate();

    // La consulta lleva el número y el título del 15.20 (AC-7: «preguntar por el 15.20»). La recuperación semántica
    // de una pregunta libre, sin identificador, queda fuera de lo que prueba este IT: el ranking elegía otra guía
    // (hallazgo para S4, no se corrige acá).
    JsonNode reply = chat("{\"message\":\"¿Cómo ajusto la apariencia de la plataforma: estilo, tema, idioma y "
        + "accesibilidad? (la 15.20)\"}");
    String text = reply.get("reply").asText();
    for (String step : EXPECTED_STEP_TEXTS) {
      assertThat(text).contains(step);
    }
    assertThat(text).as("sin «seguir» intermedio").doesNotContain("«seguir»");

    JsonNode guide = reply.get("guide");
    assertThat(guide).as("guía con imágenes").isNotNull();
    assertThat(guide.get("feature_number").asText()).isEqualTo(FEATURE);
    // 2 pasos de ubicación + 7 del procedimiento: step_count cuenta solo el procedimiento.
    assertThat(guide.get("step_count").asInt()).isEqualTo(IMAGES - 2);
    JsonNode steps = guide.get("steps");
    assertThat(steps).hasSize(IMAGES);
    java.util.Set<String> imageIds = new java.util.HashSet<>();
    for (int i = 0; i < IMAGES; i++) {
      JsonNode step = steps.get(i);
      assertThat(step.get("kind").asText()).isEqualTo(i < 2 ? "LOCATION" : "STEP");
      assertThat(step.get("number").asInt()).isEqualTo(i < 2 ? i + 1 : i - 1);
      JsonNode image = step.get("image");
      assertThat(image).as("imagen del paso %d", i).isNotNull();
      assertThat(image.get("alt").asText()).isEqualTo(EXPECTED_ALTS[i]);
      assertThat(image.get("zones")).as("zonas del paso %d", i).hasSize(i == 5 || i == 6 ? 2 : 1);
      assertThat(image.get("width").asInt()).isPositive();
      assertThat(image.get("height").asInt()).isPositive();
      assertThat(imageIds.add(image.get("id").asText())).isTrue();
      // Dirección de la imagen: se arma con el id y responde 200 con su contenido.
      mvc.perform(asStudent(get(IMAGE_PATH.formatted(image.get("id").asText()))))
          .andExpect(status().isOk());
    }
    JsonNode twoZones = steps.get(5).get("image").get("zones");
    assertThat(twoZones.get(0).get("x").asDouble()).isEqualTo(76.3);
    assertThat(twoZones.get(1).get("y").asDouble()).isEqualTo(57.6);
    assertThat(steps.get(6).get("image").get("zones").get(1).get("width").asDouble()).isEqualTo(38.5);

    JsonNode detail = json.readTree(mvc.perform(asStudent(get("/api/llm/v1/help/features/" + FEATURE)))
        .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    java.util.Map<String, JsonNode> detailImages = new LinkedHashMap<>();
    for (JsonNode block : detail.get("blocks")) {
      for (JsonNode item : block.get("items")) {
        collectImages(item, detailImages);
      }
    }
    assertThat(detailImages).as("imágenes en el detalle").hasSize(IMAGES);
    assertThat(detailImages.keySet()).containsExactlyInAnyOrder(EXPECTED_ALTS);
    // Pasos con dos zonas (canónico): «Modo daltonismo/dislexia» y «Paletas recomendadas».
    JsonNode colorblind = detailImages.get(EXPECTED_ALTS[5]).get("zones");
    assertThat(colorblind).hasSize(2);
    assertThat(colorblind.get(0).get("x").asDouble()).isEqualTo(76.3);
    assertThat(colorblind.get(1).get("y").asDouble()).isEqualTo(57.6);
    JsonNode palettes = detailImages.get(EXPECTED_ALTS[6]).get("zones");
    assertThat(palettes).hasSize(2);
    assertThat(palettes.get(1).get("width").asDouble()).isEqualTo(38.5);
    assertThat(detailImages.get(EXPECTED_ALTS[0]).get("zones")).hasSize(1);

    String imageId = guide.get("steps").get(0).get("image").get("id").asText();
    String path = IMAGE_PATH.formatted(imageId);
    var first = mvc.perform(asStudent(get(path)))
        .andExpect(status().isOk())
        .andExpect(header().exists("ETag"))
        .andReturn();
    String etag = first.getResponse().getHeader("ETag");
    assertThat(first.getResponse().getContentAsByteArray()).isNotEmpty();

    mvc.perform(asStudent(get(path)).header("If-None-Match", etag))
        .andExpect(status().isNotModified())
        .andExpect(header().string("ETag", etag));

    assertThat(jdbc.queryForObject("select count(*) from llm.help_manual_images where manual_id = ?",
        Integer.class, UUID.fromString(manualId))).isEqualTo(IMAGES);
  }

  @Test
  void aFeatureWithoutImagesAnswersWithoutGuide() throws Exception {
    uploadAndActivate();

    JsonNode reply = chat("{\"message\":\"la " + FEATURE_WITHOUT_IMAGES + "\"}");

    assertThat(reply.get("reply").asText()).isNotBlank();
    assertThat(reply.has("guide")).as("sin imágenes no hay guía").isFalse();
  }

  private static void collectImages(JsonNode item, java.util.Map<String, JsonNode> found) {
    if (item.has("image")) {
      found.put(item.get("image").get("alt").asText(), item.get("image"));
    }
    if (item.has("children")) {
      for (JsonNode child : item.get("children")) {
        collectImages(child, found);
      }
    }
  }

  private JsonNode chat(String body) throws Exception {
    var result = mvc.perform(asStudent(post("/api/llm/v1/help/chat"))
            .contentType(MediaType.APPLICATION_JSON).content(body))
        .andExpect(status().isOk()).andReturn();
    return json.readTree(result.getResponse().getContentAsString());
  }

  private MockHttpServletRequestBuilder asStudent(MockHttpServletRequestBuilder request) {
    return GatewayHeaders.humanAs(student, "STUDENT").apply(request).header("X-Organization-Id", organization);
  }

  private String uploadAndActivate() throws Exception {
    var accepted = mvc.perform(GatewayHeaders.humanAs(TEACHER, "PLATFORM_SUPER_ADMIN")
            .apply(multipart("/api/llm/v1/help/manuals")
                .file(new MockMultipartFile("file", "ManualTESTAlumno.zip", "application/zip", canonicalZip()))
                .param("audience", "STUDENT")))
        .andExpect(status().isAccepted())
        .andReturn();
    String id = json.readTree(accepted.getResponse().getContentAsString()).get("id").asText();
    long deadline = System.currentTimeMillis() + 60_000;
    String current = statusOf(id);
    while ("INDEXING".equals(current) && System.currentTimeMillis() < deadline) {
      Thread.sleep(100);
      current = statusOf(id);
    }
    assertThat(current).as("estado final del manual").isEqualTo("ACTIVE");
    return id;
  }

  private String statusOf(String id) {
    return jdbc.queryForObject("select status from llm.help_manuals where id = ?::uuid", String.class, id);
  }

  private static byte[] canonicalZip() {
    Map<String, byte[]> entries = new LinkedHashMap<>();
    entries.put("manual.md", canonicalMarkdown().getBytes(StandardCharsets.UTF_8));
    for (int i = 1; i <= IMAGES; i++) {
      entries.put(String.format("img/%03d.webp", i), webp(i, i));
    }
    return zip(entries);
  }

  private static String canonicalMarkdown() {
    try (InputStream in = HelpManualMarkdownEndToEndIT.class.getResourceAsStream(
        "/help/manual-test-alumno.canonical.md")) {
      String text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
      return COVER + text.substring(text.indexOf('\n'));
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  // WebP sin pérdida mínimo con esas dimensiones en la cabecera; dimensiones distintas dan un SHA distinto.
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
