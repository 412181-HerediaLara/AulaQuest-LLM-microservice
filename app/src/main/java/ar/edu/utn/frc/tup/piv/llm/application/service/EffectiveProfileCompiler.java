package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.in.CompileEffectiveProfileUseCase;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EffectiveProfileSnapshotPort;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.CompiledEffectiveEvaluationProfile;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.ProfileHash;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.Comparator;
import org.springframework.stereotype.Service;

/** Canonicalizes and snapshots effective profiles. */
@Service
public final class EffectiveProfileCompiler implements CompileEffectiveProfileUseCase {
  /** Canonical top-level field sequence from D-160. */
  private static final List<String> PROFILE_FIELD_ORDER = List.of(
      "schemaVersion", "compilerVersion", "policyVersion", "outputSchemaVersion",
      "deploymentId", "course_id", "challenge_id", "scope", "profile");
  /** Jackson mapper used to serialize canonical JSON. */
  private static final ObjectMapper MAPPER = new ObjectMapper()
      .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS);
  /** Snapshot port used before returning the compiled profile. */
  private final EffectiveProfileSnapshotPort snapshots;

  /** Creates a compiler backed by the profile snapshot port.
   * @param snapshotsParam persistence port for immutable snapshots
   */
  public EffectiveProfileCompiler(EffectiveProfileSnapshotPort snapshotsParam) {
    this.snapshots = snapshotsParam;
  }

  /** Canonicalizes, hashes and snapshots the requested profile.
   * @param command profile inputs and tracing context
   * @return profile and its persisted snapshot identifier
   */
  @Override
  public CompiledProfileResult compile(CompileEffectiveProfileCommand command) {
    CompiledEffectiveEvaluationProfile profile = preview(command);
    UUID snapshot = snapshots.save(profile, command.scope().courseId(), command.trace().requestId(),
        command.trace().traceparent());
    if (snapshot == null) {
      throw new IllegalStateException("Profile snapshot persistence returned no identifier");
    }
    return new CompiledProfileResult(profile, snapshot);
  }

  /** Compiles the profile exactly as {@link #compile} does, without
   * persisting it: for rehearsals that never become a run.
   * @param command profile inputs and tracing context
   * @return the canonical profile and its hash
   */
  @Override
  public CompiledEffectiveEvaluationProfile preview(CompileEffectiveProfileCommand command) {
    validate(command);
    String canonical = canonicalize(command);
    String version = command.versions().schemaVersion() + "/"
        + command.versions().compilerVersion() + "/"
        + command.versions().policyVersion() + "/"
        + command.versions().outputSchemaVersion();
    return new CompiledEffectiveEvaluationProfile(
        command.scope().courseId(), version, ProfileHash.sha256(canonical), canonical);
  }

  private static void validate(CompileEffectiveProfileCommand command) {
    if (command == null || command.scope() == null || command.scope().courseId() == null
        || command.versions() == null
        || blank(command.versions().schemaVersion())
        || blank(command.versions().compilerVersion())
        || blank(command.versions().policyVersion())
        || blank(command.versions().outputSchemaVersion())
        || blank(command.scope().deploymentId()) || blank(command.canonicalProfileJson())
        || command.trace() == null || blank(command.trace().requestId())) {
      throw new IllegalArgumentException("Profile compilation identity and tracing are required");
    }
  }

  private static boolean blank(String value) {
    return value == null || value.isBlank();
  }

  private static String canonicalize(CompileEffectiveProfileCommand command) {
    try {
      JsonNode parsed = MAPPER.readTree(command.canonicalProfileJson());
      if (parsed == null || !parsed.isObject()) {
        throw new IllegalArgumentException("Profile content must be a JSON object");
      }
      ObjectNode envelope = MAPPER.createObjectNode();
      var versions = command.versions();
      envelope.put("schemaVersion", versions.schemaVersion());
      envelope.put("compilerVersion", versions.compilerVersion());
      envelope.put("policyVersion", versions.policyVersion());
      envelope.put("outputSchemaVersion", versions.outputSchemaVersion());
      envelope.put("deploymentId", command.scope().deploymentId());
      envelope.put("course_id", command.scope().courseId().toString());
      if (command.scope().challengeId() == null) {
        envelope.putNull("challenge_id");
      } else {
        envelope.put("challenge_id", command.scope().challengeId().toString());
      }
      envelope.put("scope", command.scope().challengeId() == null ? "COURSE" : "CHALLENGE");
      envelope.set("profile", parsed);
      return MAPPER.writeValueAsString(sortObjectKeys(envelope));
    } catch (JsonProcessingException malformed) {
      throw new IllegalArgumentException("Profile content must be valid JSON", malformed);
    }
  }

  private static JsonNode sortObjectKeys(JsonNode value) {
    if (value.isObject()) {
      ObjectNode object = MAPPER.createObjectNode();
      Map<String, JsonNode> fields = new TreeMap<>();
      Iterator<Map.Entry<String, JsonNode>> iterator = value.fields();
      while (iterator.hasNext()) {
        Map.Entry<String, JsonNode> field = iterator.next();
        fields.put(field.getKey(), sortObjectKeys(field.getValue()));
      }
      fields.entrySet().stream()
          .sorted(Map.Entry.comparingByKey(fieldComparator()))
          .forEach(entry -> object.set(entry.getKey(), entry.getValue()));
      return object;
    }
    if (value.isArray()) {
      var array = MAPPER.createArrayNode();
      value.forEach(element -> array.add(sortObjectKeys(element)));
      return array;
    }
    return value.deepCopy();
  }

  private static Comparator<String> fieldComparator() {
    return Comparator.comparingInt((String field) -> {
      int index = PROFILE_FIELD_ORDER.indexOf(field);
      return index < 0 ? Integer.MAX_VALUE : index;
    }).thenComparing(Comparator.naturalOrder());
  }
}
