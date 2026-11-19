package ar.edu.utn.frc.tup.piv.llm.application.service.baseguide;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.BaseGuidePort;
import ar.edu.utn.frc.tup.piv.llm.application.service.baseguide.BaseGuideAdminService.RevertCommand;
import ar.edu.utn.frc.tup.piv.llm.application.service.baseguide.BaseGuideAdminService.SaveCommand;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.baseguide.BaseGuideDiff;
import ar.edu.utn.frc.tup.piv.llm.domain.baseguide.BaseGuideHash;
import ar.edu.utn.frc.tup.piv.llm.domain.baseguide.BaseGuideSource;
import ar.edu.utn.frc.tup.piv.llm.domain.baseguide.BaseGuideVersion;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class BaseGuideServicesTest {
  private static final String SEED = "**P1. Dueño.** semilla\n\n**A1. Duda.** semilla";
  private static final UUID ORG = UUID.randomUUID();
  private static final UUID OTHER_ORG = UUID.randomUUID();
  private static final UUID ADMIN = UUID.randomUUID();

  private final FakePort port = new FakePort();
  private final BaseGuideService guides = new BaseGuideService(port, () -> SEED);
  private final BaseGuideAdminService admin = new BaseGuideAdminService(port, guides);

  private static SaveCommand save(String text, int base, boolean confirm) {
    return new SaveCommand(text, "motivo", base, confirm);
  }

  @Test
  void anOrganizationWithoutVersionsSeesThePlatformGuideAsVersionZero() {
    var current = admin.current(ORG);

    assertThat(current.number()).isZero();
    assertThat(current.text()).isEqualTo(SEED);
    assertThat(current.source()).isEqualTo(BaseGuideSource.PLATFORM);
    assertThat(admin.history(ORG)).singleElement().satisfies(entry -> assertThat(entry.current()).isTrue());
    assertThat(admin.version(ORG, 0).text()).isEqualTo(SEED);
    assertThat(port.versions).isEmpty();
  }

  @Test
  void theFirstEditKeepsACopyOfThePlatformGuideAsVersionOneAndTheEditAsVersionTwo() {
    var saved = admin.save(ORG, save(SEED.replace("semilla", "propia").replace("**P1. Dueño.** propia",
        "**P1. Dueño.** semilla"), 0, false), ADMIN);

    assertThat(saved.number()).isEqualTo(2);
    assertThat(saved.source()).isEqualTo(BaseGuideSource.ORGANIZATION);
    assertThat(saved.author()).isEqualTo(ADMIN);
    var history = admin.history(ORG);
    assertThat(history).extracting(entry -> entry.version().number()).containsExactly(2, 1);
    assertThat(history).extracting(entry -> entry.current()).containsExactly(true, false);
    assertThat(history.get(1).version().source()).isEqualTo(BaseGuideSource.PLATFORM);
    assertThat(history.get(1).version().text()).isEqualTo(SEED);
  }

  @Test
  void aStaleBaseVersionIsAConflictThatNamesTheCurrentOne() {
    admin.save(ORG, save(SEED + "\nuno", 0, false), ADMIN);

    assertThatThrownBy(() -> admin.save(ORG, save(SEED + "\ndos", 0, false), ADMIN))
        .isInstanceOfSatisfying(CodedException.class, failure -> {
          assertThat(failure.code()).isEqualTo(CatalogCodes.LLM_BASE_GUIDE_VERSION_CONFLICT);
          assertThat(failure.params()).containsEntry("current_version", 2);
        });
  }

  @Test
  void aConcurrentWriterThatWinsTheRaceMakesTheLoserFailWithAConflict() {
    admin.save(ORG, save(SEED + "\nuno", 0, false), ADMIN);
    port.rejectNextAppend = true;

    assertThatThrownBy(() -> admin.save(ORG, save(SEED + "\ndos", 2, false), ADMIN))
        .isInstanceOfSatisfying(CodedException.class,
            failure -> assertThat(failure.code()).isEqualTo(CatalogCodes.LLM_BASE_GUIDE_VERSION_CONFLICT));
  }

  @Test
  void aTextOrReasonThatIsMissingTooLongOrUnchangedIsInvalid() {
    assertInvalid(new SaveCommand(" ", "motivo", 0, false));
    assertInvalid(new SaveCommand(null, "motivo", 0, false));
    assertInvalid(new SaveCommand("x".repeat(BaseGuideAdminService.MAX_TEXT + 1), "motivo", 0, false));
    assertInvalid(new SaveCommand(SEED + "\nx", " ", 0, false));
    assertInvalid(new SaveCommand(SEED + "\nx", null, 0, false));
    assertInvalid(new SaveCommand(SEED + "\nx", "r".repeat(BaseGuideAdminService.MAX_REASON + 1), 0, false));
    assertInvalid(new SaveCommand(SEED, "motivo", 0, false));
  }

  private void assertInvalid(SaveCommand command) {
    assertThatThrownBy(() -> admin.save(ORG, command, ADMIN)).isInstanceOfSatisfying(CodedException.class,
        failure -> assertThat(failure.code()).isEqualTo(CatalogCodes.LLM_BASE_GUIDE_INVALID));
  }

  @Test
  void touchingTheFloorNeedsAnExplicitConfirmationAndIsRecordedInTheVersion() {
    String floorEdit = SEED.replace("**P1. Dueño.** semilla", "**P1. Dueño.** otra");

    assertThatThrownBy(() -> admin.save(ORG, save(floorEdit, 0, false), ADMIN))
        .isInstanceOfSatisfying(CodedException.class, failure -> {
          assertThat(failure.code()).isEqualTo(CatalogCodes.LLM_BASE_GUIDE_FLOOR_CONFIRMATION_REQUIRED);
          assertThat(failure.params()).containsEntry("floor_changed", true);
        });
    assertThat(port.versions).as("sin confirmar no se guardó ni la copia de plataforma").isEmpty();

    var confirmed = admin.save(ORG, save(floorEdit, 0, true), ADMIN);

    assertThat(confirmed.floorChanged()).isTrue();
    assertThat(admin.save(ORG, save(floorEdit + "\n**A2. Otra.** x", 2, false), ADMIN).floorChanged()).isFalse();
  }

  @Test
  void revertingCreatesANewVersionEqualToTheChosenOneAndKeepsTheHistory() {
    admin.save(ORG, save(SEED.replace("**A1. Duda.** semilla", "**A1. Duda.** editada"), 0, false), ADMIN);

    var reverted = admin.revert(ORG, new RevertCommand(1, "me arrepentí", 2, false), ADMIN);

    assertThat(reverted.number()).isEqualTo(3);
    assertThat(reverted.source()).isEqualTo(BaseGuideSource.REVERT);
    assertThat(reverted.revertedFrom()).isEqualTo(1);
    assertThat(reverted.text()).isEqualTo(SEED);
    assertThat(reverted.contentHash()).isEqualTo(BaseGuideHash.of(SEED));
    assertThat(admin.history(ORG)).hasSize(3);
    assertThat(admin.current(ORG).number()).isEqualTo(3);
  }

  @Test
  void revertingValidatesTheTargetTheBaseVersionAndTheFloor() {
    admin.save(ORG, save(SEED.replace("**P1. Dueño.** semilla", "**P1. Dueño.** otra"), 0, true), ADMIN);

    assertCode(() -> admin.revert(ORG, new RevertCommand(9, "x", 2, false), ADMIN),
        CatalogCodes.LLM_BASE_GUIDE_VERSION_NOT_FOUND);
    assertCode(() -> admin.revert(ORG, new RevertCommand(1, "x", 1, false), ADMIN),
        CatalogCodes.LLM_BASE_GUIDE_VERSION_CONFLICT);
    assertCode(() -> admin.revert(ORG, new RevertCommand(2, "x", 2, false), ADMIN),
        CatalogCodes.LLM_BASE_GUIDE_INVALID);
    assertCode(() -> admin.revert(ORG, new RevertCommand(1, " ", 2, true), ADMIN), CatalogCodes.LLM_BASE_GUIDE_INVALID);
    assertCode(() -> admin.revert(ORG, new RevertCommand(1, "x", 2, false), ADMIN),
        CatalogCodes.LLM_BASE_GUIDE_FLOOR_CONFIRMATION_REQUIRED);
    assertThat(admin.revert(ORG, new RevertCommand(1, "x", 2, true), ADMIN).floorChanged()).isTrue();
  }

  private static void assertCode(org.assertj.core.api.ThrowableAssert.ThrowingCallable call, String code) {
    assertThatThrownBy(call).isInstanceOfSatisfying(CodedException.class,
        failure -> assertThat(failure.code()).isEqualTo(code));
  }

  @Test
  void theDiffComparesTwoVersionsAndReportsAFloorChange() {
    admin.save(ORG, save(SEED.replace("**A1. Duda.** semilla", "**A1. Duda.** editada"), 0, false), ADMIN);

    var diff = admin.diff(ORG, 1, 2);

    assertThat(diff.floorChanged()).isFalse();
    assertThat(diff.lines()).extracting(BaseGuideDiff.Line::kind).contains(BaseGuideDiff.Kind.ADDED,
        BaseGuideDiff.Kind.REMOVED, BaseGuideDiff.Kind.SAME);
    assertCode(() -> admin.diff(ORG, 1, 7), CatalogCodes.LLM_BASE_GUIDE_VERSION_NOT_FOUND);
    assertCode(() -> admin.version(ORG, 0), CatalogCodes.LLM_BASE_GUIDE_VERSION_NOT_FOUND);
  }

  @Test
  void versionsAreScopedToTheirOrganization() {
    admin.save(ORG, save(SEED + "\npropia", 0, false), ADMIN);

    assertThat(admin.current(OTHER_ORG).number()).isZero();
    assertThat(admin.current(OTHER_ORG).text()).isEqualTo(SEED);
    assertCode(() -> admin.version(OTHER_ORG, 2), CatalogCodes.LLM_BASE_GUIDE_VERSION_NOT_FOUND);
  }

  @Test
  void aCalibrationFreezesTheVersionItWasCertifiedWithAndKeepsUsingItAfterANewPublication() {
    UUID run = UUID.randomUUID();
    guides.freezeForRun(ORG, run);
    admin.save(ORG, save(SEED + "\nversion nueva", 1, false), ADMIN);

    assertThat(guides.frozenFor(run)).hasValueSatisfying(frozen -> assertThat(frozen.number()).isEqualTo(1));
    assertThat(guides.forRun(run).text()).isEqualTo(SEED);
    assertThat(guides.forEvaluation(run).text()).isEqualTo(SEED);
    assertThat(guides.isOutdated(run)).isTrue();
    assertThat(guides.isGoverningOutdated(run, UUID.randomUUID())).as("no rige al curso").isFalse();
    port.governing = Optional.of(run);
    assertThat(guides.isGoverningOutdated(run, UUID.randomUUID())).isTrue();
  }

  @Test
  void freezingTwiceKeepsTheFirstVersionAndRevertingToTheFrozenTextClearsTheMark() {
    UUID run = UUID.randomUUID();
    guides.freezeForRun(ORG, run);
    admin.save(ORG, save(SEED + "\notra", 1, false), ADMIN);
    guides.freezeForRun(ORG, run);

    assertThat(guides.frozenFor(run).orElseThrow().number()).isEqualTo(1);
    assertThat(guides.isOutdated(run)).isTrue();

    admin.revert(ORG, new RevertCommand(1, "volver", 2, false), ADMIN);

    assertThat(guides.isOutdated(run)).as("mismo texto, no hay nada que recalibrar").isFalse();
  }

  @Test
  void aCalibrationWithoutFreezeIsNeverOutdatedAndTheEvaluatorFallsBackToTheCurrentOrTheSeed() {
    UUID legacy = UUID.randomUUID();
    admin.save(ORG, save(SEED + "\nvigente", 0, false), ADMIN);

    assertThat(guides.isOutdated(legacy)).isFalse();
    assertThat(guides.forRun(legacy).text()).as("una corrida vieja no depende de nadie: la semilla").isEqualTo(SEED);
    try (var ignored = new OrganizationScopeContext().bindOrganization(ORG)) {
      assertThat(guides.forEvaluation(legacy).text()).endsWith("vigente");
      assertThat(guides.forEvaluation(null).text()).endsWith("vigente");
      assertThat(guides.currentContext().number()).isEqualTo(2);
    }
    assertThat(guides.forEvaluation(null).text()).as("sin organización, la de plataforma").isEqualTo(SEED);
    assertThat(guides.forRun(null).text()).isEqualTo(SEED);
  }

  /** Puerto en memoria con la misma semántica que la base. */
  private static final class FakePort implements BaseGuidePort {
    private final List<BaseGuideVersion> versions = new ArrayList<>();
    private final Map<UUID, BaseGuideVersion> frozen = new HashMap<>();
    private boolean rejectNextAppend;
    private Optional<UUID> governing = Optional.empty();

    @Override
    public Optional<BaseGuideVersion> latest(UUID organizationId) {
      return versions.stream().filter(v -> v.organizationId().equals(organizationId))
          .max(java.util.Comparator.comparingInt(BaseGuideVersion::number));
    }

    @Override
    public Optional<BaseGuideVersion> find(UUID organizationId, int number) {
      return versions.stream().filter(v -> v.organizationId().equals(organizationId) && v.number() == number)
          .findFirst();
    }

    @Override
    public List<BaseGuideVersion> history(UUID organizationId) {
      return versions.stream().filter(v -> v.organizationId().equals(organizationId))
          .sorted(java.util.Comparator.comparingInt(BaseGuideVersion::number).reversed()).toList();
    }

    @Override
    public Optional<BaseGuideVersion> append(NewVersion version, int expectedLatest) {
      int current = latest(version.organizationId()).map(BaseGuideVersion::number).orElse(0);
      if (rejectNextAppend && expectedLatest >= 1 || current != expectedLatest) {
        rejectNextAppend = false;
        return Optional.empty();
      }
      var saved = new BaseGuideVersion(UUID.randomUUID(), version.organizationId(), current + 1, version.source(),
          version.text(), BaseGuideHash.of(version.text()), version.reason(), version.author(),
          version.revertedFrom(), version.floorChanged(), Instant.now());
      versions.add(saved);
      return Optional.of(saved);
    }

    @Override
    public Optional<BaseGuideVersion> frozenFor(UUID runId) {
      return Optional.ofNullable(frozen.get(runId));
    }

    @Override
    public boolean governs(UUID courseId, UUID runId) {
      return governing.filter(runId::equals).isPresent();
    }

    @Override
    public void freeze(UUID runId, BaseGuideVersion version) {
      frozen.putIfAbsent(runId, version);
    }
  }
}
