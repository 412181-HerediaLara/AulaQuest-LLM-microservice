package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.service.CourseRubricPackService;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseRubricPackService.PackVersion;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.DimensionCustomInput;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.CalibrationPackageService.CalibrationPackage;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Contenido del paquete del docente: todos los archivos, contexto.json con lo que el servicio conoce y las notas
 * de lo que falta, y ejemplos que pasan el validador único. */
class CalibrationPackageServiceTest {

  private static final ObjectMapper MAPPER = new ObjectMapper();
  private static final UUID COURSE = UUID.fromString("11111111-1111-4111-8111-111111111111");
  private static final UUID CHALLENGE = UUID.fromString("22222222-2222-4222-8222-222222222222");
  private static final UUID PUBLISHED_ID = UUID.fromString("33333333-3333-4333-8333-333333333333");
  private static final List<String> EXPECTED_FILES = List.of("contexto.json", "SKILL.md",
      "instrucciones-pegables.md", "glosario.md", "golden-cases-prompt.md", "reference/rubric-bundle-v2.schema.json",
      "reference/ejemplo-curso.json", "reference/ejemplo-desafio.json", "reference/errores-frecuentes.md");

  private CourseRubricPackService packs;
  private CalibrationPackageService service;
  private TeacherGlossary glossary;

  @BeforeEach
  void setUp() {
    packs = mock(CourseRubricPackService.class);
    glossary = new TeacherGlossary(MAPPER);
    service = new CalibrationPackageService(packs, MAPPER, glossary);
  }

  private static PackVersion pack(UUID id, int version, String state, List<DimensionCustomInput> dimensions) {
    return new PackVersion(id, UUID.randomUUID(), version, "Rúbrica de Programación", state, 1L, dimensions);
  }

  private static List<DimensionCustomInput> dimensions() {
    return List.of(
        new DimensionCustomInput("autonomia", "Autonomía", "Intenta antes de pedir ayuda", null,
            BigDecimal.valueOf(60)),
        new DimensionCustomInput("claridad", "Claridad", "Formula preguntas precisas", null,
            BigDecimal.valueOf(40)));
  }

  private static Map<String, byte[]> unzip(byte[] zip) {
    Map<String, byte[]> files = new LinkedHashMap<>();
    try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip), StandardCharsets.UTF_8)) {
      ZipEntry entry;
      while ((entry = in.getNextEntry()) != null) {
        files.put(entry.getName(), in.readAllBytes());
      }
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    return files;
  }

  private static JsonNode json(byte[] bytes) {
    try {
      return MAPPER.readTree(bytes);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private static String text(byte[] bytes) {
    return new String(bytes, StandardCharsets.UTF_8);
  }

  private static byte[] resource(String path) {
    try (InputStream in = CalibrationPackageServiceTest.class.getResourceAsStream(path)) {
      return in.readAllBytes();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  @Test
  void theZipContainsEveryFileOfThePackage() {
    when(packs.list(COURSE)).thenReturn(List.of());

    Map<String, byte[]> files = unzip(service.build(COURSE, null).zip());

    assertThat(files.keySet()).containsExactlyInAnyOrderElementsOf(EXPECTED_FILES);
  }

  @Test
  void theGlossaryInsideTheZipIsGeneratedFromTheJsonAndNamesEveryTerm() {
    when(packs.list(COURSE)).thenReturn(List.of());

    String inZip = text(unzip(service.build(COURSE, null).zip()).get("glosario.md"));

    assertThat(inZip).isEqualTo(glossary.markdown());
    for (TeacherGlossary.Term term : glossary.entries("es").orElseThrow().terms()) {
      assertThat(inZip).contains("## " + term.name(), term.brief(), term.extended().split("\n")[0]);
    }
  }

  @Test
  void thePastableTextCarriesTheSameGlossaryBeforeTheSteps() {
    when(packs.list(COURSE)).thenReturn(List.of());

    String pegable = text(unzip(service.build(COURSE, null).zip()).get("instrucciones-pegables.md"));

    assertThat(pegable).contains(glossary.markdown().strip());
    assertThat(pegable.indexOf("# Glosario del docente")).isLessThan(pegable.indexOf("## Paso 1:"));
  }

  @Test
  void theSchemaInsideTheZipIsByteIdenticalToTheResource() {
    when(packs.list(COURSE)).thenReturn(List.of());

    byte[] inZip = unzip(service.build(COURSE, null).zip()).get("reference/rubric-bundle-v2.schema.json");

    assertThat(inZip).isEqualTo(resource("/bundle/rubric-bundle-v2.schema.json"));
  }

  @Test
  void theCourseFileNameAndTypeIdentifyTheCourse() {
    when(packs.list(COURSE)).thenReturn(List.of());

    CalibrationPackage pack = service.build(COURSE, null);

    assertThat(pack.fileName()).isEqualTo("calibracion-curso-" + COURSE + ".zip");
  }

  @Test
  void theChallengeFileNameIdentifiesTheChallenge() {
    when(packs.list(COURSE)).thenReturn(List.of());

    assertThat(service.build(COURSE, CHALLENGE).fileName()).isEqualTo("calibracion-desafio-" + CHALLENGE + ".zip");
  }

  @Test
  void contextoJsonCarriesThePublishedRubricOfTheCourse() {
    when(packs.list(COURSE)).thenReturn(List.of(
        pack(UUID.randomUUID(), 2, "DRAFT", List.of()),
        pack(PUBLISHED_ID, 1, "PUBLISHED", dimensions())));

    JsonNode contexto = json(unzip(service.build(COURSE, null).zip()).get("contexto.json"));

    assertThat(contexto.get("kind").asText()).isEqualTo("COURSE");
    assertThat(contexto.get("course_id").asText()).isEqualTo(COURSE.toString());
    assertThat(contexto.get("challenge_id").isNull()).isTrue();
    JsonNode rubric = contexto.get("rubrica_vigente");
    assertThat(rubric.get("version_id").asText()).isEqualTo(PUBLISHED_ID.toString());
    assertThat(rubric.get("nombre").asText()).isEqualTo("Rúbrica de Programación");
    assertThat(rubric.get("dimensiones")).hasSize(2);
    assertThat(rubric.get("dimensiones").get(0).get("clave").asText()).isEqualTo("autonomia");
    assertThat(rubric.get("dimensiones").get(0).get("nombre").asText()).isEqualTo("Autonomía");
    assertThat(rubric.get("dimensiones").get(0).get("peso").decimalValue()).isEqualByComparingTo("60");
    assertThat(rubric.get("nota").isNull()).isTrue();
  }

  @Test
  void aCourseWithoutRubricLeavesTheFieldsEmptyWithNotes() {
    when(packs.list(COURSE)).thenReturn(List.of(pack(UUID.randomUUID(), 1, "DRAFT", dimensions())));

    JsonNode contexto = json(unzip(service.build(COURSE, null).zip()).get("contexto.json"));

    JsonNode rubric = contexto.get("rubrica_vigente");
    assertThat(rubric.get("version_id").isNull()).isTrue();
    assertThat(rubric.get("nombre").asText()).isEmpty();
    assertThat(rubric.get("dimensiones")).isEmpty();
    assertThat(rubric.get("nota").asText()).isNotBlank();
    JsonNode curso = contexto.get("curso");
    assertThat(curso.get("nombre").asText()).isEmpty();
    assertThat(curso.has("tema")).isFalse();
    assertThat(curso.has("nivel")).isFalse();
    assertThat(curso.get("nota").asText()).contains("solo el nombre del curso");
  }

  @Test
  void theContextCarriesTheRealCourseNameAndChallengeTitleWithoutTopicNorLevel() {
    when(packs.list(COURSE)).thenReturn(List.of(pack(PUBLISHED_ID, 1, "PUBLISHED", dimensions())));

    JsonNode contexto = json(unzip(service.build(COURSE, CHALLENGE,
        new CalibrationPackageService.Names("  Programación I ", "Recursión")).zip()).get("contexto.json"));

    JsonNode curso = contexto.get("curso");
    assertThat(curso.get("nombre").asText()).isEqualTo("Programación I");
    assertThat(curso.get("nota").isNull()).isTrue();
    assertThat(curso.has("tema")).isFalse();
    assertThat(curso.has("nivel")).isFalse();
    assertThat(contexto.get("desafio").get("titulo").asText()).isEqualTo("Recursión");
  }

  @Test
  void aCourseContextWithNamesDoesNotAskForTheNameAndKeepsTheChallengeBlockNull() {
    JsonNode contexto = json(unzip(service.build(COURSE, null,
        new CalibrationPackageService.Names("Programación I", "ignorado")).zip()).get("contexto.json"));

    assertThat(contexto.get("curso").get("nombre").asText()).isEqualTo("Programación I");
    assertThat(contexto.get("desafio").get("titulo").isNull()).isTrue();
  }

  @Test
  void aChallengeContextAsksForTheStatementAndNamesTheChallenge() {
    when(packs.list(COURSE)).thenReturn(List.of(pack(PUBLISHED_ID, 1, "PUBLISHED", dimensions())));

    JsonNode contexto = json(unzip(service.build(COURSE, CHALLENGE).zip()).get("contexto.json"));

    assertThat(contexto.get("kind").asText()).isEqualTo("CHALLENGE");
    assertThat(contexto.get("challenge_id").asText()).isEqualTo(CHALLENGE.toString());
    JsonNode desafio = contexto.get("desafio");
    assertThat(desafio.get("enunciado").asText()).isEmpty();
    assertThat(desafio.get("nota").asText()).isNotBlank();
    assertThat(contexto.get("rubrica_vigente").get("nota").asText()).isNotBlank();
  }

  @Test
  void thePlatformPackageHasNoCourseAndDoesNotReadAnyRubric() {
    CalibrationPackage pack = service.build(null, null);

    assertThat(pack.fileName()).isEqualTo("calibracion-plataforma.zip");
    JsonNode contexto = json(unzip(pack.zip()).get("contexto.json"));
    assertThat(contexto.get("kind").asText()).isEqualTo("COURSE");
    assertThat(contexto.get("course_id").isNull()).isTrue();
    assertThat(contexto.get("rubrica_vigente").get("dimensiones")).isEmpty();
    verifyNoInteractions(packs);
  }

  @Test
  void theSkillInsideTheZipAndThePastableVersionShareTheSameSteps() {
    when(packs.list(COURSE)).thenReturn(List.of());

    Map<String, byte[]> files = unzip(service.build(COURSE, null).zip());
    String steps = text(files.get("SKILL.md"));
    String pegable = text(files.get("instrucciones-pegables.md"));

    assertThat(steps).startsWith("---\nname: armar-calibracion-docente");
    assertThat(pegable).contains(steps.substring(steps.indexOf("## Paso 1:")));
    assertThat(text(files.get("golden-cases-prompt.md"))).contains("golden_cases", "reference_scores");
  }

  @Test
  void theExamplesInsideTheZipPassTheSingleValidator() {
    when(packs.list(COURSE)).thenReturn(List.of());

    Map<String, byte[]> files = unzip(service.build(COURSE, null).zip());

    for (String name : List.of("reference/ejemplo-curso.json", "reference/ejemplo-desafio.json")) {
      var result = RubricBundleValidator.validateAny(json(files.get(name)));
      assertThat(result.errors()).as(name).isEmpty();
    }
  }
}
