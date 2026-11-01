package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;

import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.ModelInvocationService;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.ClosedAttempt;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;

class AttemptClosedEvaluationFlowIT extends AbstractIntegrationIT {
    @Autowired
    private JdbcTemplate jdbc;


    @Autowired
    private AttemptEvaluationService attemptEvaluationService;

    private UUID originalRubricId;

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM llm.event_outbox");
        originalRubricId = (UUID) ReflectionTestUtils.getField(attemptEvaluationService, "rubricVersionId");
        // Este IT prueba las rúbricas modulares, que en producción están apagadas por defecto.
        ReflectionTestUtils.setField(attemptEvaluationService, "modularRubricsEnabled", true);
    }

    @AfterEach
    void tearDown() {
        ReflectionTestUtils.setField(attemptEvaluationService, "rubricVersionId", originalRubricId);
        ReflectionTestUtils.setField(attemptEvaluationService, "modularRubricsEnabled", false);
    }

    @Test
    void withTheDefaultConfigurationAModularRubricIsDeferredAndNoScoreIsPublished() {
        ReflectionTestUtils.setField(attemptEvaluationService, "modularRubricsEnabled", false);
        UUID attemptId = UUID.randomUUID();
        UUID customRubricId = createCustomRubric("MODULAR_CUSTOM");
        addCustomDimension(customRubricId, "design", 60.0);
        addCustomDimension(customRubricId, "tests", 40.0);
        ReflectionTestUtils.setField(attemptEvaluationService, "rubricVersionId", customRubricId);

        triggerEvaluation(attemptId);

        Integer deferred = jdbc.queryForObject(
            "SELECT count(*) FROM llm.event_outbox WHERE event_type = 'SCORE_DEFERRED' AND message_key = ?"
                + " AND payload->>'reason' = 'RUBRIC_UNAVAILABLE'",
            Integer.class, attemptId.toString());
        Integer calculated = jdbc.queryForObject(
            "SELECT count(*) FROM llm.event_outbox WHERE event_type = 'SCORE_CALCULATED' AND message_key = ?",
            Integer.class, attemptId.toString());
        assertThat(deferred).isEqualTo(1);
        assertThat(calculated).isZero();
    }

    private void triggerEvaluation(UUID attemptId) {
        // Un chat con una consulta: un chat vacío cierra sin nota (SCORE_NOT_EVALUATED).
        var transcript = new ObjectMapper().createArrayNode();
        transcript.addObject().put("role", "student").put("content", "no entiendo mi recursión");
        attemptEvaluationService.evaluate(closedAttempt(attemptId, transcript));
    }

    private ClosedAttempt closedAttempt(UUID attemptId, com.fasterxml.jackson.databind.JsonNode transcript) {
        UUID course = UUID.randomUUID();
        ownCourse(course);
        return new ClosedAttempt(attemptId, course, UUID.randomUUID(), UUID.randomUUID(), transcript);
    }

    private int countOutbox(String eventType, UUID attemptId) {
        Integer count = jdbc.queryForObject(
            "SELECT count(*) FROM llm.event_outbox WHERE event_type = ? AND message_key = ?",
            Integer.class, eventType, attemptId.toString());
        return count == null ? 0 : count;
    }

    @Test
    void anEmptyChatIsClosedOnceWithoutGradeAndNothingIsStoredAsAnEvaluation() {
        UUID attemptId = UUID.randomUUID();
        var empty = new ObjectMapper().createArrayNode();

        var first = attemptEvaluationService.evaluate(closedAttempt(attemptId, empty));
        var second = attemptEvaluationService.evaluate(closedAttempt(attemptId, empty));

        assertThat(first).isEqualTo(AttemptEvaluationService.EvaluationOutcome.NOT_EVALUATED);
        assertThat(second).isEqualTo(AttemptEvaluationService.EvaluationOutcome.COMPLETED);
        assertThat(countOutbox("SCORE_NOT_EVALUATED", attemptId)).isEqualTo(1);
        assertThat(countOutbox("SCORE_CALCULATED", attemptId)).isZero();
        assertThat(countOutbox("SCORE_DEFERRED", attemptId)).isZero();
        String reason = jdbc.queryForObject(
            "SELECT payload->>'reason' FROM llm.event_outbox WHERE event_type = 'SCORE_NOT_EVALUATED'"
                + " AND message_key = ?", String.class, attemptId.toString());
        assertThat(reason).isEqualTo("NO_CHAT");
        Integer stored = jdbc.queryForObject(
            "SELECT count(*) FROM llm.published_evaluations WHERE attempt_id = ?",
            Integer.class, attemptId);
        assertThat(stored).isZero();
    }

    @Test
    void anAttemptWithOnlyUnavailableQuestionsClosesWithoutGradeAndAChatLaterIsNotEvaluated() {
        UUID attemptId = UUID.randomUUID();
        var unavailable = new ObjectMapper().createArrayNode();
        unavailable.addObject().put("role", "student").put("content", "hola").put("outcome", "unavailable");
        var withChat = new ObjectMapper().createArrayNode();
        withChat.addObject().put("role", "student").put("content", "hola").put("outcome", "completed");

        attemptEvaluationService.evaluate(closedAttempt(attemptId, unavailable));
        attemptEvaluationService.evaluate(closedAttempt(attemptId, withChat));

        assertThat(countOutbox("SCORE_NOT_EVALUATED", attemptId)).isEqualTo(1);
        assertThat(countOutbox("SCORE_CALCULATED", attemptId)).isZero();
        String reason = jdbc.queryForObject(
            "SELECT payload->>'reason' FROM llm.event_outbox WHERE event_type = 'SCORE_NOT_EVALUATED'"
                + " AND message_key = ?", String.class, attemptId.toString());
        assertThat(reason).isEqualTo("NO_USABLE_TUTOR_RESPONSE");
    }
    private UUID createCustomRubric(String kind) {
        UUID versionId = UUID.randomUUID();
        UUID familyId = UUID.randomUUID();
        jdbc.update("INSERT INTO llm.rubric_families (id, scope, name, created_by_user_id) VALUES (?, 'PLATFORM', ?, ?)", familyId, versionId.toString(), UUID.randomUUID());
        jdbc.update(
            "INSERT INTO llm.rubric_version_v2 (id, family_id, version_no, state, rubric_kind, created_by_user_id, name, published_at) VALUES (?, ?, 1, 'PUBLISHED', ?, gen_random_uuid(), 'Test Version', now())",
            versionId, familyId, kind
        );
        return versionId;
    }

    private void addCustomDimension(UUID versionId, String key, double weight) {
        jdbc.update(
            "INSERT INTO llm.rubric_custom_dimensions (rubric_version_id, dimension_key, label, criterion, weight, anchors) VALUES (?, ?, ?, ?, ?, ?::jsonb)",
            versionId, key, "Label " + key, "Criterion " + key, weight, "{\"100\": \"Perfecto\"}"
        );
    }

    @Test
    void theInstitutionalRubricPublishesTheScoreAndPersistsOneRowPerDimension() {
        UUID attemptId = UUID.randomUUID();
        triggerEvaluation(attemptId);

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            Integer calculatedCount = jdbc.queryForObject("SELECT count(*) FROM llm.event_outbox WHERE event_type = 'SCORE_CALCULATED' AND message_key = ?", Integer.class, attemptId.toString());
            assertThat(calculatedCount).isEqualTo(1);

            Integer dimCount = jdbc.queryForObject("SELECT count(*) FROM llm.published_evaluation_dimensions d JOIN llm.published_evaluations e ON d.evaluation_id = e.id WHERE e.attempt_id = ?", Integer.class, attemptId);
            assertThat(dimCount).isEqualTo(5);
        });
    }

    @Test
    void aRubricWhoseWeightsDoNotTotalOneHundredIsDeferred() {
        UUID attemptId = UUID.randomUUID();
        UUID customRubricId = createCustomRubric("MODULAR_CUSTOM");
        addCustomDimension(customRubricId, "dim1", 50.0);
        addCustomDimension(customRubricId, "dim2", 30.0);
        ReflectionTestUtils.setField(attemptEvaluationService, "rubricVersionId", customRubricId);

        triggerEvaluation(attemptId);

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            Integer deferredCount = jdbc.queryForObject("SELECT count(*) FROM llm.event_outbox WHERE event_type = 'SCORE_DEFERRED' AND message_key = ?", Integer.class, attemptId.toString());
            assertThat(deferredCount).isEqualTo(1);
        });
    }

    @Test
    void aRubricWithDecimalWeightsThatOnlySumWithDecimalsIsPublished() {
        UUID attemptId = UUID.randomUUID();
        UUID customRubricId = createCustomRubric("MODULAR_CUSTOM");
        addCustomDimension(customRubricId, "dim1", 33.33);
        addCustomDimension(customRubricId, "dim2", 33.33);
        addCustomDimension(customRubricId, "dim3", 33.34);
        ReflectionTestUtils.setField(attemptEvaluationService, "rubricVersionId", customRubricId);

        triggerEvaluation(attemptId);

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            Integer calculatedCount = jdbc.queryForObject("SELECT count(*) FROM llm.event_outbox WHERE event_type = 'SCORE_CALCULATED' AND message_key = ?", Integer.class, attemptId.toString());
            assertThat(calculatedCount).isEqualTo(1);
        });
    }

    @Test
    void aSevenDimensionModularRubricIsPublished() {
        UUID attemptId = UUID.randomUUID();
        UUID customRubricId = createCustomRubric("MODULAR_CUSTOM");
        for (int i = 1; i <= 6; i++) {
            addCustomDimension(customRubricId, "dim" + i, 14.28);
        }
        addCustomDimension(customRubricId, "dim7", 14.32);
        ReflectionTestUtils.setField(attemptEvaluationService, "rubricVersionId", customRubricId);

        triggerEvaluation(attemptId);

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            Integer calculatedCount = jdbc.queryForObject("SELECT count(*) FROM llm.event_outbox WHERE event_type = 'SCORE_CALCULATED' AND message_key = ?", Integer.class, attemptId.toString());
            assertThat(calculatedCount).isEqualTo(1);

            Integer dimCount = jdbc.queryForObject("SELECT count(*) FROM llm.published_evaluation_dimensions d JOIN llm.published_evaluations e ON d.evaluation_id = e.id WHERE e.attempt_id = ?", Integer.class, attemptId);
            assertThat(dimCount).isEqualTo(7);
        });
    }

    @Test
    void theSameAttemptEvaluatedTwiceIsIgnoredByTheAttemptIdPreCheck() {
        UUID attemptId = UUID.randomUUID();
        triggerEvaluation(attemptId);

        // Second delivery
        triggerEvaluation(attemptId);

        var evals = jdbc.queryForList("SELECT id FROM llm.published_evaluations WHERE attempt_id = ?", attemptId);
        assertThat(evals).hasSize(1);

        var outbox = jdbc.queryForList("SELECT event_id FROM llm.event_outbox WHERE event_type IN ('SCORE_CALCULATED', 'SCORE_DEFERRED') AND message_key = ?", attemptId.toString());
        assertThat(outbox).hasSize(1);
    }

    @Test
    void aDuplicateAttemptDoesNotEmitAScoreDeferred() {
        UUID attemptId = UUID.randomUUID();
        triggerEvaluation(attemptId);

        // Second delivery
        triggerEvaluation(attemptId);

        var outboxDeferred = jdbc.queryForList("SELECT event_id FROM llm.event_outbox WHERE event_type = 'SCORE_DEFERRED' AND message_key = ?", attemptId.toString());
        assertThat(outboxDeferred).isEmpty();
    }

    @Test
    void theEventIdDeduplicationPreventsReprocessingTheSameEventId() {
        // Just verify duplicate delivery is ignored by published_evaluations check
        UUID attemptId = UUID.randomUUID();
        triggerEvaluation(attemptId);
        triggerEvaluation(attemptId);

        var outbox = jdbc.queryForList("SELECT event_id FROM llm.event_outbox WHERE event_type = 'SCORE_CALCULATED' AND message_key = ?", attemptId.toString());
        assertThat(outbox).hasSize(1);
    }
}