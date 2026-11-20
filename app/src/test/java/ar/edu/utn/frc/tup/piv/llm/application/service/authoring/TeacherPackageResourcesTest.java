package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationLevels;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/** La guía del docente: frontmatter de la skill, los 7 pasos idénticos en la versión pegable, los ejemplos
 * válidos para el validador único y la guía de errores con los códigos que el validador realmente emite. */
class TeacherPackageResourcesTest {

  private static final ObjectMapper MAPPER = new ObjectMapper();
  private static final Pattern FIRST_JSON_BLOCK = Pattern.compile("```json\\n(.*?)\\n```", Pattern.DOTALL);
  private static final String FIRST_STEP = "## Paso 1:";
  private static final String EXAMPLE_HEADING = "## Ejemplo de bundle";

  private static String testResource(String path) {
    try (InputStream in = TeacherPackageResourcesTest.class.getResourceAsStream(path)) {
      return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /** Desde el primer paso hasta el final de la guía: lo que tiene que ser idéntico en las dos versiones. */
  private static String stepsOf(String text) {
    return text.substring(text.indexOf(FIRST_STEP));
  }

  private static JsonNode exampleFromSkill() {
    String body = TeacherPackageResources.skillBody();
    Matcher matcher = FIRST_JSON_BLOCK.matcher(body.substring(body.indexOf(EXAMPLE_HEADING)));
    assertThat(matcher.find()).as("la skill tiene un bloque ```json de ejemplo").isTrue();
    try {
      return MAPPER.readTree(matcher.group(1));
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  @Test
  void theCommonGuideHasOneSectionPerTopicAndStage() {
    for (String name : java.util.List.of("modos", "nombres", "elecciones", "plataforma", "scope", "focus", "pautas",
        "criterios", "niveles", "caso_propio", "casos", "revision")) {
      assertThat(TeacherGuide.section(name)).as(name).isNotBlank().doesNotContain("<!-- seccion:");
    }
    assertThat(TeacherGuide.full()).doesNotContain("<!-- seccion:").doesNotContain("<!-- incluir");
    org.assertj.core.api.Assertions.assertThatThrownBy(() -> TeacherGuide.section("no_existe"))
        .isInstanceOf(IllegalArgumentException.class);
    org.assertj.core.api.Assertions.assertThatThrownBy(() -> TeacherGuide.expand("sin inclusion"))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void theSkillHasFrontmatterWithNameAndDescription() {
    assertThat(TeacherPackageResources.skill())
        .startsWith("---\nname: armar-calibracion-docente\ndescription: ");
  }

  @Test
  void theSkillHasTheSevenStepsInOrder() {
    String body = TeacherPackageResources.skillBody();
    int previous = -1;
    for (int step = 1; step <= 7; step++) {
      int at = body.indexOf("## Paso " + step + ":");
      assertThat(at).as("paso " + step).isGreaterThan(previous);
      previous = at;
    }
  }

  @Test
  void theSevenStepsInThePastableVersionAreIdenticalToTheSkill() {
    assertThat(stepsOf(TeacherPackageResources.pegable("# Glosario del docente\n")))
        .isEqualTo(stepsOf(TeacherPackageResources.skillBody().stripLeading()));
  }

  @Test
  void theCourseExampleIsTheSameFixtureTheValidatorTestsUse() {
    assertThat(TeacherPackageResources.bytes("reference/ejemplo-curso.json"))
        .isEqualTo(testResource("/bundle/rubric-bundle-v2-course.json").getBytes(StandardCharsets.UTF_8));
  }

  @Test
  void theChallengeExampleIsTheSameFixtureTheValidatorTestsUse() {
    assertThat(TeacherPackageResources.bytes("reference/ejemplo-desafio.json"))
        .isEqualTo(testResource("/bundle/rubric-bundle-v2-challenge.json").getBytes(StandardCharsets.UTF_8));
  }

  @Test
  void bothExamplesPassTheSingleValidatorWithoutErrors() throws IOException {
    for (String name : new String[] {"reference/ejemplo-curso.json", "reference/ejemplo-desafio.json"}) {
      JsonNode example = MAPPER.readTree(TeacherPackageResources.bytes(name));
      var result = RubricBundleValidator.validateAny(example);
      assertThat(result.errors()).as(name).isEmpty();
      assertThat(result.valid()).as(name).isTrue();
    }
  }

  @Test
  void theBundleInTheSkillValidatesLiterallyWithoutErrorsOrWarnings() {
    var result = RubricBundleValidator.validateAny(exampleFromSkill());

    assertThat(result.errors()).isEmpty();
    assertThat(result.warnings()).isEmpty();
    assertThat(result.valid()).isTrue();
  }

  @Test
  void theGuideTellsHowToPlaceTheScoreInsideTheLevelWithoutForcingItAwayFromTheCenter() {
    String guide = TeacherPackageResources.skill();

    assertThat(guide).contains("centro típico", "no la única nota posible", "clara y sostenida",
        "no la muevas por mover", "más arriba dentro del rango", "más abajo dentro del rango",
        "un 75 cuenta como medio", "cómo se ubicó");
  }

  @Test
  void theGuideAsksForPairsOfTheSameLevelWithDifferentStrengthAndExplainsThemInPlainWords() {
    String guide = TeacherPackageResources.skill();

    assertThat(guide).contains("pares del mismo nivel con distinta fuerza", "un medio flojo y un medio sólido",
        "Qué tan firme", "para que el evaluador aprenda a distinguir");
  }

  @Test
  void theCaseGeneratorPromptTiesTheStrengthOfTheConversationToTheScoreInsideTheLevel() {
    String prompt = new String(TeacherPackageResources.bytes("golden-cases-prompt.md"), StandardCharsets.UTF_8);

    assertThat(prompt).contains("centro típico", "no por el número");
  }

  @Test
  void theSkillExampleShowsPairsOfDifferentStrengthInsideEachLevelWithoutLeavingTheLevel() {
    JsonNode example = exampleFromSkill();
    for (JsonNode dimension : example.get("dimensions")) {
      String key = dimension.get("key").asText();
      List<Integer> anchors = List.of(dimension.at("/levels/low/reference_score").asInt(),
          dimension.at("/levels/medium/reference_score").asInt(), dimension.at("/levels/high/reference_score").asInt());
      List<Set<Integer>> byLevel = List.of(new HashSet<>(), new HashSet<>(), new HashSet<>());
      List<Integer> perLevelCount = new ArrayList<>(List.of(0, 0, 0));
      for (JsonNode golden : example.get("golden_cases")) {
        int score = golden.at("/reference_scores/" + key).asInt();
        int level = CalibrationLevels.levelOf(score, anchors);
        byLevel.get(level).add(score);
        perLevelCount.set(level, perLevelCount.get(level) + 1);
      }
      for (int level = 0; level < byLevel.size(); level++) {
        assertThat(byLevel.get(level)).as(key + " nivel " + level + ": dos casos con notas distintas")
            .hasSize(perLevelCount.get(level)).hasSizeGreaterThanOrEqualTo(2);
      }
    }
  }

  @Test
  void theErrorGuideNamesTheCodesTheValidatorEmits() {
    String guide = new String(TeacherPackageResources.bytes("reference/errores-frecuentes.md"),
        StandardCharsets.UTF_8);

    assertThat(guide).contains("RUBRIC_BUNDLE_SCHEMA_UNSUPPORTED", "REQUIRED", "INVALID_TYPE", "INVALID_VALUE",
        "OUT_OF_RANGE", "TOO_LONG", "CHALLENGE_ID_REQUIRED", "CHALLENGE_ID_NOT_ALLOWED", "KEYS_DUPLICATED",
        "KEYS_MISMATCH", "ROLES_MISSING", "LEVELS_NOT_ORDERED", "SKILL_SHAPE", "WEIGHTS_NORMALIZED",
        "SCORE_SOURCE_MISSING", "UNKNOWN_FIELD", "LEVELS_MISSING", "BUNDLE_TARGET_MISMATCH");
  }

  @Test
  void theGuideTellsTheTeacherNoInternalJargon() {
    String all = stepsOf(TeacherPackageResources.skillBody())
        + new String(TeacherPackageResources.bytes("reference/errores-frecuentes.md"), StandardCharsets.UTF_8);

    assertThat(all).doesNotContain("MAE", "anclas", "PAR-14");
  }

  @Test
  void theSkillAsksHowToAccompanyAndExplainsOnlyFromTheGlossary() {
    String body = TeacherPackageResources.skillBody();

    assertThat(body).contains("1) Es mi primera vez: explicame todo", "2) Ya lo hice: vamos al grano",
        "glosario.md", "Nunca improvises una definición", "solo la breve", "ampliada");
  }

  @Test
  void theSkillHasTheEquivalenceTableAndTheNumberedOptionsRules() {
    String body = TeacherPackageResources.skillBody();

    assertThat(body).contains("## Cómo le hablás: sin nombres técnicos", "| `weight` | el peso del criterio",
        "| `score_source` `TARGET` | nota propuesta", "| `reference_score` | la nota de referencia",
        "1) 6 (recomendado) 2) 9 3) 12", "## Cómo le hacés elegir", "se muestran para confirmar");
  }

  @Test
  void theGoldenCasesPromptAlsoKeepsTechnicalNamesAwayFromTheTeacher() {
    String prompt = new String(TeacherPackageResources.bytes("golden-cases-prompt.md"), StandardCharsets.UTF_8);

    assertThat(prompt).contains("## Cómo hablás con el docente", "glosario.md", "opciones numeradas");
  }

  @Test
  void theTeacherHearsCriterionNeverDimensionAndNeverLevelHint() {
    String body = TeacherPackageResources.skillBody();
    String steps = stepsOf(body);

    assertThat(steps).doesNotContainIgnoringCase("dimensión").doesNotContainIgnoringCase("dimensiones con");
    assertThat(body).contains("nunca \"dimensión\"", "no se lo preguntás ni se lo mostrás",
        "snake_case", "encabezados en lenguaje docente");
    assertThat(new GlossaryText().spanish()).doesNotContainIgnoringCase("dimensión");
  }

  @Test
  void theAgentNeverWritesOrRunsValidationScriptsAndPointsToThePlatformValidator() {
    String step7 = TeacherPackageResources.skillBody().split("## Paso 7:")[1].split("## Ejemplo de bundle")[0];

    assertThat(step7).contains("Nunca escribas ni corras scripts", "botón **Validar**")
        .doesNotContain("revisalo contra el esquema");
  }

  @Test
  void theAiNeverAsksTheTeacherForAnIdentifierAndTakesItFromTheContextFile() {
    String skill = TeacherPackageResources.skill();
    String prompt = new String(TeacherPackageResources.bytes("golden-cases-prompt.md"), StandardCharsets.UTF_8);

    assertThat(skill).contains("Nunca le pidas al docente un identificador ni un UUID")
        .contains("contexto.json").contains("descargue el paquete desde la calibración")
        .doesNotContain("pedí el identificador del desafío");
    assertThat(prompt).contains("Nunca le pidas al docente un identificador ni un UUID");
    assertThat(TeacherPackageResources.pegable("# Glosario del docente\n")).contains("Nunca le pidas al docente un identificador");
  }

  @Test
  void theGuideDoesNotAskForTopicNorLevelAndOnlyOffersAnOptionalNoteAboutTheCourse() {
    String skill = TeacherPackageResources.skill();

    assertThat(skill).contains("No le preguntes el tema ni el nivel")
        .contains("¿Hay algo del curso que el evaluador deba saber?")
        .contains("pedile solo el nombre del curso").doesNotContain("nombre del curso, tema y nivel");
  }

  @Test
  void theSchemaMakesKindAndChallengeIdOptionalBecauseThePlatformCompletesThem() throws IOException {
    JsonNode schema = MAPPER.readTree(TeacherPackageResources.schemaBytes());

    assertThat(schema.get("required")).extracting(JsonNode::asText).containsExactly("schema_version", "golden_cases");
    assertThat(schema.at("/properties/challenge_id/description").asText()).contains("contexto.json")
        .contains("nunca lo escribe");
  }

  /** El glosario en español tal como lo recibe el paquete. */
  private static final class GlossaryText {
    String spanish() {
      return new TeacherGlossary(MAPPER).markdown();
    }
  }

  private static final List<String> FIXED_RANGES = List.of("15 y 35", "45 y 65", "75 y 95", "15 a 35", "45 a 65",
      "75 a 95", "15-35", "45-65", "75-95");

  @Test
  void theSkillAndTheGuideDoNotGiveFixedRangesForTheLevels() {
    String promptFile = testResource("/teacher-package/golden-cases-prompt.md");

    for (String fixed : FIXED_RANGES) {
      assertThat(TeacherGuide.full()).as("guía: " + fixed).doesNotContain(fixed);
      assertThat(TeacherPackageResources.skill()).as("skill: " + fixed).doesNotContain(fixed);
      assertThat(promptFile).as("prompt de casos: " + fixed).doesNotContain(fixed);
    }
  }

  @Test
  void theGuideDerivesTheRangesFromTheTeachersAnchorsWithTheDefaultTableAndAnExample() {
    String guide = TeacherGuide.full();

    assertThat(guide).contains("más cerca de la nota de referencia de su nivel que de la del nivel vecino")
        .contains("cuenta el de abajo")
        .contains("bajo de 0 a 42, medio de 43 a 75 y alto de 76 a 100")
        .contains("20, 60 y 90: bajo de 0 a 40, medio de 41 a 75 y alto de 76 a 100");
    assertThat(testResource("/teacher-package/golden-cases-prompt.md"))
        .contains("bajo de 0 a 42, medio de 43 a 75 y alto de 76 a 100");
  }

  @Test
  void theRangesThatTheGuideSaysAreTheOnesTheNearestAnchorRuleGives() {
    for (int score = 0; score <= 100; score++) {
      int defaults = CalibrationLevels.levelOf(score, List.of(25, 60, 90));
      assertThat(defaults).as("25/60/90 en " + score).isEqualTo(score <= 42 ? 0 : score <= 75 ? 1 : 2);
      int own = CalibrationLevels.levelOf(score, List.of(20, 60, 90));
      assertThat(own).as("20/60/90 en " + score).isEqualTo(score <= 40 ? 0 : score <= 75 ? 1 : 2);
    }
  }
}
