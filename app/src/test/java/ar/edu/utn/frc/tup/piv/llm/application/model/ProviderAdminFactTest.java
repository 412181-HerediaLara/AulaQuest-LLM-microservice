package ar.edu.utn.frc.tup.piv.llm.application.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.application.model.ProviderAdminFact.Action;
import ar.edu.utn.frc.tup.piv.llm.application.model.ProviderAdminFact.Changes;
import ar.edu.utn.frc.tup.piv.llm.application.model.ProviderAdminFact.Subject;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Issue 511: el hecho auditado de una credencial de proveedor, que nunca lleva datos sensibles. */
class ProviderAdminFactTest {
  private static final UUID CREDENTIAL = UUID.randomUUID();
  private static final UUID ORGANIZATION = UUID.randomUUID();
  private static final CallerIdentity ACTOR = CallerIdentity.ofUser(UUID.randomUUID(), "req-1", null);
  private static final Instant AT = Instant.parse("2026-11-20T15:00:00Z");

  private static ProviderAdminFact fact(UUID id, Action action, String scope, UUID organization, Changes changes) {
    return new ProviderAdminFact(id, action, new Subject(CREDENTIAL, "Groq", "openai-compatible", scope, null,
        organization), ACTOR, AT, changes, null);
  }

  @Test
  void everyActionHasItsOwnAuditActionAndEventType() {
    assertThat(Action.values()).extracting(Action::auditAction).containsExactly(
        "provider-credential.created", "provider-credential.updated", "provider-credential.secret-rotated",
        "provider-credential.disabled", "provider-credential.funds-topped-up", "provider-credential.funds-set");
    assertThat(Action.values()).extracting(Action::eventType).containsExactly(
        "PROVIDER_CREDENTIAL_CREATED", "PROVIDER_CREDENTIAL_UPDATED", "PROVIDER_CREDENTIAL_SECRET_ROTATED",
        "PROVIDER_CREDENTIAL_DISABLED", "PROVIDER_CREDENTIAL_FUNDS_TOPPED_UP", "PROVIDER_CREDENTIAL_FUNDS_SET");
  }

  @Test
  void theEventIdIsStableForTheSameFactAndChangesWithTheFactOrTheAction() {
    UUID id = UUID.randomUUID();

    assertThat(fact(id, Action.CREATED, "GLOBAL", ORGANIZATION, null).eventId())
        .isEqualTo(fact(id, Action.CREATED, "GLOBAL", ORGANIZATION, null).eventId())
        .isNotEqualTo(fact(id, Action.DISABLED, "GLOBAL", ORGANIZATION, null).eventId())
        .isNotEqualTo(fact(UUID.randomUUID(), Action.CREATED, "GLOBAL", ORGANIZATION, null).eventId())
        .isNotEqualTo(id);
  }

  @Test
  void onlyOrganizationAndCourseKeysWithAnOrganizationArePublished() {
    UUID id = UUID.randomUUID();

    assertThat(fact(id, Action.CREATED, "GLOBAL", ORGANIZATION, null).publishable()).isTrue();
    assertThat(fact(id, Action.CREATED, "COURSE", ORGANIZATION, null).publishable()).isTrue();
    assertThat(fact(id, Action.CREATED, "USER", ORGANIZATION, null).publishable()).isFalse();
    assertThat(fact(id, Action.CREATED, "STUDENT", ORGANIZATION, null).publishable()).isFalse();
    assertThat(fact(id, Action.CREATED, "GLOBAL", null, null).publishable()).isFalse();
  }

  @Test
  void anEditReportsTheOldAndNewNameAndOnlyTheNamesOfTheChangedConfigurationKeys() {
    var changes = Changes.between(
        "Groq", Map.of("baseUrl", "https://user:secreto@a.example/v1", "region", "us", "old", "x"),
        "Groq tutor", Map.of("baseUrl", "https://b.example/v1?key=tok-123", "region", "us", "timeout", "30"));

    assertThat(changes.none()).isFalse();
    assertThat(changes.nameBefore()).isEqualTo("Groq");
    assertThat(changes.nameAfter()).isEqualTo("Groq tutor");
    assertThat(changes.configurationKeys()).containsExactly("baseUrl", "old", "timeout");

    var details = fact(UUID.randomUUID(), Action.UPDATED, "GLOBAL", ORGANIZATION, changes).auditDetails();
    assertThat(details).containsEntry("display_name_before", "Groq").containsEntry("display_name", "Groq")
        .containsEntry("configuration_keys", List.of("baseUrl", "old", "timeout"));
    assertThat(details.toString() + changes).doesNotContain("secreto").doesNotContain("tok-123")
        .doesNotContain("example");
  }

  @Test
  void anEditThatChangesNothingIsNotAChange() {
    var same = Changes.between("Groq", Map.of("baseUrl", "u"), "Groq", Map.of("baseUrl", "u"));
    var onlyConfiguration = Changes.between("Groq", Map.of("baseUrl", "u"), "Groq", Map.of("baseUrl", "v"));

    assertThat(same.none()).isTrue();
    assertThat(same.nameBefore()).isNull();
    assertThat(onlyConfiguration.none()).isFalse();
    assertThat(onlyConfiguration.nameAfter()).isNull();
    assertThat(fact(UUID.randomUUID(), Action.UPDATED, "GLOBAL", ORGANIZATION, onlyConfiguration).auditDetails())
        .doesNotContainKey("display_name_before").containsEntry("configuration_keys", List.of("baseUrl"));
  }

  @Test
  void theChangedKeysAreCopiedSoTheFactCannotBeAlteredLater() {
    var keys = new ArrayList<>(List.of("baseUrl"));
    var changes = new Changes(null, null, keys);

    keys.add("apiKey");

    assertThat(changes.configurationKeys()).containsExactly("baseUrl");
  }

  @Test
  void aFactWithoutChangesAuditsOnlyWhatIdentifiesTheCredential() {
    assertThat(fact(UUID.randomUUID(), Action.SECRET_ROTATED, "GLOBAL", ORGANIZATION, null).auditDetails())
        .containsOnlyKeys("provider_key", "display_name", "scope")
        .containsEntry("provider_key", "openai-compatible").containsEntry("scope", "GLOBAL");
  }

  @Test
  void whatIdentifiesTheFactIsMandatory() {
    var subject = new Subject(CREDENTIAL, "Groq", "openai-compatible", "GLOBAL", null, ORGANIZATION);
    UUID id = UUID.randomUUID();

    assertThatThrownBy(() -> new ProviderAdminFact(null, Action.CREATED, subject, ACTOR, AT, null, null))
        .isInstanceOf(NullPointerException.class).hasMessage("id");
    assertThatThrownBy(() -> new ProviderAdminFact(id, null, subject, ACTOR, AT, null, null))
        .isInstanceOf(NullPointerException.class).hasMessage("action");
    assertThatThrownBy(() -> new ProviderAdminFact(id, Action.CREATED, null, ACTOR, AT, null, null))
        .isInstanceOf(NullPointerException.class).hasMessage("credential");
    assertThatThrownBy(() -> new ProviderAdminFact(id, Action.CREATED, subject, null, AT, null, null))
        .isInstanceOf(NullPointerException.class).hasMessage("actor");
    assertThatThrownBy(() -> new ProviderAdminFact(id, Action.CREATED, subject, ACTOR, null, null, null))
        .isInstanceOf(NullPointerException.class).hasMessage("occurredAt");
  }
}
