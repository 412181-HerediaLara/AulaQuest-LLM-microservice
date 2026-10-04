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
 * migration (V54 included): idempotency, PENDING replacement, immutability, restart and "no student text".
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
                ModerationDecision.verdict(key, "omni-moderation", 90L, "hash-" + key, ModerationSeverity.BAJA),
                "curso-42", "student", null);

        assertThat(stored.getIncidentId()).isNotNull();
        assertThat(repository.findLatestByKey(key)).get()
                .satisfies(d -> assertThat(d.getIncidentId()).isEqualTo(stored.getIncidentId()));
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

    // The v1.1 path the endpoint still uses must keep working on the V54 schema.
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
}
