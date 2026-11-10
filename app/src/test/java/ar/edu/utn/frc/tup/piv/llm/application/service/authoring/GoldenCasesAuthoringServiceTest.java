package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import static ar.edu.utn.frc.tup.piv.llm.application.service.authoring.BundleFixtures.MAPPER;
import static ar.edu.utn.frc.tup.piv.llm.application.service.authoring.BundleFixtures.bundle;
import static ar.edu.utn.frc.tup.piv.llm.application.service.authoring.GoldenCasesPromptBuilderTest.dimension;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AuthoringJobStore;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.InstitutionalRubricPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseRubricPackService;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJob;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJobKind;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJobStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.GoldenSetProposalInput;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.GoldenSetProposalResult;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricAuthoringOrigin;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** Casos de prueba de una rúbrica publicada: prompt cargado, IA externa y propuesta de plataforma. */
class GoldenCasesAuthoringServiceTest {
  private ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext.Binding institutionalOwner;

  @org.junit.jupiter.api.BeforeEach
  void bindInstitutionalOwner() {
    institutionalOwner = new ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext()
        .bindOrganization(TestOrganization.ID);
  }

  @org.junit.jupiter.api.AfterEach
  void unbindInstitutionalOwner() {
    institutionalOwner.close();
  }

  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID PACK = UUID.randomUUID();
  private static final UUID USER = UUID.randomUUID();
  private static final CallerIdentity ACTOR = new CallerIdentity("bff", USER, "req", null, true);
  private static final String PROMPT = "Quiero casos de prueba para la rúbrica de mi curso de Programación IV, "
      + "con conversaciones breves entre el alumno y el tutor.";

  private final CourseRubricPackService packs = mock(CourseRubricPackService.class);
  private final InstitutionalRubricPort templates = mock(InstitutionalRubricPort.class);
  private final EvaluatorAuthoringService authoring = mock(EvaluatorAuthoringService.class);
  private final AuthoringJobStore store = mock(AuthoringJobStore.class);
  private final RubricAuthoringProperties limits = new RubricAuthoringProperties();
  private final GoldenCasesAuthoringService service = new GoldenCasesAuthoringService(
      new GoldenCasesPackSource(packs, templates), new ExternalGoldenCasesService(MAPPER, limits), authoring, store, limits, MAPPER);

  private static CourseRubricPackService.PackVersion pack(String state) {
    return new CourseRubricPackService.PackVersion(PACK, UUID.randomUUID(), 1, "R", state, 1,
        List.of(dimension("autonomia", "Autonomía", "a", 60), dimension("claridad", "Claridad", "c", 40)));
  }

  private static AuthoringJob job(UUID owner, AuthoringJobStatus status, String result) {
    return new AuthoringJob(UUID.randomUUID(), new AuthoringJob.Owner(COURSE, owner),
        AuthoringJobKind.GOLDEN_SET_PROPOSAL, status, 1, new AuthoringJob.Payload(null, result, null));
  }

  private static AuthoringJob jobWithInput(AuthoringJobStatus status, UUID rubric) {
    return new AuthoringJob(UUID.randomUUID(), new AuthoringJob.Owner(COURSE, USER),
        AuthoringJobKind.GOLDEN_SET_PROPOSAL, status, 1,
        new AuthoringJob.Payload("{\"rubricVersionId\":\"" + rubric + "\",\"count\":3}", null, null));
  }

  private GoldenCasesAuthoringService.ProposalRequest request(String prompt, String statement, UUID key) {
    return new GoldenCasesAuthoringService.ProposalRequest(COURSE, PACK, prompt, statement, 4, key);
  }

  private void published() {
    when(packs.get(COURSE, PACK)).thenReturn(pack("PUBLISHED"));
  }

  @Test
  void thePromptPreviewLoadsThePublishedRubricByDefault() {
    published();

    var preview = service.promptPreview(COURSE, PACK, null);

    assertThat(preview.userPrompt()).contains("Autonomía (clave autonomia, peso 60 %)").contains("Bajo (20)");
    assertThat(preview.templateVersion()).isEqualTo(GoldenCasesPromptBuilder.TEMPLATE_VERSION);
    assertThat(preview.caseCount()).isEqualTo(limits.getDefaultCaseCount());
    assertThat(service.promptPreview(COURSE, PACK, 5).caseCount()).isEqualTo(5);
  }

  @Test
  void aRubricThatIsNotPublishedOrABadCaseCountIsRejected() {
    when(packs.get(COURSE, PACK)).thenReturn(pack("DRAFT"));
    assertThatThrownBy(() -> service.promptPreview(COURSE, PACK, null)).isInstanceOfSatisfying(CodedException.class,
        e -> assertThat(e.code()).isEqualTo(CatalogCodes.LLM_VERSION_SOURCE_NOT_PUBLISHED));
    assertThatThrownBy(() -> service.externalValidation(COURSE, PACK, "{}")).isInstanceOf(CodedException.class);

    published();
    assertThatThrownBy(() -> service.promptPreview(COURSE, PACK, 6)).isInstanceOf(CodedException.class);
    assertThatThrownBy(() -> service.externalTemplate(COURSE, PACK, " ", 3)).isInstanceOf(CodedException.class);
  }

  @Test
  void theExternalAiGetsTheRubricKeysAndWhatIsPastedIsValidatedAgainstThem() {
    published();
    ObjectNode pasted = bundle(3);
    pasted.remove("dimensions");

    var template = service.externalTemplate(COURSE, PACK, PROMPT, 3);
    var valid = service.externalValidation(COURSE, PACK, pasted.toString());

    assertThat(template.instructionsText()).contains("autonomia, claridad");
    assertThat(template.jsonTemplate().get("golden_cases")).hasSize(3);
    assertThat(valid.valid()).isTrue();
    assertThat(service.externalValidation(COURSE, PACK, bundle(3).toString()).valid()).isFalse();
    verifyNoInteractions(authoring, store);
  }

  @Test
  void aProposalQueuesTheGoldenSetJobWithTheRubricOfThePack() {
    published();
    when(authoring.submit(any(), eq(ACTOR))).thenReturn(job(USER, AuthoringJobStatus.QUEUED, null));
    UUID key = UUID.randomUUID();

    service.requestProposal(request(PROMPT, null, key), ACTOR);

    var submitted = ArgumentCaptor.forClass(EvaluatorAuthoringService.Submission.class);
    verify(store).lockOwner(new AuthoringJob.Owner(COURSE, USER));
    verify(authoring).submit(submitted.capture(), eq(ACTOR));
    assertThat(submitted.getValue().kind()).isEqualTo(AuthoringJobKind.GOLDEN_SET_PROPOSAL);
    assertThat(submitted.getValue().idempotencyKey()).isEqualTo(key);
    var input = (GoldenSetProposalInput) submitted.getValue().input();
    assertThat(input.keys()).containsExactly("autonomia", "claridad");
    assertThat(input.count()).isEqualTo(4);
    assertThat(input.rubricVersionId()).isEqualTo(PACK);
    assertThat(input.teacherPrompt()).isEqualTo(PROMPT);
    assertThat(input.challengeStatement()).isEqualTo(PROMPT);
    assertThat(input.dimensions().getFirst().anchors().medium().referenceScore()).isEqualTo(55);
  }

  @Test
  void anExplicitStatementIsUsedAndTheDefaultCountComesFromTheLimits() {
    published();
    when(authoring.submit(any(), eq(ACTOR))).thenReturn(job(USER, AuthoringJobStatus.QUEUED, null));

    service.requestProposal(new GoldenCasesAuthoringService.ProposalRequest(COURSE, PACK, PROMPT,
        "Implementá una lista enlazada", null, null), ACTOR);

    var submitted = ArgumentCaptor.forClass(EvaluatorAuthoringService.Submission.class);
    verify(authoring).submit(submitted.capture(), eq(ACTOR));
    var input = (GoldenSetProposalInput) submitted.getValue().input();
    assertThat(input.challengeStatement()).isEqualTo("Implementá una lista enlazada");
    assertThat(input.count()).isEqualTo(limits.getDefaultCaseCount());
  }

  @Test
  void onlyOneActiveProposalPerPersonUnlessItIsTheSameRequestAgain() {
    published();
    when(authoring.submit(any(), eq(ACTOR))).thenReturn(job(USER, AuthoringJobStatus.QUEUED, null));
    when(store.hasActive(new AuthoringJob.Owner(COURSE, USER), AuthoringJobKind.GOLDEN_SET_PROPOSAL))
        .thenReturn(true);
    UUID key = UUID.randomUUID();

    assertThatThrownBy(() -> service.requestProposal(request(PROMPT, null, key), ACTOR))
        .isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(e.code()).isEqualTo(CatalogCodes.AUTHORING_JOB_ACTIVE));
    verify(authoring, never()).submit(any(), any());

    when(store.existsByKey(new AuthoringJob.Owner(COURSE, USER), AuthoringJobKind.GOLDEN_SET_PROPOSAL, key))
        .thenReturn(true);
    service.requestProposal(request(PROMPT, null, key), ACTOR);
    verify(authoring).submit(any(), eq(ACTOR));
  }

  @Test
  void aProposalNeedsEnoughPromptAndAPublishedRubric() {
    published();
    assertThatThrownBy(() -> service.requestProposal(request("corto", null, null), ACTOR))
        .isInstanceOf(CodedException.class);
    assertThatThrownBy(() -> service.requestProposal(request(" ", null, null), ACTOR))
        .isInstanceOf(CodedException.class);

    when(packs.get(COURSE, PACK)).thenReturn(pack("DRAFT"));
    assertThatThrownBy(() -> service.requestProposal(request(PROMPT, null, null), ACTOR))
        .isInstanceOf(CodedException.class);
    verify(authoring, never()).submit(any(), any());
  }

  @Test
  void aFinishedProposalComesBackAsCasesOfTheRubricAndOthersDoNotSeeIt() throws Exception {
    published();
    ObjectNode source = bundle(3);
    source.remove("dimensions");
    var cases = GoldenCasesValidator.validate(source, List.of("autonomia", "claridad"), null).goldenCases();
    String result = MAPPER.writeValueAsString(new GoldenSetProposalResult("e", null, cases,
        new GoldenSetProposalResult.Provenance("golden-case-v3", "modelo-x"), PACK));
    var done = job(USER, AuthoringJobStatus.COMPLETED, result);
    var queued = jobWithInput(AuthoringJobStatus.QUEUED, PACK);
    var foreign = job(UUID.randomUUID(), AuthoringJobStatus.COMPLETED, result);
    when(authoring.find(COURSE, AuthoringJobKind.GOLDEN_SET_PROPOSAL, done.id())).thenReturn(Optional.of(done));
    when(authoring.find(COURSE, AuthoringJobKind.GOLDEN_SET_PROPOSAL, queued.id())).thenReturn(Optional.of(queued));
    when(authoring.find(COURSE, AuthoringJobKind.GOLDEN_SET_PROPOSAL, foreign.id())).thenReturn(Optional.of(foreign));

    var finished = service.findProposal(COURSE, PACK, done.id(), ACTOR).orElseThrow();

    assertThat(finished.keys()).containsExactly("autonomia", "claridad");
    assertThat(finished.bundle().goldenCases()).hasSize(3);
    assertThat(finished.bundle().provenance().origin()).isEqualTo(RubricAuthoringOrigin.AI_ASSISTED);
    assertThat(finished.bundle().provenance().model()).isEqualTo("modelo-x");
    assertThat(service.findProposal(COURSE, PACK, queued.id(), ACTOR).orElseThrow().bundle()).isNull();
    assertThat(service.findProposal(COURSE, PACK, foreign.id(), ACTOR)).isEmpty();
    assertThat(service.findProposal(COURSE, PACK, UUID.randomUUID(), ACTOR)).isEmpty();
  }

  private static final UUID PLATFORM = TestOrganization.ID;

  private void template() {
    when(templates.publishedDimensions(PACK)).thenReturn(Optional.of(List.of(
        dimension("autonomia", "Autonomía", "a", 60), dimension("claridad", "Claridad", "c", 40))));
  }

  @Test
  void withThePlatformScopeTheRubricIsTheInstitutionalTemplateAndNoCourseIsTouched() {
    template();

    var preview = service.promptPreview(PLATFORM, PACK, null);
    var keys = service.externalTemplate(PLATFORM, PACK, PROMPT, 3);

    assertThat(preview.userPrompt()).contains("Autonomía (clave autonomia, peso 60 %)");
    assertThat(keys.instructionsText()).contains("autonomia, claridad");
    verifyNoInteractions(packs);
  }

  @Test
  void anInstitutionalTemplateThatIsNotPublishedOrNotInstitutionalIs409() {
    when(templates.publishedDimensions(PACK)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.promptPreview(PLATFORM, PACK, null)).isInstanceOfSatisfying(CodedException.class,
        e -> assertThat(e.code()).isEqualTo(CatalogCodes.LLM_VERSION_SOURCE_NOT_PUBLISHED));
    assertThatThrownBy(() -> service.requestProposal(
        new GoldenCasesAuthoringService.ProposalRequest(PLATFORM, PACK, PROMPT, null, 3, null), ACTOR))
        .isInstanceOf(CodedException.class);
    verify(authoring, never()).submit(any(), any());
  }

  @Test
  void aPlatformProposalIsOwnedByThePlatformScopeAndDoesNotNeedACourse() {
    template();
    var queued = new AuthoringJob(UUID.randomUUID(), new AuthoringJob.Owner(PLATFORM, USER),
        AuthoringJobKind.GOLDEN_SET_PROPOSAL, AuthoringJobStatus.QUEUED, 1, new AuthoringJob.Payload(null, null, null));
    when(authoring.submit(any(), eq(ACTOR))).thenReturn(queued);

    service.requestProposal(new GoldenCasesAuthoringService.ProposalRequest(PLATFORM, PACK, PROMPT, null, 3, null),
        ACTOR);

    var submitted = ArgumentCaptor.forClass(EvaluatorAuthoringService.Submission.class);
    verify(store).lockOwner(new AuthoringJob.Owner(PLATFORM, USER));
    verify(authoring).submit(submitted.capture(), eq(ACTOR));
    assertThat(submitted.getValue().courseCohortId()).isEqualTo(PLATFORM);
    assertThat(((GoldenSetProposalInput) submitted.getValue().input()).rubricVersionId()).isEqualTo(PACK);
    verifyNoInteractions(packs);
  }

  @Test
  void aKeyThatAlreadyLeftAProposalOfThePersonIsAReplay() {
    UUID key = UUID.randomUUID();
    when(store.existsByKey(new AuthoringJob.Owner(PLATFORM, USER), AuthoringJobKind.GOLDEN_SET_PROPOSAL, key))
        .thenReturn(true);

    assertThat(service.isReplay(PLATFORM, key, ACTOR)).isTrue();
    assertThat(service.isReplay(PLATFORM, UUID.randomUUID(), ACTOR)).isFalse();
    assertThat(service.isReplay(PLATFORM, null, ACTOR)).isFalse();
  }

  @Test
  void aProposalIsOnlySeenUnderTheRubricItWasMadeFor() throws Exception {
    published();
    UUID other = UUID.randomUUID();
    when(packs.get(COURSE, other)).thenReturn(new CourseRubricPackService.PackVersion(other, UUID.randomUUID(), 1,
        "Otra", "PUBLISHED", 1, List.of(dimension("otra", "Otra", "o", 100))));
    ObjectNode source = bundle(3);
    source.remove("dimensions");
    var cases = GoldenCasesValidator.validate(source, List.of("autonomia", "claridad"), null).goldenCases();
    var provenance = new GoldenSetProposalResult.Provenance("golden-case-v3", "modelo-x");
    var done = job(USER, AuthoringJobStatus.COMPLETED,
        MAPPER.writeValueAsString(new GoldenSetProposalResult("e", null, cases, provenance, PACK)));
    var legacy = job(USER, AuthoringJobStatus.COMPLETED,
        MAPPER.writeValueAsString(new GoldenSetProposalResult("e", null, cases, provenance)));
    var running = jobWithInput(AuthoringJobStatus.RUNNING, PACK);
    var failed = job(USER, AuthoringJobStatus.FAILED, null);
    for (var item : List.of(done, legacy, running, failed)) {
      when(authoring.find(COURSE, AuthoringJobKind.GOLDEN_SET_PROPOSAL, item.id())).thenReturn(Optional.of(item));
    }

    assertThat(service.findProposal(COURSE, PACK, done.id(), ACTOR)).isPresent();
    assertThat(service.findProposal(COURSE, other, done.id(), ACTOR)).isEmpty();
    assertThat(service.findProposal(COURSE, PACK, running.id(), ACTOR)).isPresent();
    assertThat(service.findProposal(COURSE, other, running.id(), ACTOR)).isEmpty();
    assertThat(service.findProposal(COURSE, PACK, legacy.id(), ACTOR)).isEmpty();
    assertThat(service.findProposal(COURSE, other, failed.id(), ACTOR)).isPresent();
  }
}
