package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.application.port.in.CompileEffectiveProfileUseCase.CompileEffectiveProfileCommand;
import ar.edu.utn.frc.tup.piv.llm.application.port.in.CompileEffectiveProfileUseCase.ProfileVersions;
import ar.edu.utn.frc.tup.piv.llm.application.port.in.CompileEffectiveProfileUseCase.ProfileScope;
import ar.edu.utn.frc.tup.piv.llm.application.port.in.CompileEffectiveProfileUseCase.RequestTrace;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EffectiveProfileSnapshotPort;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.CompiledEffectiveEvaluationProfile;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class EffectiveProfileCompilerTest {
  private final RecordingSnapshotPort snapshots = new RecordingSnapshotPort();
  private final EffectiveProfileCompiler compiler = new EffectiveProfileCompiler(snapshots);
  private final UUID course = UUID.fromString("20000000-0000-0000-0000-000000000001");

  @Test
  void keyReorderingDoesNotChangeHashAndPersistsWithCourseAndTraceBeforeReturning() {
    var first = compiler.compile(command("{\"a\":1,\"b\":{\"x\":2,\"y\":3}}"));
    var second = compiler.compile(command("{\"b\":{\"y\":3,\"x\":2},\"a\":1}"));
    assertThat(first.profile().profileHash()).isEqualTo(second.profile().profileHash());
    assertThat(first.profile().canonicalContent())
        .startsWith("{\"schemaVersion\":\"profile-1\",\"compilerVersion\":\"compiler-1\",")
        .contains("\"deploymentId\":\"deployment-1\"")
        .contains("\"profile\":{\"a\":1,\"b\":{\"x\":2,\"y\":3}}");
    assertThat(first.snapshotId()).isNotNull();
    assertThat(snapshots.saved()).containsExactly(first.profile(), second.profile());
    assertThat(snapshots.courses()).containsExactly(course, course);
    assertThat(snapshots.requestIds()).containsExactly("request-1", "request-1");
    assertThat(snapshots.traceparents()).containsExactly("00-trace", "00-trace");
  }

  @Test
  void previewGivesTheSameProfileAsCompileButPersistsNothing() {
    var previewed = compiler.preview(command("{\"b\":2,\"a\":1}"));

    assertThat(snapshots.saved()).isEmpty();
    var compiled = compiler.compile(command("{\"a\":1,\"b\":2}"));
    assertThat(previewed).isEqualTo(compiled.profile());
  }

  @Test
  void semanticArrayOrderAndVersionHashWeightChangesChangeHash() {
    String base = "{\"version\":\"v1\",\"items\":[{\"hash\":\"h1\",\"weight\":2},"
        + "{\"hash\":\"h2\",\"weight\":3}]}";
    String[] changed = {"{\"version\":\"v2\",\"items\":[{\"hash\":\"h1\",\"weight\":2},"
        + "{\"hash\":\"h2\",\"weight\":3}]}",
        "{\"version\":\"v1\",\"items\":[{\"hash\":\"changed\",\"weight\":2},"
        + "{\"hash\":\"h2\",\"weight\":3}]}",
        "{\"version\":\"v1\",\"items\":[{\"hash\":\"h1\",\"weight\":4},"
        + "{\"hash\":\"h2\",\"weight\":3}]}",
        "{\"version\":\"v1\",\"items\":[{\"hash\":\"h2\",\"weight\":3},"
        + "{\"hash\":\"h1\",\"weight\":2}]}"};
    String baseline = compiler.compile(command(base)).profile().profileHash();
    for (String input : changed) {
      assertThat(compiler.compile(command(input)).profile().profileHash()).isNotEqualTo(baseline);
    }
    var schemaChanged = new CompileEffectiveProfileCommand(
        new ProfileScope(course, null, "deployment-1"),
        new ProfileVersions("profile-2", "compiler-1", "policy-1", "schema-1"), base,
        new RequestTrace("request-1", "00-trace"));
    assertThat(compiler.compile(schemaChanged).profile().profileHash()).isNotEqualTo(baseline);
    var deploymentChanged = new CompileEffectiveProfileCommand(
        new ProfileScope(course, null, "deployment-2"),
        new ProfileVersions("profile-1", "compiler-1", "policy-1", "schema-1"),
        base,
        new RequestTrace("request-1", "00-trace"));
    assertThat(compiler.compile(deploymentChanged).profile().profileHash()).isNotEqualTo(baseline);
  }

  @Test
  void invalidJsonOrMissingTraceFailsBeforeSnapshot() {
    assertThatThrownBy(() -> compiler.compile(command("[1,2]")))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> compiler.compile(new CompileEffectiveProfileCommand(
        new ProfileScope(course, null, "deployment-1"),
        new ProfileVersions("profile-1", "compiler-1", "policy-1", "schema-1"), "{}",
        new RequestTrace(" ", "trace"))))
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(snapshots.saved()).isEmpty();
  }

  private CompileEffectiveProfileCommand command(String content) {
    return new CompileEffectiveProfileCommand(new ProfileScope(course, null, "deployment-1"),
        new ProfileVersions("profile-1", "compiler-1", "policy-1", "schema-1"),
        content, new RequestTrace("request-1", "00-trace"));
  }

  private static final class RecordingSnapshotPort implements EffectiveProfileSnapshotPort {
    private final List<CompiledEffectiveEvaluationProfile> saved = new ArrayList<>();
    private final List<UUID> courses = new ArrayList<>();
    private final List<String> requestIds = new ArrayList<>();
    private final List<String> traceparents = new ArrayList<>();

    @Override
    public UUID save(CompiledEffectiveEvaluationProfile profile, UUID courseId,
        String requestId, String traceparent) {
      saved.add(profile);
      courses.add(courseId);
      requestIds.add(requestId);
      traceparents.add(traceparent);
      return UUID.nameUUIDFromBytes((courseId + "|" + profile.profileHash()).getBytes());
    }

    List<CompiledEffectiveEvaluationProfile> saved() { return List.copyOf(saved); }
    List<UUID> courses() { return List.copyOf(courses); }
    List<String> requestIds() { return List.copyOf(requestIds); }
    List<String> traceparents() { return List.copyOf(traceparents); }
  }
}
