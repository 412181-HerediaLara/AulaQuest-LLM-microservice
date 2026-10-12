package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ContentHash;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ProviderConfig;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.StoredProviderResponse;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationProviderResponsePort;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;

/** MOD-H10b (H10b-T01) contra la base real: la tabla V96 y su repositorio. Cada prueba usa textos
 * propios (huellas al azar): lo guardado no se puede borrar. */
class ModerationProviderResponseIT extends AbstractIntegrationIT {

  private static final ProviderConfig SAFEGUARD =
      new ProviderConfig("llama-guard", "openai/gpt-oss-safeguard-20b", "ab12cd34");
  private static final String INSERT =
      "insert into llm.moderation_provider_responses (content_hash, provider, model,"
          + " config_fingerprint, score, flagged, category) values (?, ?, ?, ?, ?, ?, ?)";

  @Autowired private ModerationProviderResponsePort responses;

  private static String newHash() {
    return ContentHash.sha256("texto del corpus " + UUID.randomUUID());
  }

  private static ClassificationResult flagged(String category) {
    return new ClassificationResult(1.0, true, category, "llama-guard");
  }

  @Test
  void aResponseIsStoredAndReadBackWithItsAge() {
    String hash = newHash();

    assertThat(responses.save(hash, SAFEGUARD, flagged("INSULT"))).isTrue();

    StoredProviderResponse stored = responses.find(hash, SAFEGUARD).orElseThrow();
    assertThat(stored.result()).isEqualTo(flagged("INSULT"));
    assertThat(stored.createdAt()).isNotNull();
    assertThat(responses.find(newHash(), SAFEGUARD)).isEmpty();
  }

  @Test
  void aStoredAnswerIsNeverOverwrittenByASecondOneForTheSameKey() {
    String hash = newHash();
    responses.save(hash, SAFEGUARD, flagged("INSULT"));

    assertThat(responses.save(hash, SAFEGUARD, flagged("THREAT"))).isFalse();

    assertThat(responses.find(hash, SAFEGUARD).orElseThrow().result().category())
        .isEqualTo("INSULT");
  }

  @Test
  void anotherModelOrConfigurationIsAnotherRow() {
    String hash = newHash();
    ProviderConfig otherModel = new ProviderConfig("llama-guard", "otro-modelo", "ab12cd34");
    ProviderConfig otherPrompt = new ProviderConfig("llama-guard", SAFEGUARD.model(), "ffffffff");
    ClassificationResult clean = ClassificationResult.allow("llama-guard");

    assertThat(responses.save(hash, SAFEGUARD, flagged("INSULT"))).isTrue();
    assertThat(responses.save(hash, otherModel, clean)).isTrue();
    assertThat(responses.save(hash, otherPrompt, clean)).isTrue();

    assertThat(responses.find(hash, SAFEGUARD).orElseThrow().result().flagged()).isTrue();
    assertThat(responses.find(hash, otherModel).orElseThrow().result().flagged()).isFalse();
    assertThat(responses.find(hash, otherPrompt).orElseThrow().result().flagged()).isFalse();
  }

  @Test
  void findAllReturnsOnlyWhatIsStoredForThatConfiguration() {
    String one = newHash();
    String two = newHash();
    String missing = newHash();
    responses.save(one, SAFEGUARD, flagged("INSULT"));
    responses.save(two, SAFEGUARD, ClassificationResult.allow("llama-guard"));
    responses.save(missing, new ProviderConfig("omni-moderation", "omni-moderation-latest", "x"),
        new ClassificationResult(0.4, true, "harassment", "omni-moderation"));

    Map<String, StoredProviderResponse> found =
        responses.findAll(List.of(one, two, missing), SAFEGUARD);

    assertThat(found).containsOnlyKeys(one, two);
    assertThat(responses.findAll(List.of(), SAFEGUARD)).isEmpty();
    assertThatThrownBy(() -> responses.findAll(List.of("no-es-un-hash"), SAFEGUARD))
        .hasRootCauseInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void theConfigurationNeedsAllThreeParts() {
    assertThatThrownBy(() -> new ProviderConfig("llama-guard", " ", "x"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new ProviderConfig(null, "m", "x"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new ProviderConfig("p", "m", ""))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void theSchemaRejectsABadHashAScoreOutOfRangeAndABlankKeyPart() {
    assertThatThrownBy(() -> jdbc.update(INSERT, "ABC", "p", "m", "f", 0.5, false, "clean"))
        .isInstanceOf(DataAccessException.class);
    assertThatThrownBy(() -> jdbc.update(INSERT, newHash(), "p", "m", "f", 1.5, false, "clean"))
        .isInstanceOf(DataAccessException.class);
    assertThatThrownBy(() -> jdbc.update(INSERT, newHash(), "p", "m", "  ", 0.5, false, "clean"))
        .isInstanceOf(DataAccessException.class);
    assertThatThrownBy(() -> jdbc.update(INSERT, newHash(), "p", "m", "f", 0.5, false, null))
        .isInstanceOf(DataAccessException.class);
  }

  @Test
  void aStoredResponseCannotBeChangedOrDeleted() {
    String hash = newHash();
    responses.save(hash, SAFEGUARD, flagged("INSULT"));

    assertThatThrownBy(() -> jdbc.update(
        "update llm.moderation_provider_responses set score = 0 where content_hash = ?", hash))
        .isInstanceOf(DataAccessException.class);
    assertThatThrownBy(() -> jdbc.update(
        "delete from llm.moderation_provider_responses where content_hash = ?", hash))
        .isInstanceOf(DataAccessException.class);
  }
}
