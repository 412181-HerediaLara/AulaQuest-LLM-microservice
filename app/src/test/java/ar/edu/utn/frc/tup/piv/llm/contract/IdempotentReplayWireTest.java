package ar.edu.utn.frc.tup.piv.llm.contract;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.preset.ClonedRubricResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.preset.PresetDetailResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.AuditRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.EvaluationPresetRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.IdempotencyRepository;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationPresetService;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationPresetService.ClonedRubric;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationPresetService.PublishPresetCommand;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationPresetService.PresetSources;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.PresetDetail;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.PresetVisibility;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Pins the idempotent replay path at the HTTP wire: a preset response stored before the migration
 * (camelCase JSON, as the internal records always serialized) is read back into its internal type
 * and leaves through the boundary DTO, which must emit snake_case. The stored JSONB keeps its
 * camelCase keys, but the boundary renames the structural keys of the {@code rubric_snapshot} and
 * {@code golden_set_snapshot} envelopes, so the replayed preset leaves its snapshot structure in
 * snake_case while opaque data subtrees and map-data keys stay untouched.
 */
class IdempotentReplayWireTest {

  /** Old row written by {@code IdempotencyRepository.complete} before the migration. */
  private static final String LEGACY_PRESET = """
      {
        "id": "11111111-1111-1111-1111-111111111111",
        "title": "Plantilla vieja",
        "description": "Guardada antes de la migración",
        "authorUserId": "22222222-2222-2222-2222-222222222222",
        "authorName": "Ana",
        "visibility": "PUBLIC",
        "rubricSnapshot": {
          "kind": "MODULAR_CUSTOM",
          "name": "Rúbrica",
          "userPrompt": "Guía",
          "dimensions": []
        },
        "suggestedUserPrompt": "Guía",
        "goldenSetSnapshot": null,
        "createdAt": "2026-09-27T10:00:00Z"
      }
      """;

  /** Old clone row written by {@code IdempotencyRepository.complete} before the migration. */
  private static final String LEGACY_CLONE = """
      {
        "id": "33333333-3333-3333-3333-333333333333",
        "familyId": "44444444-4444-4444-4444-444444444444",
        "version": 1,
        "name": "Plantilla vieja",
        "state": "DRAFT",
        "revision": 1,
        "rubricKind": "MODULAR_CUSTOM",
        "userPrompt": "Guía",
        "customDimensions": []
      }
      """;

  private static final String OPERATION_PUBLISH = "evaluation_preset.publish";
  private static final String OPERATION_CLONE = "evaluation_preset.clone";

  private final ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());
  private final EvaluationPresetRepository presets = mock(EvaluationPresetRepository.class);
  private final IdempotencyRepository idempotency = mock(IdempotencyRepository.class);
  private final AuditRepository audit = mock(AuditRepository.class);
  private final CourseMembershipPort memberships = mock(CourseMembershipPort.class);
  private final EvaluationPresetService service =
      new EvaluationPresetService(presets, idempotency, audit, memberships, mapper);

  private final CallerIdentity actor =
      new CallerIdentity("admin-service", UUID.randomUUID(), "req-1", null);
  private final UUID key = UUID.randomUUID();

  @Test
  void anOldCamelCasePresetRowReplaysAndLeavesThroughTheSnakeCaseDto() throws Exception {
    when(idempotency.replay(eq(OPERATION_PUBLISH), eq(actor), eq(key), anyString()))
        .thenReturn(Optional.of(mapper.readTree(LEGACY_PRESET)));

    PresetDetail replayed =
        service.publish(
            new PublishPresetCommand(
                "Plantilla", "Descripción", "Ana", PresetVisibility.PUBLIC, null,
                new PresetSources(UUID.randomUUID(), null)),
            actor,
            key);
    PresetDetailResponse response = PresetDetailResponse.from(replayed);

    JsonNode wire = mapper.readTree(mapper.writeValueAsString(response));
    assertThat(topLevelNames(wire))
        .containsExactlyInAnyOrder(
            "id",
            "title",
            "description",
            "author_user_id",
            "author_name",
            "visibility",
            "course_id",
            "rubric_snapshot",
            "suggested_user_prompt",
            "golden_set_snapshot",
            "created_at");
    assertThat(wire.has("authorUserId") || wire.has("suggestedUserPrompt") || wire.has("createdAt"))
        .as("no camelCase wire key survives the replay")
        .isFalse();
    // The snapshot structure is wire schema: its structural keys leave in snake_case even when
    // replayed from a legacy camelCase JSONB row.
    assertThat(wire.path("rubric_snapshot").has("user_prompt")).isTrue();
    assertThat(wire.path("rubric_snapshot").has("userPrompt")).isFalse();
  }

  @Test
  void anOldCamelCaseCloneRowReplaysAndLeavesThroughTheSnakeCaseDto() throws Exception {
    UUID presetId = UUID.randomUUID();
    UUID courseId = UUID.randomUUID();
    when(memberships.membership(courseId, actor.delegatedUserId(), actor))
        .thenReturn(new CourseMembershipPort.Membership("TEACHER", "ACTIVE"));
    PresetDetail visiblePreset =
        new PresetDetail(
            presetId,
            "Plantilla",
            "Descripción",
            actor.delegatedUserId(),
            "Ana",
            PresetVisibility.PUBLIC,
            null,
            mapper.readTree("{\"kind\":\"MODULAR_CUSTOM\",\"dimensions\":[]}"),
            "Guía",
            null,
            java.time.Instant.parse("2026-09-27T10:00:00Z"));
    when(presets.findByIdAndVisible(presetId, actor.delegatedUserId(), java.util.List.of(courseId)))
        .thenReturn(Optional.of(visiblePreset));
    when(idempotency.replay(eq(OPERATION_CLONE), eq(actor), eq(key), anyString()))
        .thenReturn(Optional.of(mapper.readTree(LEGACY_CLONE)));

    ClonedRubric replayed = service.clonePresetToCourse(presetId, courseId, actor, key);
    ClonedRubricResponse response = ClonedRubricResponse.from(replayed);

    JsonNode wire = mapper.readTree(mapper.writeValueAsString(response));
    assertThat(topLevelNames(wire))
        .containsExactlyInAnyOrder(
            "id",
            "family_id",
            "version",
            "name",
            "state",
            "revision",
            "rubric_kind",
            "user_prompt",
            "custom_dimensions");
    assertThat(wire.has("familyId") || wire.has("rubricKind") || wire.has("userPrompt")).isFalse();
  }

  private static Set<String> topLevelNames(JsonNode node) {
    Set<String> names = new TreeSet<>();
    node.fieldNames().forEachRemaining(names::add);
    return names;
  }
}
