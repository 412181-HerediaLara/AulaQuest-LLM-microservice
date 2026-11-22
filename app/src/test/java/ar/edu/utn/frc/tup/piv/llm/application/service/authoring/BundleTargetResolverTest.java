package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.domain.authoring.BundleKind;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.BundleTarget;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** El destino que el docente elige en la plataforma manda sobre lo que el archivo diga de sí mismo. */
class BundleTargetResolverTest {
  private static final ObjectMapper MAPPER = new ObjectMapper();
  private static final UUID CHOSEN = UUID.fromString("11111111-1111-4111-8111-111111111111");
  private static final UUID OTHER = UUID.fromString("22222222-2222-4222-8222-222222222222");

  private static ObjectNode v2(String kind, UUID challenge) {
    ObjectNode root = MAPPER.createObjectNode().put("schema_version", 2);
    if (kind != null) {
      root.put("kind", kind);
    }
    if (challenge != null) {
      root.put("challenge_id", challenge.toString());
    }
    return root;
  }

  @Test
  void withoutAChosenTargetTheFileIsLeftAsItCame() {
    ObjectNode file = v2(null, null);

    var resolved = BundleTargetResolver.resolve(file, null);

    assertThat(resolved.bundle()).isSameAs(file);
    assertThat(resolved.errors()).isEmpty();
  }

  @Test
  void aFileWithoutKindNorChallengeIsCompletedWithTheChosenChallenge() {
    var resolved = BundleTargetResolver.resolve(v2(null, null), BundleTarget.challenge(CHOSEN));

    assertThat(resolved.errors()).isEmpty();
    assertThat(resolved.bundle().get("kind").asText()).isEqualTo("CHALLENGE");
    assertThat(resolved.bundle().get("challenge_id").asText()).isEqualTo(CHOSEN.toString());
  }

  @Test
  void theOriginalFileIsNeverModified() {
    ObjectNode file = v2(null, null);

    BundleTargetResolver.resolve(file, BundleTarget.challenge(CHOSEN));

    assertThat(file.has("kind")).isFalse();
    assertThat(file.has("challenge_id")).isFalse();
  }

  @Test
  void aFileWithTheRightChallengeKeepsWorkingAsBefore() {
    var resolved = BundleTargetResolver.resolve(v2("CHALLENGE", CHOSEN), BundleTarget.challenge(CHOSEN));

    assertThat(resolved.errors()).isEmpty();
    assertThat(resolved.bundle().get("challenge_id").asText()).isEqualTo(CHOSEN.toString());
  }

  @Test
  void aKindChallengeWithoutIdTakesTheChosenChallenge() {
    var resolved = BundleTargetResolver.resolve(v2("CHALLENGE", null), BundleTarget.challenge(CHOSEN));

    assertThat(resolved.errors()).isEmpty();
    assertThat(resolved.bundle().get("challenge_id").asText()).isEqualTo(CHOSEN.toString());
  }

  @Test
  void aFileOfAnotherChallengeIsAMismatchAtChallengeIdWithTheIdsOfBoth() {
    var resolved = BundleTargetResolver.resolve(v2("CHALLENGE", OTHER), BundleTarget.challenge(CHOSEN));

    assertThat(resolved.errors()).singleElement().satisfies(error -> {
      assertThat(error.path()).isEqualTo("/challenge_id");
      assertThat(error.code()).isEqualTo(BundleTargetResolver.TARGET_MISMATCH);
      assertThat(error.message()).contains("otro desafío").contains("estás calibrando");
      assertThat(error.params()).containsEntry("file_challenge_id", OTHER.toString())
          .containsEntry("target_challenge_id", CHOSEN.toString())
          .containsEntry("file_kind", "CHALLENGE").containsEntry("target_kind", "CHALLENGE");
    });
  }

  @Test
  void aCourseFileAgainstAChosenChallengeIsAMismatchAtKind() {
    var resolved = BundleTargetResolver.resolve(v2("COURSE", null), BundleTarget.challenge(CHOSEN));

    assertThat(resolved.errors()).singleElement().satisfies(error -> {
      assertThat(error.path()).isEqualTo("/kind");
      assertThat(error.message()).contains("el curso completo");
      assertThat(error.params()).containsEntry("file_kind", "COURSE");
    });
  }

  @Test
  void aChallengeFileAgainstTheWholeCourseIsAMismatch() {
    var withKind = BundleTargetResolver.resolve(v2("CHALLENGE", OTHER), BundleTarget.course());
    var withoutKind = BundleTargetResolver.resolve(v2(null, OTHER), BundleTarget.course());

    assertThat(withKind.errors()).singleElement().satisfies(error -> {
      assertThat(error.path()).isEqualTo("/kind");
      assertThat(error.params()).containsEntry("target_kind", "COURSE");
    });
    assertThat(withoutKind.errors()).singleElement()
        .satisfies(error -> assertThat(error.path()).isEqualTo("/challenge_id"));
  }

  @Test
  void aFileWithoutKindAgainstTheWholeCourseIsCompletedAsCourse() {
    var resolved = BundleTargetResolver.resolve(v2(null, null), BundleTarget.course());

    assertThat(resolved.errors()).isEmpty();
    assertThat(resolved.bundle().get("kind").asText()).isEqualTo("COURSE");
    assertThat(resolved.bundle().has("challenge_id")).isFalse();
  }

  @Test
  void aVersionOneFileIsACourseFile() {
    JsonNode v1 = MAPPER.createObjectNode().put("schema_version", 1);

    var toChallenge = BundleTargetResolver.resolve(v1, BundleTarget.challenge(CHOSEN));
    var toCourse = BundleTargetResolver.resolve(v1, BundleTarget.course());

    assertThat(toChallenge.errors()).singleElement()
        .satisfies(error -> assertThat(error.code()).isEqualTo(BundleTargetResolver.TARGET_MISMATCH));
    assertThat(toCourse.errors()).isEmpty();
    assertThat(toCourse.bundle()).isSameAs(v1);
  }

  @Test
  void valuesThatAreNotTextAreLeftToTheSchemaReader() {
    ObjectNode weirdKind = MAPPER.createObjectNode().put("schema_version", 2).put("kind", 5);
    ObjectNode unknownKind = v2("NO_EXISTE", null);
    ObjectNode weirdId = MAPPER.createObjectNode().put("schema_version", 2).put("challenge_id", 7);

    for (ObjectNode file : new ObjectNode[] {weirdKind, unknownKind, weirdId}) {
      var resolved = BundleTargetResolver.resolve(file, BundleTarget.challenge(CHOSEN));
      assertThat(resolved.errors()).isEmpty();
      assertThat(resolved.bundle()).isSameAs(file);
    }
  }

  @Test
  void aNonObjectOrAnUnknownSchemaPassesThrough() {
    JsonNode array = MAPPER.createArrayNode();
    JsonNode noSchema = MAPPER.createObjectNode();

    assertThat(BundleTargetResolver.resolve(array, BundleTarget.course()).bundle()).isSameAs(array);
    assertThat(BundleTargetResolver.resolve(null, BundleTarget.course()).bundle()).isNull();
    assertThat(BundleTargetResolver.resolve(noSchema, BundleTarget.challenge(CHOSEN)).errors()).isEmpty();
  }

  @Test
  void aTargetKeepsItsIdOnlyForAChallenge() {
    assertThatThrownBy(() -> new BundleTarget(BundleKind.CHALLENGE, null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new BundleTarget(BundleKind.COURSE, CHOSEN))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
