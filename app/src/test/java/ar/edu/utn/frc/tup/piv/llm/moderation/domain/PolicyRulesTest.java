package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

/** MOD-H10a: lo que decide en producción no contradice al mapa del corpus. */
class PolicyRulesTest {

  private static final Map<String, ModerationSeverity> CORPUS = Map.of(
      "insult", ModerationSeverity.MEDIA,
      "insult_context", ModerationSeverity.MEDIA,
      "threat", ModerationSeverity.ALTA,
      "colloquial", ModerationSeverity.BAJA);

  private static final Map<String, String> MAP = Map.of(
      "insult", "INSULT", "insult_context", "INSULT", "threat", "THREAT", "colloquial", "none");

  private static PolicyRecord record(
      Map<String, ModerationSeverity> corpus,
      Map<String, String> categoryMap,
      Map<String, Map<String, ModerationSeverity>> providerCategories) {
    return new PolicyRecord(
        new PolicyVersion(1, Map.of(), providerCategories),
        new PolicyRecord.Corpus("a".repeat(64), corpus, categoryMap, 1),
        new PolicyRecord.Origin(null, "motivo", UUID.randomUUID()),
        null);
  }

  private static String violationOf(PolicyRecord record) {
    PolicyRuleViolation violation =
        catchThrowableOfType(PolicyRuleViolation.class, () -> PolicyRules.validate(record));
    assertThat(violation).isNotNull();
    assertThat(violation.kind()).isEqualTo(PolicyRuleViolation.Kind.INVALID);
    return violation.code();
  }

  @Test
  void aCoherentPolicyPasses() {
    Map<String, Map<String, ModerationSeverity>> safeguard = Map.of("llama-guard", Map.of(
        "INSULT", ModerationSeverity.MEDIA, "THREAT", ModerationSeverity.ALTA,
        "DOXXING", ModerationSeverity.ALTA));

    assertThatCode(() -> PolicyRules.validate(record(CORPUS, MAP, safeguard)))
        .doesNotThrowAnyException();
  }

  @Test
  void categoriesMappedToTheSameProviderCategoryMustAgree() {
    var corpus = Map.of(
        "insult", ModerationSeverity.MEDIA, "insult_context", ModerationSeverity.ALTA);
    var map = Map.of("insult", "INSULT", "insult_context", "insult");

    assertThat(violationOf(record(corpus, map, Map.of())))
        .isEqualTo("provider_category_not_unanimous");
  }

  @Test
  void aCategoryThatIsNotAViolationMustBeLow() {
    assertThat(violationOf(record(CORPUS, Map.of("threat", "none"), Map.of())))
        .isEqualTo("none_must_be_low");
  }

  @Test
  void theMapCannotNameACategoryTheCorpusDoesNotHave() {
    assertThat(violationOf(record(CORPUS, Map.of("unknown", "INSULT"), Map.of())))
        .isEqualTo("category_map_unknown_category");
  }

  @Test
  void theProviderMapCannotContradictTheCorpus() {
    Map<String, Map<String, ModerationSeverity>> safeguard =
        Map.of("llama-guard", Map.of("insult", ModerationSeverity.ALTA));

    assertThat(violationOf(record(CORPUS, MAP, safeguard)))
        .isEqualTo("provider_category_mismatch");
  }
}
