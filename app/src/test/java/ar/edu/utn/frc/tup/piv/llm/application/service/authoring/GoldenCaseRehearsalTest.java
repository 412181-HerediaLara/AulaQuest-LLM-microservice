package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.domain.authoring.GoldenCasesBundle;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.InvalidAuthoringOutputException;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.ProposedGoldenCase;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** El ensayo del evaluador se escribe aparte de la referencia y no la reemplaza. */
class GoldenCaseRehearsalTest {
  private static final List<String> KEYS = List.of("autonomia", "claridad");
  private static final List<ProposedGoldenCase.Turn> TURNS = List.of(
      new ProposedGoldenCase.Turn("STUDENT", "¿Por dónde empiezo?"), new ProposedGoldenCase.Turn("TUTOR", "Leé."));
  private final ObjectMapper mapper = new ObjectMapper();

  @Test
  void theWireShowsTheReferenceAndTheRehearsalAsSeparateFields() throws Exception {
    var target = new ProposedGoldenCase("LOW", TURNS, Map.of("autonomia", 25, "claridad", 85),
        Map.of("autonomia", "pide todo", "claridad", "claro"), Map.of("autonomia", 40, "claridad", 60),
        ProposedGoldenCase.TARGET_SOURCE, null);
    var bundle = new GoldenCasesBundle(List.of(target), null);

    JsonNode written = mapper.readTree(mapper.writeValueAsString(RubricBundleJson.writeCases(bundle, KEYS)));
    JsonNode wire = written.path("golden_cases").get(0);

    assertThat(wire.path("reference_scores").path("autonomia").asInt()).isEqualTo(25);
    assertThat(wire.path("reference_scores").path("claridad").asInt()).isEqualTo(85);
    assertThat(wire.path("rehearsal_scores").path("autonomia").asInt()).isEqualTo(40);
    assertThat(wire.path("rehearsal_scores").path("claridad").asInt()).isEqualTo(60);
  }

  @Test
  void aCaseWithoutRehearsalDoesNotInventOne() throws Exception {
    var manual = new ProposedGoldenCase("LOW", TURNS, Map.of("autonomia", 25, "claridad", 85),
        Map.of("autonomia", "x", "claridad", "y"));
    var bundle = new GoldenCasesBundle(List.of(manual), null);

    JsonNode wire = mapper.readTree(mapper.writeValueAsString(RubricBundleJson.writeCases(bundle, KEYS)))
        .path("golden_cases").get(0);

    assertThat(wire.has("rehearsal_scores")).isFalse();
    assertThat(wire.path("reference_scores").path("autonomia").asInt()).isEqualTo(25);
  }

  @Test
  void theConfirmationKeepsTheRehearsalApartFromTheReference() throws Exception {
    String body = "[" + caseJson(25, 85, 40, 60) + "," + caseJson(30, 40, 70, 80) + ","
        + caseJson(15, 15, 90, 95) + "]";
    var reader = new BundleReader();

    var cases = BundleCasesReader.read(reader, mapper.readTree(body), KEYS);

    assertThat(reader.violations()).isEmpty();
    assertThat(cases).hasSize(3);
    assertThat(cases.get(0).referenceScores()).isEqualTo(Map.of("autonomia", 25, "claridad", 85));
    assertThat(cases.get(0).referenceSource()).isNull();
    assertThat(cases.get(0).rehearsalScores()).isEqualTo(Map.of("autonomia", 40, "claridad", 60));
  }

  @Test
  void theCaseLoadedToTheGoldenSetCarriesTheRehearsalOnlyWhenThereIsOne() throws Exception {
    var reader = new BundleReader();
    var withRehearsal = BundleCasesReader.read(reader, mapper.readTree(three(caseJson(25, 85, 40, 60))), KEYS);
    var without = new ProposedGoldenCase("LOW", TURNS, Map.of("autonomia", 25, "claridad", 85),
        Map.of("autonomia", "x", "claridad", "y"));

    var inputs = BundleResources.cases(List.of(withRehearsal.get(0), without), KEYS, "AI_ASSISTED");

    assertThat(inputs.get(0).rehearsalScores().path("autonomia").asInt()).isEqualTo(40);
    assertThat(inputs.get(0).rehearsalScores().path("claridad").asInt()).isEqualTo(60);
    assertThat(inputs.get(0).referenceScores().path("autonomia").asInt()).isEqualTo(25);
    assertThat(inputs.get(1).rehearsalScores()).isNull();
  }

  @Test
  void aConfirmationRehearsalOutOfRangeOrWithoutAllTheKeysIsAViolation() throws Exception {
    var outOfRange = new BundleReader();
    assertThat(BundleCasesReader.read(outOfRange, mapper.readTree(three(caseJson(25, 85, 140, 60))), KEYS))
        .isEmpty();
    assertThat(outOfRange.violations()).isNotEmpty();

    var missingKey = new BundleReader();
    String partial = caseJson(25, 85, 40, 60).replace("\"rehearsal_scores\":{\"autonomia\":40,\"claridad\":60}",
        "\"rehearsal_scores\":{\"autonomia\":40}");
    assertThat(BundleCasesReader.read(missingKey, mapper.readTree(three(partial)), KEYS)).isEmpty();
    assertThat(missingKey.violations()).isNotEmpty();

    var explicitNull = new BundleReader();
    String nulled = caseJson(25, 85, 40, 60).replace("{\"autonomia\":40,\"claridad\":60}", "null");
    var cases = BundleCasesReader.read(explicitNull, mapper.readTree(three(nulled)), KEYS);
    assertThat(explicitNull.violations()).isEmpty();
    assertThat(cases.get(0).rehearsalScores()).isEmpty();
  }

  @Test
  void aRehearsalWithOtherKeysOrOutOfRangeIsRejected() {
    assertThatThrownBy(() -> new ProposedGoldenCase("LOW", TURNS, Map.of("autonomia", 20, "claridad", 30),
        Map.of("autonomia", "a", "claridad", "b"), Map.of("autonomia", 101, "claridad", 30), null, null))
        .isInstanceOf(InvalidAuthoringOutputException.class);
    var keyMismatch = new ProposedGoldenCase("LOW", TURNS, Map.of("autonomia", 20, "claridad", 30),
        Map.of("autonomia", "a", "claridad", "b"), Map.of("autonomia", 50), null, null);
    assertThatThrownBy(() -> keyMismatch.requireKeys(KEYS)).isInstanceOf(InvalidAuthoringOutputException.class);
  }

  @Test
  void theFourArgumentConstructorKeepsTheRehearsalEmptyAndTheSourceUnset() {
    var legacy = new ProposedGoldenCase("LOW", TURNS, Map.of("autonomia", 20), Map.of("autonomia", "a"));

    assertThat(legacy.rehearsalScores()).isEmpty();
    assertThat(legacy.referenceSource()).isNull();
  }

  private static String three(String item) {
    return "[" + item + "," + item + "," + item + "]";
  }

  private static String caseJson(int autonomy, int clarity, int rehearsalAutonomy, int rehearsalClarity) {
    return "{\"level_hint\":\"LOW\",\"transcript\":[{\"role\":\"STUDENT\",\"content\":\"Hola\"},"
        + "{\"role\":\"TUTOR\",\"content\":\"Contame\"}],"
        + "\"reference_scores\":{\"autonomia\":" + autonomy + ",\"claridad\":" + clarity + "},"
        + "\"rehearsal_scores\":{\"autonomia\":" + rehearsalAutonomy + ",\"claridad\":" + rehearsalClarity + "},"
        + "\"score_justifications\":{\"autonomia\":\"a\",\"claridad\":\"b\"}}";
  }
}
