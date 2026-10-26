package ar.edu.utn.frc.tup.piv.llm.it;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecision;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecisionEnum;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationSeverity;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationDecisionRepositoryPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.persistence.ModerationDecisionJdbcRepository;
import com.zaxxer.hikari.HikariDataSource;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

/**
 * EP-08 / H02-03 — the append-only decision repository (H02-02) against a real Postgres with every Flyway
 * migration (V60 included): idempotency, PENDING replacement, immutability, restart and "no student text".
 */
class ModerationDecisionRepositoryIT extends AbstractIntegrationIT {

    private static final String CANDIDATE = "sos un pelotudo";

    @Autowired ModerationDecisionJdbcRepository repository;

    private static ModerationDecision decision(String key, ModerationDecisionEnum verdict, String severity) {
        return new ModerationDecision(key, verdict, new ModerationDecision.ClassifierRun("CONTEXTUAL_BLOCK", "omni-moderation", 90L), null, "hash-" + key, verdict == ModerationDecisionEnum.PENDING ? "CONTEXTUAL_UNAVAILABLE" : null).withSeverity(severity);
    }

    private int rows(String key) {
        return jdbc.queryForObject("SELECT count(*) FROM llm.moderation_decisions WHERE message_id = ?", Integer.class, key);
    }

    private UUID firstRowId(String key) {
        return jdbc.queryForObject(
                "SELECT id FROM llm.moderation_decisions WHERE message_id = ? AND supersedes_id IS NULL", UUID.class, key);
    }

    // Sc. 1 — Retry
    @Test
    void retryWithTheSameKeyKeepsASingleRowAndReturnsTheSameDecision() {
        String key = "it-h0203-retry-" + UUID.randomUUID();

        ModerationDecision first = repository.insertIfAbsent(decision(key, ModerationDecisionEnum.BLOCK, "MEDIA"), "curso-42", "student", CANDIDATE);
        ModerationDecision retry = repository.insertIfAbsent(decision(key, ModerationDecisionEnum.ALLOW, "BAJA"), "curso-42", "student", CANDIDATE);

        assertThat(rows(key)).isEqualTo(1);
        assertThat(retry.getDecision()).isEqualTo(first.getDecision()).isEqualTo(ModerationDecisionEnum.BLOCK);
        assertThat(retry.getSeverity()).isEqualTo("MEDIA");
    }

    // Contract 1.2.0: an idempotent retry of an ALLOW returns the same decision_id it got the first time.
    @Test
    void allowKeepsItsDecisionIdWhenReadBack() {
        String key = "it-h0203-allow-id-" + UUID.randomUUID();

        ModerationDecision stored = repository.insertIfAbsent(
                ModerationDecision.verdict(key, "omni-moderation", 90L, "hash-" + key, new ModerationDecision.Outcome(ModerationSeverity.BAJA, null)),
                "curso-42", "student", null);

        assertThat(stored.getIncidentId()).isNotNull();
        assertThat(repository.findLatestByKey(key)).get()
                .satisfies(d -> assertThat(d.getIncidentId()).isEqualTo(stored.getIncidentId()));
    }

    // Curso sin IA vs UNKNOWN: el motivo de degradación queda persistido y se lee de vuelta.
    @Test
    void degradationReasonForACourseWithoutAiSurvivesTheRoundTrip() {
        String key = "it-no-ai-reason-" + UUID.randomUUID();
        ModerationDecision decision = ModerationDecision.verdict(
                        key, "deterministic", 0L, "hash-" + key,
                        new ModerationDecision.Outcome(ModerationSeverity.BAJA, null))
                .withDegradationReason("NO_AI");

        repository.insertIfAbsent(decision, "curso-42", "student", CANDIDATE);

        assertThat(repository.findLatestByKey(key)).get()
                .satisfies(stored -> assertThat(stored.getDegradationReason()).isEqualTo("NO_AI"));
    }

    @Test
    void degradationReasonForAnUnknownCourseSurvivesTheRoundTrip() {
        String key = "it-unknown-reason-" + UUID.randomUUID();
        ModerationDecision decision = ModerationDecision.verdict(
                        key, "deterministic", 0L, "hash-" + key,
                        new ModerationDecision.Outcome(ModerationSeverity.BAJA, null))
                .withDegradationReason("UNKNOWN");

        repository.insertIfAbsent(decision, "curso-42", "student", CANDIDATE);

        assertThat(repository.findLatestByKey(key)).get()
                .satisfies(stored -> assertThat(stored.getDegradationReason()).isEqualTo("UNKNOWN"));
    }

    // Contract §5.3: a chat reversal points at the public decision_id of the final decision.
    @Test
    void findsADecisionByItsPublicDecisionId() {
        String key = "it-reversal-" + UUID.randomUUID();
        ModerationDecision stored = repository.insertIfAbsent(
                decision(key, ModerationDecisionEnum.BLOCK, "ALTA"), "curso-42", "student", null);

        assertThat(repository.findByDecisionId(stored.getIncidentId())).get()
                .satisfies(d -> {
                    assertThat(d.getMessageId()).isEqualTo(key);
                    assertThat(d.getDecision()).isEqualTo(ModerationDecisionEnum.BLOCK);
                    assertThat(d.getSeverity()).isEqualTo("ALTA");
                    assertThat(d.getClassifierUsed()).isEqualTo("omni-moderation");
                });
        assertThat(repository.findByDecisionId(UUID.randomUUID())).isEmpty();
    }

    // Sc. 2 — Replacing PENDING
    @Test
    void finalDecisionOfAPendingIsANewRowAndTheKeyReturnsIt() {
        String key = "it-h0203-pending-" + UUID.randomUUID();
        repository.insertIfAbsent(decision(key, ModerationDecisionEnum.PENDING, null), "curso-42", "student", CANDIDATE);
        UUID pendingId = firstRowId(key);

        repository.insertSuperseding(key, decision(key, ModerationDecisionEnum.BLOCK, "MEDIA"), "curso-42", "student", CANDIDATE);

        assertThat(rows(key)).isEqualTo(2);
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM llm.moderation_decisions WHERE message_id = ? AND supersedes_id = ?",
                Integer.class, key, pendingId)).isEqualTo(1);
        assertThat(repository.findLatestByKey(key)).get()
                .satisfies(latest -> {
                    assertThat(latest.getDecision()).isEqualTo(ModerationDecisionEnum.BLOCK);
                    assertThat(latest.getSeverity()).isEqualTo("MEDIA");
                });
        // A retry after the re-moderation still gets the final verdict, not PENDING (H-8e).
        assertThat(repository.insertIfAbsent(decision(key, ModerationDecisionEnum.PENDING, null), "curso-42", "student", CANDIDATE)
                .getDecision()).isEqualTo(ModerationDecisionEnum.BLOCK);
        assertThat(rows(key)).isEqualTo(2);
    }

    @Test
    void supersedingAnAlreadyResolvedKeyCreatesNoThirdRow() {
        String key = "it-h0203-twice-" + UUID.randomUUID();
        repository.insertIfAbsent(decision(key, ModerationDecisionEnum.PENDING, null), "curso-42", "student", CANDIDATE);
        repository.insertSuperseding(key, decision(key, ModerationDecisionEnum.BLOCK, "MEDIA"), "curso-42", "student", CANDIDATE);

        ModerationDecision again = repository.insertSuperseding(key, decision(key, ModerationDecisionEnum.ALLOW, "BAJA"), "curso-42", "student", CANDIDATE);

        assertThat(rows(key)).isEqualTo(2);
        assertThat(again.getDecision()).isEqualTo(ModerationDecisionEnum.BLOCK);
        assertThat(again.getSeverity()).isEqualTo("MEDIA");
    }

    @Test
    void lookupByKeyStillWorksOnceThereAreTwoRows() {
        String key = "it-h0203-lookup-" + UUID.randomUUID();
        repository.insertIfAbsent(decision(key, ModerationDecisionEnum.PENDING, null), "curso-42", "student", CANDIDATE);
        repository.insertSuperseding(key, decision(key, ModerationDecisionEnum.ALLOW, "BAJA"), "curso-42", "student", CANDIDATE);

        assertThatCode(() -> repository.findByMessageId(key)).doesNotThrowAnyException();
    }

    // Sc. 3 — Edit (must fail): the port offers no way to change a stored decision.
    @Test
    void thePortHasNoUpdateOrDeleteOperation() {
        List<String> writes = Arrays.stream(ModerationDecisionRepositoryPort.class.getMethods())
                .map(Method::getName)
                .filter(name -> name.startsWith("update") || name.startsWith("delete") || name.startsWith("remove"))
                .toList();

        assertThat(writes).isEmpty();
    }

    // CA5 — survives a restart: a brand-new connection pool reads what was written.
    @Test
    void decisionSurvivesANewConnectionPool() {
        String key = "it-h0203-restart-" + UUID.randomUUID();
        repository.insertIfAbsent(decision(key, ModerationDecisionEnum.BLOCK, "ALTA"), "curso-42", "student", CANDIDATE);

        HikariDataSource live = (HikariDataSource) jdbc.getDataSource();
        DriverManagerDataSource fresh = new DriverManagerDataSource(live.getJdbcUrl(), live.getUsername(), live.getPassword());
        ModerationDecisionJdbcRepository afterRestart = new ModerationDecisionJdbcRepository(new JdbcTemplate(fresh));

        assertThat(afterRestart.findLatestByKey(key)).get()
                .satisfies(d -> assertThat(d.getSeverity()).isEqualTo("ALTA"));
    }

    // CA1 / CA4 — never the student's text (E-7), at any level.
    @Test
    void noDecisionStoresTheCandidateText() {
        String key = "it-h0203-notext-" + UUID.randomUUID();
        repository.insertIfAbsent(decision(key, ModerationDecisionEnum.PENDING, null), "curso-42", "student", CANDIDATE);
        repository.insertSuperseding(key, decision(key, ModerationDecisionEnum.BLOCK, "ALTA"), "curso-42", "student", CANDIDATE);

        List<Map<String, Object>> stored = jdbc.queryForList(
                "SELECT message_text FROM llm.moderation_decisions WHERE message_id = ?", key);

        assertThat(stored).hasSize(2).allSatisfy(row -> {
            assertThat(row.get("message_text")).as("message_text").isNull();
        });
    }

    // The v1.1 path the endpoint still uses must keep working on the V60 schema.
    @Test
    void legacySaveStillWorksOnTheV43Schema() {
        String key = "it-h0203-legacy-" + UUID.randomUUID();

        assertThatCode(() -> repository.save(decision(key, ModerationDecisionEnum.ALLOW, null), "curso-42", "student", "hola"))
                .doesNotThrowAnyException();
        assertThat(rows(key)).isEqualTo(1);
    }

    /** Un veredicto v1.1 (sin severidad) se reemplaza por una fila nueva; la vigente es la nueva. */
    @Test
    void replaceLatestSupersedesALegacyVerdict() {
        String key = "it-replace-" + UUID.randomUUID();
        repository.save(new ModerationDecision(key, ModerationDecisionEnum.ALLOW,
                new ModerationDecision.ClassifierRun("CLEAN", "det", 3), null, "1a2b3c4d"), "curso-42", "student", null);

        ModerationDecision replaced = repository.replaceLatest(decision(key, ModerationDecisionEnum.BLOCK, "ALTA"), "curso-42", "student", null);

        assertThat(replaced.getSeverity()).isEqualTo("ALTA");
        assertThat(rows(key)).isEqualTo(2);
        assertThat(repository.findLatestByKey(key).orElseThrow().getDecision()).isEqualTo(ModerationDecisionEnum.BLOCK);
    }

    // V74 — the public category is stored so that an idempotent retry answers the same BLOCK with its category.
    @Test
    void blockKeepsItsCategoryWhenReadBackAndOnAnIdempotentRetry() {
        String key = "it-v74-category-" + UUID.randomUUID();
        ModerationDecision block = ModerationDecision.verdict(
                key, "omni-moderation", 90L, "hash-" + key, new ModerationDecision.Outcome(ModerationSeverity.ALTA, ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationCategory.THREAT));

        ModerationDecision first = repository.insertIfAbsent(block, "cohorte-7", null, null);
        ModerationDecision retry = repository.insertIfAbsent(block, "cohorte-7", null, null);

        assertThat(first.getCategory()).isEqualTo("THREAT");
        assertThat(retry.getCategory()).isEqualTo("THREAT");
        assertThat(repository.findLatestByKey(key)).get().satisfies(d -> {
            assertThat(d.getSeverity()).isEqualTo("ALTA");
            assertThat(d.getCategory()).isEqualTo("THREAT");
        });
        assertThat(rows(key)).isEqualTo(1);
    }

    /** An ALLOW is stored without a category: the column stays null. */
    @Test
    void allowIsStoredWithoutACategory() {
        String key = "it-v74-allow-" + UUID.randomUUID();

        repository.insertIfAbsent(ModerationDecision.verdict(key, "omni-moderation", 90L, "hash-" + key, new ModerationDecision.Outcome(ModerationSeverity.BAJA, ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationCategory.THREAT)), "cohorte-7", null, null);

        assertThat(jdbc.queryForObject("SELECT category FROM llm.moderation_decisions WHERE message_id = ?", String.class, key)).isNull();
    }

    /** The final decision that replaces a PENDING carries its category too (the deferred verdict path). */
    @Test
    void theSupersedingFinalDecisionKeepsItsCategory() {
        String key = "it-v74-superseding-" + UUID.randomUUID();
        repository.insertIfAbsent(decision(key, ModerationDecisionEnum.PENDING, null), "cohorte-7", null, null);

        ModerationDecision finalDecision = repository.insertSuperseding(key, ModerationDecision.verdict(
                key, "omni-moderation", 90L, "hash-" + key, new ModerationDecision.Outcome(ModerationSeverity.MEDIA, ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationCategory.OFFENSIVE)), "cohorte-7", null, null);

        assertThat(finalDecision.getCategory()).isEqualTo("OFFENSIVE");
        assertThat(repository.findLatestByKey(key)).get().satisfies(d -> assertThat(d.getCategory()).isEqualTo("OFFENSIVE"));
        assertThat(rows(key)).isEqualTo(2);
    }

    /** Rows saved before V74 have no category: they read back as null, nothing is made up. */
    @Test
    void rowsWithoutACategoryReadBackAsNull() {
        String key = "it-v74-legacy-" + UUID.randomUUID();
        repository.insertIfAbsent(decision(key, ModerationDecisionEnum.BLOCK, "MEDIA"), "cohorte-7", null, null);

        assertThat(repository.findLatestByKey(key)).get().satisfies(d -> assertThat(d.getCategory()).isNull());
    }

    /** The CHECK of V74 refuses a value that is not one of the seven public categories. */
    @Test
    void theDatabaseRefusesAnUnknownCategory() {
        String key = "it-v74-check-" + UUID.randomUUID();
        repository.insertIfAbsent(decision(key, ModerationDecisionEnum.BLOCK, "MEDIA"), "cohorte-7", null, null);

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> jdbc.update(
                "UPDATE llm.moderation_decisions SET category = 'NOPE' WHERE message_id = ?", key))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
    }
}
