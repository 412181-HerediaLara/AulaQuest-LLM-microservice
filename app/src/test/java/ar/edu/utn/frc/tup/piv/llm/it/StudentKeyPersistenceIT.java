package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.AssistantTurnCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AssistantTurnCredentialPort.TurnCredential;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseStudentKeyPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseStudentKeyPolicyPort.PinnedModel;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseStudentKeyPolicyPort.Policy;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort.LocalSecret;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentAssistantKeyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentAssistantKeyPort.NewCredential;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentAssistantKeyPort.NewKey;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;

/** El esquema de la key del alumno (V248, V249, V253) y los puertos que usa el asistente: qué filas acepta
 * la base y qué key, política y credencial de turno devuelven los repositorios. Sin transacción de
 * test: cada rechazo de la base tiene que verse de verdad. */
class StudentKeyPersistenceIT extends AbstractIntegrationIT {
  private static final Instant NOW = Instant.parse("2026-11-12T10:00:00Z");

  @Autowired private StudentAssistantKeyPort keys;
  @Autowired private CourseStudentKeyPolicyPort policies;
  @Autowired private AssistantTurnCredentialPort turns;
  @Autowired private ProviderCredentialPort credentials;

  private final UUID student = UUID.randomUUID();
  private final UUID course = UUID.randomUUID();

  @AfterEach
  void clean() {
    jdbc.update("delete from llm.assistant_turn_credential where student_id = ?", student);
    jdbc.update("delete from llm.student_assistant_key where student_id = ?", student);
    jdbc.update("delete from llm.course_student_key_policy where course_cohort_id = ?", course);
    jdbc.update("delete from llm.provider_credentials where owner_user_id = ?", student);
    jdbc.update("delete from llm.student_key_action_count where student_id = ?", student);
  }

  private void insertCredential(String scope, UUID owner, UUID cohort, UUID organization) {
    jdbc.update("insert into llm.provider_credentials (id, provider_key, display_name, public_configuration,"
        + " secret_mask, created_by_user_id, state, scope, secret_source, secret_ref, secret_version,"
        + " course_cohort_id, owner_user_id, organization_id) values (?, 'gemini', ?, '{}'::jsonb, 'x', ?, 'ACTIVE',"
        + " ?::llm.provider_credential_scope, 'VAULT', 'tpi/it/x', 1, ?, ?, ?)",
        UUID.randomUUID(), "Credencial " + UUID.randomUUID(), student, scope, cohort, owner, organization);
  }

  private UUID addKey(String provider, UUID organization) {
    var encrypted = crypto.encrypt("{}");
    UUID credential = UUID.randomUUID();
    keys.insert(new NewKey(UUID.randomUUID(), organization, student, provider, new NewCredential(credential,
        "gemini".equals(provider) ? "gemini" : "openai-compatible", "Asistente", Map.of(),
        new LocalSecret(encrypted.value(), encrypted.nonce()), "abcd••••wxyz"), "byok-v1", NOW));
    return credential;
  }

  @Test
  void aStudentCredentialNeedsAnOwnerNoCourseAndAnOrganization() {
    insertCredential("STUDENT", student, null, TestOrganization.ID);

    assertThatThrownBy(() -> insertCredential("STUDENT", null, null, TestOrganization.ID))
        .isInstanceOf(DataIntegrityViolationException.class);
    assertThatThrownBy(() -> insertCredential("STUDENT", student, course, TestOrganization.ID))
        .isInstanceOf(DataIntegrityViolationException.class);
    assertThatThrownBy(() -> insertCredential("STUDENT", student, null, null))
        .isInstanceOf(DataIntegrityViolationException.class);
    assertThat(jdbc.queryForObject("select count(*) from llm.provider_credentials where owner_user_id = ?",
        Integer.class, student)).isEqualTo(1);
  }

  @Test
  void theOtherScopesKeepTheirRules() {
    insertCredential("USER", student, null, TestOrganization.ID);

    assertThatThrownBy(() -> insertCredential("USER", null, null, TestOrganization.ID))
        .isInstanceOf(DataIntegrityViolationException.class);
    assertThatThrownBy(() -> insertCredential("GLOBAL", student, null, TestOrganization.ID))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  void aKeyIsUniquePerOrganizationStudentAndProviderAndHasAKnownStatus() {
    addKey("openai", TestOrganization.ID);

    assertThatThrownBy(() -> addKey("openai", TestOrganization.ID)).isInstanceOf(DataIntegrityViolationException.class);
    addKey("gemini", TestOrganization.ID);
    assertThatThrownBy(() -> jdbc.update("update llm.student_assistant_key set status = 'BROKEN' where student_id = ?",
        student)).isInstanceOf(DataIntegrityViolationException.class);
    assertThatThrownBy(() -> jdbc.update("update llm.student_assistant_key set organization_id = null"
        + " where student_id = ?", student)).isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  void theUsableKeyIsTheActiveOneOfTheAcceptedProvidersInTheSameOrganization() {
    UUID openai = addKey("openai", TestOrganization.ID);
    UUID gemini = addKey("gemini", TestOrganization.ID);
    Instant before = NOW.minus(Duration.ofHours(1));

    assertThat(keys.findUsable(TestOrganization.ID, student, List.of("gemini"), before))
        .hasValueSatisfying(key -> assertThat(key.credentialId()).isEqualTo(gemini));
    assertThat(keys.findUsable(TestOrganization.ID, student, List.of("openai"), before))
        .hasValueSatisfying(key -> {
          assertThat(key.credentialId()).isEqualTo(openai);
          assertThat(key.providerKey()).isEqualTo("openai-compatible");
        });
    assertThat(keys.findUsable(UUID.randomUUID(), student, List.of("openai", "gemini"), before)).isEmpty();
    assertThat(keys.findUsable(TestOrganization.ID, UUID.randomUUID(), List.of("openai"), before)).isEmpty();
    assertThat(keys.findUsable(TestOrganization.ID, student, List.of(), before)).isEmpty();
  }

  @Test
  void aFailingKeyIsUsableOnlyAfterAQuotaCooldown() {
    UUID openai = addKey("openai", TestOrganization.ID);
    UUID gemini = addKey("gemini", TestOrganization.ID);
    keys.markFailing(openai, "STUDENT_KEY_QUOTA", NOW);
    keys.markFailing(gemini, "STUDENT_KEY_INVALID", NOW);

    assertThat(keys.findUsable(TestOrganization.ID, student, List.of("openai", "gemini"), NOW.minusSeconds(1)))
        .isEmpty();
    assertThat(keys.findUsable(TestOrganization.ID, student, List.of("openai", "gemini"), NOW.plusSeconds(1)))
        .hasValueSatisfying(key -> assertThat(key.credentialId()).isEqualTo(openai));
    keys.markActive(gemini);
    keys.touchLastUsed(gemini, NOW);
    assertThat(keys.findUsable(TestOrganization.ID, student, List.of("gemini"), NOW.minusSeconds(1)))
        .hasValueSatisfying(key -> assertThat(key.credentialId()).isEqualTo(gemini));
    assertThat(keys.find(TestOrganization.ID, student, "gemini")).hasValueSatisfying(key -> {
      assertThat(key.status()).isEqualTo("ACTIVE");
      assertThat(key.lastFailureReason()).isNull();
      assertThat(key.lastUsedAt()).isEqualTo(NOW);
    });
  }

  @Test
  void theCredentialOfAStudentKeyReportsTheStudentScope() {
    UUID credential = addKey("openai", TestOrganization.ID);

    var stored = credentials.get(credential).orElseThrow();

    assertThat(stored.scopeName()).isEqualTo("STUDENT");
    assertThat(stored.ownerUserId()).isEqualTo(student);
    assertThat(stored.courseCohortId()).isNull();
    assertThat(stored.organizationId()).isEqualTo(TestOrganization.ID);
  }

  @Test
  void theModelsOfAPolicyAreOnePerProviderAndGoWithThePolicy() {
    ownCourse(course);
    UUID deployment = UUID.randomUUID();
    policies.save(new Policy(TestOrganization.ID, course, "STUDENT_ONLY", "SYSTEM_ONLY",
        List.of(new PinnedModel("gemini", deployment, "gemini-2.5-flash")), student, NOW,
        List.of(new CourseStudentKeyPolicyPort.FunctionPin("gemini", CourseStudentKeyPolicyPort.CODE_AGENT,
            deployment, "gemini-2.5-flash"))));

    assertThat(policies.find(TestOrganization.ID, course)).hasValueSatisfying(policy -> {
      assertThat(policy.practiceMode()).isEqualTo("STUDENT_ONLY");
      assertThat(policy.models()).containsExactly(new PinnedModel("gemini", deployment, "gemini-2.5-flash"));
    });
    assertThat(policies.find(UUID.randomUUID(), course)).isEmpty();
    assertThatThrownBy(() -> jdbc.update("update llm.course_student_key_policy set assessment_mode = 'STUDENT_ONLY'"
        + " where course_cohort_id = ?", course)).isInstanceOf(DataIntegrityViolationException.class);
    assertThat(policies.delete(TestOrganization.ID, course)).isTrue();
    assertThat(policies.delete(TestOrganization.ID, course)).isFalse();
    assertThat(jdbc.queryForObject("select count(*) from llm.course_student_key_model where course_cohort_id = ?",
        Integer.class, course)).isZero();
  }

  @Test
  void theCredentialOfATurnIsFixedByTheFirstWriter() {
    var first = new TurnCredential(TestOrganization.ID, "turn-1", student, course, "STUDENT", UUID.randomUUID(),
        "openai", "gpt-4.1-mini", null, NOW,
        null, null, null, null, null);
    var second = new TurnCredential(TestOrganization.ID, "turn-1", student, course, "SYSTEM", null, null, null,
        UUID.randomUUID(), NOW, null, null, null, null, null);

    assertThat(turns.find(TestOrganization.ID, student, "turn-1")).isEmpty();
    assertThat(turns.insertIfAbsent(first)).isTrue();
    assertThat(turns.insertIfAbsent(second)).isFalse();

    assertThat(turns.find(TestOrganization.ID, student, "turn-1")).contains(first);
    assertThat(turns.find(UUID.randomUUID(), student, "turn-1")).isEmpty();
    assertThat(turns.find(TestOrganization.ID, UUID.randomUUID(), "turn-1")).isEmpty();
  }

  private Map<String, Object> row(String provider) {
    return jdbc.queryForMap("select priority, status, consecutive_failures, secret_version, suspended_at"
        + " from llm.student_assistant_key where student_id = ? and provider = ?", student, provider);
  }

  @Test
  void theKeysTakeThePrioritiesInTheOrderTheyAreStoredAndThePriorityIsUnique() {
    addKey("gemini", TestOrganization.ID);
    addKey("openai", TestOrganization.ID);

    assertThat(keys.list(TestOrganization.ID, student)).extracting(key -> key.provider() + key.priority())
        .containsExactly("gemini1", "openai2");
    assertThatThrownBy(() -> jdbc.update("update llm.student_assistant_key set priority = 1 where student_id = ?"
        + " and provider = 'openai'", student)).isInstanceOf(DataIntegrityViolationException.class);
    assertThatThrownBy(() -> jdbc.update("update llm.student_assistant_key set consecutive_failures = -1"
        + " where student_id = ?", student)).isInstanceOf(DataIntegrityViolationException.class);
    jdbc.update("update llm.student_assistant_key set status = 'SUSPENDED' where student_id = ?"
        + " and provider = 'openai'", student);
    assertThat(row("openai")).containsEntry("status", "SUSPENDED").containsEntry("secret_version", 1);
  }

  @Test
  void theFifthFailureInARowSuspendsTheKeyInTheSameStatementAndItStaysSuspended() {
    UUID credential = addKey("openai", TestOrganization.ID);

    for (int failure = 1; failure <= 4; failure++) {
      keys.recordFailure(credential, "STUDENT_KEY_FAILED", NOW);
    }
    assertThat(row("openai")).containsEntry("status", "ACTIVE").containsEntry("consecutive_failures", 4)
        .containsEntry("suspended_at", null);
    keys.recordFailure(credential, "STUDENT_KEY_FAILED", NOW);

    assertThat(row("openai")).containsEntry("status", "SUSPENDED").containsEntry("consecutive_failures", 5);
    assertThat(jdbc.queryForObject("select suspended_at from llm.student_assistant_key where student_id = ?",
        java.sql.Timestamp.class, student).toInstant()).isEqualTo(NOW);
    keys.markFailing(credential, "STUDENT_KEY_QUOTA", NOW.plusSeconds(60));
    keys.recordFailure(credential, "STUDENT_KEY_FAILED", NOW.plusSeconds(120));
    assertThat(row("openai")).containsEntry("status", "SUSPENDED").containsEntry("consecutive_failures", 7);
    assertThat(jdbc.queryForObject("select suspended_at from llm.student_assistant_key where student_id = ?",
        java.sql.Timestamp.class, student).toInstant()).isEqualTo(NOW);
    assertThat(keys.findUsable(TestOrganization.ID, student, List.of("openai"), NOW.plusSeconds(3600))).isEmpty();
  }

  @Test
  void aFailingKeySuspendsAtTheFifthFailureAndAGenericFailureKeepsItFailing() {
    UUID credential = addKey("openai", TestOrganization.ID);

    keys.markFailing(credential, "STUDENT_KEY_QUOTA", NOW);
    keys.recordFailure(credential, "STUDENT_KEY_FAILED", NOW);
    assertThat(row("openai")).containsEntry("status", "FAILING").containsEntry("consecutive_failures", 2);
    for (int failure = 3; failure <= 5; failure++) {
      keys.markFailing(credential, "STUDENT_KEY_QUOTA", NOW);
    }

    assertThat(row("openai")).containsEntry("status", "SUSPENDED").containsEntry("consecutive_failures", 5);
    assertThat(keys.statusesOf(TestOrganization.ID, List.of(student))).extracting(key -> key.status())
        .containsExactly("SUSPENDED");
  }

  @Test
  void aSuccessfulUseOrTestAndARotationBringTheKeyBackToActiveAtZero() {
    UUID credential = addKey("openai", TestOrganization.ID);
    UUID keyId = keys.find(TestOrganization.ID, student, "openai").orElseThrow().id();
    for (int failure = 1; failure <= 5; failure++) {
      keys.recordFailure(credential, "STUDENT_KEY_FAILED", NOW);
    }

    keys.markActive(credential);
    assertThat(row("openai")).containsEntry("status", "ACTIVE").containsEntry("consecutive_failures", 0)
        .containsEntry("suspended_at", null);
    for (int failure = 1; failure <= 5; failure++) {
      keys.markFailing(credential, "STUDENT_KEY_INVALID", NOW);
    }
    assertThat(row("openai")).containsEntry("status", "SUSPENDED");
    keys.markRotated(keyId, "byok-v1", NOW.plusSeconds(5));

    assertThat(row("openai")).containsEntry("status", "ACTIVE").containsEntry("consecutive_failures", 0)
        .containsEntry("secret_version", 2).containsEntry("suspended_at", null);
    keys.markRotated(keyId, "byok-v1", NOW.plusSeconds(10));
    assertThat(keys.find(TestOrganization.ID, student, "openai")).hasValueSatisfying(key -> {
      assertThat(key.secretVersion()).isEqualTo(3);
      assertThat(key.consecutiveFailures()).isZero();
      assertThat(key.suspendedAt()).isNull();
    });
  }

  @Test
  void deletingThePrimaryPromotesTheBackupAndReorderingSwapsThemWithoutTouchingTheKeys() {
    UUID openai = addKey("openai", TestOrganization.ID);
    addKey("gemini", TestOrganization.ID);

    keys.reorder(TestOrganization.ID, student, List.of("gemini", "openai"));
    assertThat(keys.list(TestOrganization.ID, student)).extracting(key -> key.provider() + key.priority())
        .containsExactly("gemini1", "openai2");
    assertThat(keys.find(TestOrganization.ID, student, "openai").orElseThrow().credentialId()).isEqualTo(openai);
    keys.reorder(TestOrganization.ID, student, List.of("openai"));
    assertThat(keys.list(TestOrganization.ID, student)).extracting(key -> key.provider() + key.priority())
        .containsExactly("openai1", "gemini2");
    assertThat(keys.delete(keys.find(TestOrganization.ID, student, "openai").orElseThrow().id())).isTrue();

    assertThat(keys.list(TestOrganization.ID, student)).extracting(key -> key.provider() + key.priority())
        .containsExactly("gemini1");
    assertThat(keys.delete(UUID.randomUUID())).isFalse();
  }

  @Test
  void theActionsAreCountedPerWindowAndNeverGoAboveTheLimit() {
    Instant window = Instant.parse("2026-11-12T10:00:00Z");

    for (int action = 1; action <= 3; action++) {
      assertThat(keys.consumeAction(TestOrganization.ID, student, "SAVE", window, 3)).isTrue();
    }
    assertThat(keys.consumeAction(TestOrganization.ID, student, "SAVE", window, 3)).isFalse();
    assertThat(keys.consumeAction(TestOrganization.ID, student, "CONNECTION_TEST", window, 3)).isTrue();
    assertThat(keys.consumeAction(TestOrganization.ID, UUID.randomUUID(), "SAVE", window, 3)).isTrue();
    assertThat(keys.consumeAction(TestOrganization.ID, student, "SAVE", window.plusSeconds(3600), 3)).isTrue();

    assertThat(jdbc.queryForObject("select count from llm.student_key_action_count where student_id = ?"
        + " and action = 'SAVE' and window_start = ?", Integer.class, student, java.sql.Timestamp.from(window)))
        .isEqualTo(3);
    assertThat(jdbc.queryForObject("select count(*) from llm.student_key_action_count where student_id = ?",
        Integer.class, student)).isEqualTo(3);
    assertThatThrownBy(() -> jdbc.update("update llm.student_key_action_count set action = 'OTHER' where student_id = ?",
        student)).isInstanceOf(DataIntegrityViolationException.class);
    assertThatThrownBy(() -> jdbc.update("update llm.student_key_action_count set count = -1 where student_id = ?",
        student)).isInstanceOf(DataIntegrityViolationException.class);
    keys.consumeAction(TestOrganization.ID, student, "SAVE", window.plusSeconds(2 * 3600 + 1), 3);
    assertThat(jdbc.queryForObject("select count(*) from llm.student_key_action_count where student_id = ?"
        + " and window_start < ?", Integer.class, student, java.sql.Timestamp.from(window.plusSeconds(3600))))
        .isZero();
  }
}
