package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.Anchor;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.Anchors;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.DimensionInput;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics.Dimension;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.stream.Stream;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Canonicalización y hash del snapshot de rúbrica (F4-03): JSON estable,
 * orden por clave, escala decimal, UTF-8 y SHA-256 hex minúscula. */
class EvaluationProfileSnapshotAssemblerTest {

  private static final UUID RUBRIC_VERSION = UUID.fromString("10000000-0000-0000-0000-000000000002");

  @Test
  void producesTheExactCanonicalJsonAndItsSha256() throws Exception {
    EvaluationProfileSnapshotAssembler.CanonicalProfile profile =
        EvaluationProfileSnapshotAssembler.assemble(
            RUBRIC_VERSION, "PLATFORM", "DEFAULT_INSTITUTIONAL", fiveDimensions());

    String expected =
        "{\"rubricVersionId\":\"10000000-0000-0000-0000-000000000002\",\"familyScope\":\"PLATFORM\","
            + "\"rubricKind\":\"DEFAULT_INSTITUTIONAL\",\"dimensions\":["
            + "{\"dimensionKey\":\"AUTONOMY\",\"label\":\"Autonomía\",\"criterion\":\"razona\","
            + "\"weight\":30.00,\"anchors\":{\"low\":{\"behavior\":\"baja\",\"referenceScore\":25,"
            + "\"example\":\"ej-baja\"},\"medium\":{\"behavior\":\"media\",\"referenceScore\":60,"
            + "\"example\":\"ej-media\"},\"high\":{\"behavior\":\"alta\",\"referenceScore\":90,"
            + "\"example\":\"ej-alta\"}}},"
            + "{\"dimensionKey\":\"CLARITY\",\"label\":\"Claridad\",\"criterion\":\"precisa\","
            + "\"weight\":25.00,\"anchors\":{\"low\":{\"behavior\":\"baja\",\"referenceScore\":25,"
            + "\"example\":\"ej-baja\"},\"medium\":{\"behavior\":\"media\",\"referenceScore\":60,"
            + "\"example\":\"ej-media\"},\"high\":{\"behavior\":\"alta\",\"referenceScore\":90,"
            + "\"example\":\"ej-alta\"}}},"
            + "{\"dimensionKey\":\"COMPLIANCE\",\"label\":\"Cumplimiento\",\"criterion\":\"respeta\","
            + "\"weight\":15.00,\"anchors\":{\"low\":{\"behavior\":\"baja\",\"referenceScore\":25,"
            + "\"example\":\"ej-baja\"},\"medium\":{\"behavior\":\"media\",\"referenceScore\":60,"
            + "\"example\":\"ej-media\"},\"high\":{\"behavior\":\"alta\",\"referenceScore\":90,"
            + "\"example\":\"ej-alta\"}}},"
            + "{\"dimensionKey\":\"EFFICIENCY\",\"label\":\"Eficiencia\",\"criterion\":\"no repite\","
            + "\"weight\":10.00,\"anchors\":{\"low\":{\"behavior\":\"baja\",\"referenceScore\":25,"
            + "\"example\":\"ej-baja\"},\"medium\":{\"behavior\":\"media\",\"referenceScore\":60,"
            + "\"example\":\"ej-media\"},\"high\":{\"behavior\":\"alta\",\"referenceScore\":90,"
            + "\"example\":\"ej-alta\"}}},"
            + "{\"dimensionKey\":\"PROGRESSION\",\"label\":\"Progresión\",\"criterion\":\"avanza\","
            + "\"weight\":20.00,\"anchors\":{\"low\":{\"behavior\":\"baja\",\"referenceScore\":25,"
            + "\"example\":\"ej-baja\"},\"medium\":{\"behavior\":\"media\",\"referenceScore\":60,"
            + "\"example\":\"ej-media\"},\"high\":{\"behavior\":\"alta\",\"referenceScore\":90,"
            + "\"example\":\"ej-alta\"}}}]}";

    assertThat(profile.profileVersion()).isEqualTo(RUBRIC_VERSION.toString());
    assertThat(profile.profileContent()).isEqualTo(expected);
    assertThat(profile.profileHash()).isEqualTo(sha256(expected));
    assertThat(profile.profileHash()).hasSize(64).matches("[0-9a-f]{64}");
  }

  @Test
  void isStableRegardlessOfTheInputOrder() {
    List<DimensionInput> ordered = fiveDimensions();
    List<DimensionInput> reversed = new ArrayList<>(ordered);
    java.util.Collections.reverse(reversed);

    EvaluationProfileSnapshotAssembler.CanonicalProfile first =
        EvaluationProfileSnapshotAssembler.assemble(
            RUBRIC_VERSION, "PLATFORM", "DEFAULT_INSTITUTIONAL", ordered);
    EvaluationProfileSnapshotAssembler.CanonicalProfile second =
        EvaluationProfileSnapshotAssembler.assemble(
            RUBRIC_VERSION, "PLATFORM", "DEFAULT_INSTITUTIONAL", reversed);

    assertThat(second.profileContent()).isEqualTo(first.profileContent());
    assertThat(second.profileHash()).isEqualTo(first.profileHash());
  }

  @ParameterizedTest
  @ValueSource(ints = {1, 2, 4, 5})
  void acceptsAnyPositiveDimensionCountAndPreservesStableOrder(int dimensionCount) {
    List<DimensionInput> dimensions = dimensions(dimensionCount);
    List<DimensionInput> reversed = new ArrayList<>(dimensions);
    java.util.Collections.reverse(reversed);

    EvaluationProfileSnapshotAssembler.CanonicalProfile first =
        EvaluationProfileSnapshotAssembler.assemble(
            RUBRIC_VERSION, "PLATFORM", "DEFAULT_INSTITUTIONAL", dimensions);
    EvaluationProfileSnapshotAssembler.CanonicalProfile second =
        EvaluationProfileSnapshotAssembler.assemble(
            RUBRIC_VERSION, "PLATFORM", "DEFAULT_INSTITUTIONAL", reversed);

    assertThat(first.profileContent()).contains("\"dimensions\":[");
    assertThat(first.profileContent()).isEqualTo(second.profileContent());
    assertThat(first.profileHash()).isEqualTo(second.profileHash());
    assertThat(Stream.of("AUTONOMY", "CLARITY", "COMPLIANCE", "EFFICIENCY", "PROGRESSION")
        .filter(first.profileContent()::contains).toList()).hasSize(dimensionCount);
  }

  @Test
  void serializesANullReferenceScoreAsJsonNull() {
    List<DimensionInput> withNullScore = new ArrayList<>(fiveDimensions());
    withNullScore.set(
        0,
        new DimensionInput(
            Dimension.AUTONOMY,
            "Autonomía",
            "razona",
            new Anchors(
                new Anchor("baja", null, "ej-baja"),
                new Anchor("media", 60, "ej-media"),
                new Anchor("alta", 90, "ej-alta")),
            BigDecimal.valueOf(30)));

    EvaluationProfileSnapshotAssembler.CanonicalProfile profile =
        EvaluationProfileSnapshotAssembler.assemble(
            RUBRIC_VERSION, "PLATFORM", "DEFAULT_INSTITUTIONAL", withNullScore);

    assertThat(profile.profileContent()).contains("\"referenceScore\":null");
  }

  @Test
  void failsWhenDimensionsAreAbsent() {
    assertThatThrownBy(
            () ->
                EvaluationProfileSnapshotAssembler.assemble(
                    RUBRIC_VERSION, "PLATFORM", "DEFAULT_INSTITUTIONAL", null))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("al menos una dimensión");
  }

  @Test
  void failsWhenTheRubricHasNoDimensions() {
    assertThatThrownBy(
            () ->
                EvaluationProfileSnapshotAssembler.assemble(
                    RUBRIC_VERSION, "PLATFORM", "DEFAULT_INSTITUTIONAL", List.of()))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("al menos una dimensión");
  }

  @Test
  void failsWhenDimensionKeysAreDuplicated() {
    List<DimensionInput> malformed = new ArrayList<>(dimensions(2));
    malformed.set(1, malformed.get(0));

    assertThatThrownBy(
            () ->
                EvaluationProfileSnapshotAssembler.assemble(
                    RUBRIC_VERSION, "PLATFORM", "DEFAULT_INSTITUTIONAL", malformed))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("repite dimensiones");
  }

  @Test
  void failsWhenADimensionIsIncomplete() {
    List<DimensionInput> incomplete = new ArrayList<>(fiveDimensions());
    incomplete.set(
        0,
        new DimensionInput(Dimension.AUTONOMY, "Autonomía", "razona", null, BigDecimal.valueOf(30)));

    assertThatThrownBy(
            () ->
                EvaluationProfileSnapshotAssembler.assemble(
                    RUBRIC_VERSION, "PLATFORM", "DEFAULT_INSTITUTIONAL", incomplete))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("dimensión incompleta");
  }

  @Test
  void failsWhenTheRubricIdentityIsMissing() {
    assertThatThrownBy(
            () ->
                EvaluationProfileSnapshotAssembler.assemble(
                    null, "PLATFORM", "DEFAULT_INSTITUTIONAL", fiveDimensions()))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () ->
                EvaluationProfileSnapshotAssembler.assemble(
                    RUBRIC_VERSION, " ", "DEFAULT_INSTITUTIONAL", fiveDimensions()))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () ->
                EvaluationProfileSnapshotAssembler.assemble(
                    RUBRIC_VERSION, "PLATFORM", null, fiveDimensions()))
        .isInstanceOf(IllegalArgumentException.class);
  }

  private static String sha256(String content) throws Exception {
    MessageDigest digest = MessageDigest.getInstance("SHA-256");
    return HexFormat.of().formatHex(digest.digest(content.getBytes(StandardCharsets.UTF_8)));
  }

  private static Anchors anchors() {
    return new Anchors(
        new Anchor("baja", 25, "ej-baja"),
        new Anchor("media", 60, "ej-media"),
        new Anchor("alta", 90, "ej-alta"));
  }

  private static List<DimensionInput> fiveDimensions() {
    return List.of(
        new DimensionInput(Dimension.AUTONOMY, "Autonomía", "razona", anchors(), BigDecimal.valueOf(30)),
        new DimensionInput(Dimension.CLARITY, "Claridad", "precisa", anchors(), BigDecimal.valueOf(25)),
        new DimensionInput(
            Dimension.PROGRESSION, "Progresión", "avanza", anchors(), BigDecimal.valueOf(20)),
        new DimensionInput(
            Dimension.COMPLIANCE, "Cumplimiento", "respeta", anchors(), BigDecimal.valueOf(15)),
        new DimensionInput(
            Dimension.EFFICIENCY, "Eficiencia", "no repite", anchors(), BigDecimal.valueOf(10)));
  }

  private static List<DimensionInput> dimensions(int count) {
    return fiveDimensions().subList(0, count).stream()
        .collect(java.util.stream.Collectors.toCollection(ArrayList::new));
  }
}
