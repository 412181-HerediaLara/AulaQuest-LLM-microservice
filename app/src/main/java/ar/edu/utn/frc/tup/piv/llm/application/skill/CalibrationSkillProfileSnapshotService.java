package ar.edu.utn.frc.tup.piv.llm.application.skill;

import ar.edu.utn.frc.tup.piv.llm.application.port.in.CompileEffectiveProfileUseCase;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillVersionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.CompiledEffectiveEvaluationProfile;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.ProfileHash;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillAttachment;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillSnapshot;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Captures selected skills and their compiled profile for reproducibility. */
@Service
public class CalibrationSkillProfileSnapshotService {
  /** Version value shared by the current profile schemas and compiler policy. */
  private static final String CURRENT_VERSION = "1.0";
  /** Schema version for the serialized effective profile. */
  private static final String PROFILE_SCHEMA_VERSION = CURRENT_VERSION;
  /** Version of the profile compilation algorithm. */
  private static final String COMPILER_VERSION = CURRENT_VERSION;
  /** Version of the policy applied while compiling the profile. */
  private static final String POLICY_VERSION = CURRENT_VERSION;
  /** Schema version of the compiled output. */
  private static final String OUTPUT_SCHEMA_VERSION = CURRENT_VERSION;

  /** Port used to resolve selected skill versions and course attachments. */
  private final SkillVersionPort versions;
  /** Assembles immutable skill snapshots in effective execution order. */
  private final SkillSnapshotAssembler assembler;
  /** Use case that persists the compiled effective profile. */
  private final CompileEffectiveProfileUseCase compiler;
  /** Serializes the canonical profile payload. */
  private final ObjectMapper json;

  /** Creates the profile snapshot service.
   * @param versionsParam skill version and attachment lookup
   * @param assemblerParam skill snapshot assembler
   * @param compilerParam effective profile compiler
   * @param jsonParam canonical JSON serializer */
  public CalibrationSkillProfileSnapshotService(SkillVersionPort versionsParam,
      SkillSnapshotAssembler assemblerParam, CompileEffectiveProfileUseCase compilerParam,
      ObjectMapper jsonParam) {
    this.versions = versionsParam;
    this.assembler = assemblerParam;
    this.compiler = compilerParam;
    this.json = jsonParam;
  }

  /** Captures current course attachments and their compiled profile.
   * @param command capture scope and correlation
   * @return profile snapshot identifier
   */
  @Transactional
  public UUID capture(CaptureCommand command) {
    List<UUID> selectedIds = command.skillVersionIds() == null
        ? versions.findAttachments(command.courseId(), command.challengeId()).stream()
            .filter(SkillAttachment::active).map(SkillAttachment::skillVersionId).toList()
        : command.skillVersionIds();
    List<SkillSnapshot> snapshots = selectedIds.isEmpty() ? List.of()
        : assembler.assemble(command.runId(), command.courseId(), selections(selectedIds,
            command.challengeId()), requestId(command), command.traceparent());
    String content = canonicalProfile(command, snapshots);
    var result = compiler.compile(new CompileEffectiveProfileUseCase.CompileEffectiveProfileCommand(
        new CompileEffectiveProfileUseCase.ProfileScope(command.courseId(), command.challengeId(),
            command.deploymentId().toString()),
        new CompileEffectiveProfileUseCase.ProfileVersions(PROFILE_SCHEMA_VERSION, COMPILER_VERSION,
            POLICY_VERSION, OUTPUT_SCHEMA_VERSION), content,
        new CompileEffectiveProfileUseCase.RequestTrace(requestId(command), command.traceparent())));
    return result.snapshotId();
  }

  /** Compiles the profile of skills that exist only in memory, with the same
   * canonical shape and compiler as {@link #capture} and without persisting.
   * @param command scope, deployment and skills of the rehearsal
   * @return canonical profile with its hash
   */
  public CompiledEffectiveEvaluationProfile preview(PreviewCommand command) {
    List<SkillProfile> skills = new java.util.ArrayList<>();
    for (PreviewSkill skill : command.skills()) {
      skills.add(new SkillProfile(skill.versionId(), skill.skillKey(), skill.versionNumber(),
          skill.displayName(), skill.contentMarkdown(), ProfileHash.sha256(skill.contentMarkdown()),
          skills.size()));
    }
    try {
      String content = json.writeValueAsString(new EffectiveProfile(null, null, skills));
      return compiler.preview(new CompileEffectiveProfileUseCase.CompileEffectiveProfileCommand(
          new CompileEffectiveProfileUseCase.ProfileScope(command.courseId(), command.challengeId(),
              command.deploymentId().toString()),
          new CompileEffectiveProfileUseCase.ProfileVersions(PROFILE_SCHEMA_VERSION, COMPILER_VERSION,
              POLICY_VERSION, OUTPUT_SCHEMA_VERSION), content,
          new CompileEffectiveProfileUseCase.RequestTrace(command.requestId(), command.traceparent())));
    } catch (JsonProcessingException exception) {
      throw new IllegalStateException("CALIBRATION_PROFILE_SERIALIZATION_FAILED", exception);
    }
  }

  private List<SkillSnapshotAssembler.Selection> selections(List<UUID> versionIds, UUID challengeId) {
    return versionIds.stream().map(id -> {
      var version = versions.findVersionWithMetadata(id)
          .orElseThrow(() -> new SkillManagementService.SkillNotFoundException("SKILL_VERSION_NOT_FOUND"));
      var artifact = versions.findArtifactByVersion(id)
          .orElseThrow(() -> new SkillManagementService.SkillNotFoundException("SKILL_NOT_FOUND"));
      return new SkillSnapshotAssembler.Selection(id, artifact.skillKey(),
          version.name() == null ? artifact.skillKey() : version.name(), challengeId);
    }).toList();
  }

  private String canonicalProfile(CaptureCommand command, List<SkillSnapshot> snapshots) {
    try {
      return json.writeValueAsString(new EffectiveProfile(command.rubricVersionId(),
          command.goldenSetVersionId(), snapshots.stream().map(snapshot -> new SkillProfile(
              snapshot.skillVersionId(), snapshot.skillKey(), snapshot.versionNumber(),
              snapshot.displayName(), snapshot.contentMarkdown(), snapshot.contentHash(),
              snapshot.executionOrder())).toList()));
    } catch (JsonProcessingException exception) {
      throw new IllegalStateException("CALIBRATION_PROFILE_SERIALIZATION_FAILED", exception);
    }
  }

  private static String requestId(CaptureCommand command) {
    return command.requestId() == null || command.requestId().isBlank()
        ? command.runId().toString() : command.requestId();
  }

  /** Skill held in memory for a rehearsal profile.
   * @param versionId catalog version, or null for an inline skill
   * @param skillKey skill key
   * @param versionNumber catalog version number, 0 when it has none
   * @param displayName visible name
   * @param contentMarkdown sanitized content */
  public record PreviewSkill(UUID versionId, String skillKey, int versionNumber, String displayName,
      String contentMarkdown) { }

  /** Inputs of a profile that is compiled but never stored.
   * @param courseId course of the session
   * @param challengeId challenge of the session, or null
   * @param deploymentId model that rehearses
   * @param skills skills in execution order
   * @param requestId correlation identifier
   * @param traceparent trace context */
  public record PreviewCommand(UUID courseId, UUID challengeId, UUID deploymentId,
      List<PreviewSkill> skills, String requestId, String traceparent) { }

  public record CaptureCommand(UUID runId, UUID courseId, UUID challengeId, UUID deploymentId,
      UUID rubricVersionId, UUID goldenSetVersionId, List<UUID> skillVersionIds,
      String requestId, String traceparent) { }

  private record EffectiveProfile(UUID rubricVersionId, UUID goldenSetVersionId,
      List<SkillProfile> skills) { }

  private record SkillProfile(UUID versionId, String skillKey, int versionNumber,
      String displayName, String contentMarkdown, String contentHash, int executionOrder) { }
}
