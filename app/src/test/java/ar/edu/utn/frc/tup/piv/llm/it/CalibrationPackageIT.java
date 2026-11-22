package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

/** Descarga del paquete del docente por HTTP: el docente de la cohorte lo baja, un tercero no, y la versión de
 * plataforma solo la ve el administrador. */
class CalibrationPackageIT extends AbstractIntegrationIT {

  private static final String BASE = "/api/llm";

  /** Los controllers exigen X-Request-Id en toda petición: el gateway lo propaga. */
  private static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder withRequestId(
      org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request) {
    return request.header("X-Request-Id", UUID.randomUUID().toString());
  }

  private static String coursePackage(UUID course) {
    return BASE + "/courses/" + course + "/calibration-package";
  }

  private static Set<String> entryNames(byte[] zip) {
    Set<String> names = new HashSet<>();
    try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip), StandardCharsets.UTF_8)) {
      ZipEntry entry;
      while ((entry = in.getNextEntry()) != null) {
        names.add(entry.getName());
      }
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    return names;
  }

  @Test
  void theTeacherOfTheCourseDownloadsTheZipWithEveryFile() throws Exception {
    UUID course = UUID.randomUUID();

    MvcResult result = mvc.perform(withRequestId(asHumanTeacher(get(coursePackage(course)), course)))
        .andExpect(status().isOk())
        .andExpect(header().string("Content-Type", "application/zip"))
        .andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.startsWith("attachment")))
        .andReturn();

    assertThat(entryNames(result.getResponse().getContentAsByteArray())).contains(
        "contexto.json", "SKILL.md", "instrucciones-pegables.md", "glosario.md", "golden-cases-prompt.md",
        "reference/rubric-bundle-v2.schema.json", "reference/ejemplo-curso.json",
        "reference/ejemplo-desafio.json", "reference/errores-frecuentes.md");
  }

  @Test
  void theContextoOfACourseWithoutRubricComesWithEmptyFieldsAndNotes() throws Exception {
    UUID course = UUID.randomUUID();

    byte[] zip = mvc.perform(withRequestId(asHumanTeacher(get(coursePackage(course)), course)))
        .andExpect(status().isOk())
        .andReturn().getResponse().getContentAsByteArray();

    JsonNode contexto = readEntry(zip, "contexto.json");
    assertThat(contexto.get("course_id").asText()).isEqualTo(course.toString());
    assertThat(contexto.get("rubrica_vigente").get("dimensiones")).isEmpty();
    assertThat(contexto.get("rubrica_vigente").get("nota").asText()).isNotBlank();
  }

  @Test
  void theChallengeQueryParameterGivesTheChallengePackage() throws Exception {
    UUID course = UUID.randomUUID();
    UUID challenge = UUID.randomUUID();

    mvc.perform(withRequestId(asHumanTeacher(get(coursePackage(course) + "?challenge_id=" + challenge), course)))
        .andExpect(status().isOk())
        .andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.containsString(
            "calibracion-desafio-" + challenge)));
  }

  @Test
  void aUserWhoIsNotTheCourseTeacherGetsForbidden() throws Exception {
    UUID course = UUID.randomUUID();

    mvc.perform(withRequestId(humanTeacher(get(coursePackage(course)))))
        .andExpect(status().isForbidden());
  }

  @Test
  void thePlatformPackageIsOnlyForTheAdministrator() throws Exception {
    mvc.perform(withRequestId(asHumanAdmin(get(BASE + "/admin/calibration-package"))))
        .andExpect(status().isOk())
        .andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.containsString(
            "calibracion-plataforma.zip")));

    mvc.perform(withRequestId(humanTeacher(get(BASE + "/admin/calibration-package"))))
        .andExpect(status().isForbidden());
  }

  private JsonNode readEntry(byte[] zip, String name) throws IOException {
    try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip), StandardCharsets.UTF_8)) {
      ZipEntry entry;
      while ((entry = in.getNextEntry()) != null) {
        if (entry.getName().equals(name)) {
          return json.readTree(in.readAllBytes());
        }
      }
    }
    throw new IllegalStateException("Falta " + name + " en el ZIP");
  }
}
