package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.VersionedSkillRepository;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseCalibrationPermissionPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillVersionPort.SkillMetadata;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.CopilotException.Validation;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.CopilotSessionService;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.CopilotSessionService.DraftCommand;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.CopilotSessionService.Ref;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.context.CopilotContext.CatalogSkill;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.context.CopilotContextAssembler;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.context.CopilotSkillCatalog;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CalibrationPermission;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotBundleSkills;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotSession;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta.SkillsDecision;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillArtifact;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillState;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillVersion;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * La etapa de skills del copiloto contra Postgres real: el catálogo que ve cada docente, la validación de la
 * clave y del texto, quitar una skill, "sin skills" que vacía y un desafío que hereda las skills del curso.
 */
@Import(TestCourseOwnershipConfiguration.class)
class CopilotSkillsIT extends AbstractIntegrationIT {

  private static final String PREFIX = "it-cks-";
  private static final String HASH = "c".repeat(64);
  private static final UUID OTHER_TEACHER = UUID.fromString("00000000-0000-4000-8000-0000000000f1");
  private static final CallerIdentity ACTOR = new CallerIdentity("bff", TEACHER, "req-skills-it", null);
  private static final CallerIdentity OTHER = new CallerIdentity("bff", OTHER_TEACHER, "req-skills-it-2", null);

  @Autowired private CopilotSessionService sessions;
  @Autowired private CopilotSkillCatalog catalog;
  @Autowired private CopilotContextAssembler assembler;
  @Autowired private VersionedSkillRepository repository;
  @Autowired private ObjectMapper mapper;
  @MockitoBean CourseCalibrationPermissionPort calibrationPermissions;

  private String publicKey;
  private String privateKey;
  private UUID publicVersion;

  @BeforeEach
  void skills() {
    lenient().when(calibrationPermissions.permissionOf(any())).thenReturn(CalibrationPermission.ALLOWED);
    publicKey = PREFIX + "publica-" + shortId();
    privateKey = PREFIX + "privada-" + shortId();
    publicVersion = seed(publicKey, "Pauta pública", "PUBLIC");
    seed(privateKey, "Pauta privada", "PRIVATE");
  }

  @AfterEach
  void cleanUp() {
    String versions = "select v.skill_version_id from llm.evaluator_skill_versions v"
        + " join llm.evaluator_skill_artifacts a on a.artifact_id=v.artifact_id"
        + " where a.skill_key like '" + PREFIX + "%'";
    for (String table : java.util.List.of("llm.evaluator_skill_attachments", "llm.evaluator_skill_catalog_courses",
        "llm.evaluator_skill_version_tags", "llm.evaluator_skill_version_state_history")) {
      jdbc.update("delete from " + table + " where skill_version_id in (" + versions + ")");
    }
    jdbc.update("delete from llm.evaluator_skill_versions where skill_version_id in (" + versions + ")");
    jdbc.update("delete from llm.evaluator_skill_artifacts where skill_key like '" + PREFIX + "%'");
  }

  private UUID seed(String key, String name, String visibility) {
    SkillArtifact artifact = repository.saveArtifact(
        new SkillArtifact(UUID.randomUUID(), key, "MARKDOWN", Instant.now()));
    SkillVersion version = repository.saveVersion(new SkillVersion(UUID.randomUUID(), artifact.artifactId(), 1,
        "# " + name + "\nPedí ayuda con el error exacto.", HASH, SkillState.AVAILABLE, TEACHER, Instant.now(),
        Instant.now(), null));
    repository.updateMetadata(key, new SkillMetadata(name, "Descripción de " + name, visibility));
    return version.skillVersionId();
  }

  private static String shortId() {
    return UUID.randomUUID().toString().replace("-", "").substring(0, 12);
  }

  private Ref newSession(UUID course, UUID challenge, CallerIdentity actor) {
    UUID id = sessions.createOrResume(course, challenge, actor).snapshot().session().id();
    return new Ref(course, id, actor);
  }

  private CopilotSession patch(Ref ref, ArrayNode patch) {
    long revision = sessions.get(ref.courseId(), ref.sessionId(), ref.actor()).session().revision();
    return sessions.patchDraft(ref, new DraftCommand(revision, patch, UUID.randomUUID())).session();
  }

  private ArrayNode ops() {
    return mapper.createArrayNode();
  }

  @Test
  void theCatalogShowsPublicSkillsToEveryoneAndPrivateOnesOnlyToTheirAuthor() {
    var forAuthor = catalog.visibleTo(TEACHER).stream().map(CatalogSkill::key).toList();
    var forOther = catalog.visibleTo(OTHER_TEACHER).stream().map(CatalogSkill::key).toList();

    assertThat(forAuthor).contains(publicKey, privateKey);
    assertThat(forOther).contains(publicKey).doesNotContain(privateKey);
    var entry = catalog.visibleTo(TEACHER).stream().filter(s -> s.key().equals(publicKey)).findFirst().orElseThrow();
    assertThat(entry.name()).isEqualTo("Pauta pública");
    assertThat(entry.description()).isEqualTo("Descripción de Pauta pública");
  }

  @Test
  void theTurnContextCarriesTheCatalogOfTheDelegatedTeacherOnly() {
    UUID course = UUID.randomUUID();
    var bundle = mapper.createObjectNode();

    var asAuthor = assembler.assemble(course, null, TEACHER, null, bundle);
    var asOther = assembler.assemble(course, null, OTHER_TEACHER, null, bundle);
    var withoutTeacher = assembler.assemble(course, null, null, bundle);

    assertThat(asAuthor.catalog()).extracting(CatalogSkill::key).contains(publicKey, privateKey);
    assertThat(asOther.catalog()).extracting(CatalogSkill::key).contains(publicKey).doesNotContain(privateKey);
    assertThat(asAuthor.toPromptBlocks()).anyMatch(block -> block.startsWith("<catalogo_skills>")
        && block.contains(privateKey));
    assertThat(asOther.toPromptBlocks()).noneMatch(block -> block.contains(privateKey));
    assertThat(withoutTeacher.catalog()).isEmpty();
  }

  @Test
  void selectSkillWithAKeyThatIsNotInTheCatalogIsRejectedAndNothingIsSaved() {
    Ref ref = newSession(UUID.randomUUID(), null, ACTOR);
    ArrayNode unknown = ops();
    unknown.addObject().put("op", "select_skill").put("key", PREFIX + "no-existe");
    long before = sessions.get(ref.courseId(), ref.sessionId(), ACTOR).session().revision();

    assertThatThrownBy(() -> patch(ref, unknown)).isInstanceOfSatisfying(Validation.class, e -> {
      assertThat(e.code()).isEqualTo("COPILOT_VALIDATION");
      assertThat(e.errors()).singleElement().satisfies(error -> {
        assertThat(error.path()).isEqualTo("skills[0]");
        assertThat(error.code()).isEqualTo("SKILL_KEY_UNAVAILABLE");
      });
    });

    var after = sessions.get(ref.courseId(), ref.sessionId(), ACTOR).session();
    assertThat(after.revision()).isEqualTo(before);
    assertThat(after.bundleDraft().path("skills")).isEmpty();
  }

  @Test
  void aPrivateSkillOfAnotherTeacherCannotBeSelected() {
    Ref ref = newSession(UUID.randomUUID(), null, OTHER);
    ArrayNode foreign = ops();
    foreign.addObject().put("op", "select_skill").put("key", privateKey);

    assertThatThrownBy(() -> patch(ref, foreign)).isInstanceOfSatisfying(Validation.class,
        e -> assertThat(e.errors()).extracting("code").containsExactly("SKILL_KEY_UNAVAILABLE"));

    ArrayNode own = ops();
    own.addObject().put("op", "select_skill").put("key", publicKey);
    assertThat(patch(ref, own).bundleDraft().path("skills")).hasSize(1);
  }

  @Test
  void anInlineSkillTheSanitizerRejectsIsRefusedInTheTurnNotAtTheHandoff() {
    Ref ref = newSession(UUID.randomUUID(), null, ACTOR);
    ArrayNode inline = ops();
    inline.addObject().put("op", "attach_skill_markdown").put("name", "Pauta con enlace")
        .put("markdown", "Mirá [esto](https://sitio.externo/x)");

    assertThatThrownBy(() -> patch(ref, inline)).isInstanceOfSatisfying(Validation.class,
        e -> assertThat(e.errors()).extracting("path", "code").containsExactly(
            org.assertj.core.groups.Tuple.tuple("skills[0]", "SKILL_CONTENT_REJECTED")));

    ArrayNode fine = ops();
    fine.addObject().put("op", "attach_skill_markdown").put("name", "Pauta sana")
        .put("markdown", "Pedí ayuda con el error exacto.");
    assertThat(patch(ref, fine).bundleDraft().path("skills")).hasSize(1);
  }

  @Test
  void removeSkillTakesOutACatalogSkillByKeyAndAnInlineOneByName() {
    Ref ref = newSession(UUID.randomUUID(), null, ACTOR);
    ArrayNode add = ops();
    add.addObject().put("op", "select_skill").put("key", publicKey);
    add.addObject().put("op", "attach_skill_markdown").put("name", "Propia").put("markdown", "Texto sano.");
    assertThat(patch(ref, add).bundleDraft().path("skills")).hasSize(2);

    ArrayNode byKey = ops();
    byKey.addObject().put("op", "remove_skill").put("key", publicKey);
    assertThat(patch(ref, byKey).bundleDraft().path("skills")).hasSize(1);

    ArrayNode byName = ops();
    byName.addObject().put("op", "remove_skill").put("name", "Propia");
    assertThat(patch(ref, byName).bundleDraft().path("skills")).isEmpty();

    ArrayNode missing = ops();
    missing.addObject().put("op", "remove_skill").put("key", publicKey);
    assertThatThrownBy(() -> patch(ref, missing)).isInstanceOfSatisfying(Validation.class,
        e -> assertThat(e.errors()).extracting("code").containsExactly("SKILL_NOT_SELECTED"));
  }

  @Test
  void selectingASkillAloneDecidesToUseItAndRemovingTheLastKeepsUseEmpty() {
    Ref ref = newSession(UUID.randomUUID(), null, ACTOR);
    ArrayNode add = ops();
    add.addObject().put("op", "select_skill").put("key", publicKey);
    CopilotSession chosen = patch(ref, add);

    assertThat(chosen.draftMeta().path("skills_decision").asText()).isEqualTo("USE");
    assertThat(chosen.bundleDraft().path("skills")).hasSize(1);

    ArrayNode remove = ops();
    remove.addObject().put("op", "remove_skill").put("key", publicKey);
    CopilotSession removed = patch(ref, remove);
    assertThat(removed.draftMeta().path("skills_decision").asText()).isEqualTo("USE");
    assertThat(removed.bundleDraft().path("skills")).isEmpty();
  }

  @Test
  void skippingSkillsEmptiesTheChosenOnesAndStoresTheDecision() {
    Ref ref = newSession(UUID.randomUUID(), null, ACTOR);
    ArrayNode add = ops();
    add.addObject().put("op", "set_skills_decision").put("use_skills", true);
    add.addObject().put("op", "select_skill").put("key", publicKey);
    patch(ref, add);

    ArrayNode skip = ops();
    skip.addObject().put("op", "set_skills_decision").put("use_skills", false);
    CopilotSession skipped = patch(ref, skip);

    assertThat(skipped.bundleDraft().path("skills")).isEmpty();
    assertThat(skipped.draftMeta().path("skills_decision").asText()).isEqualTo("SKIP");
    assertThat(CopilotBundleSkills.forBundle(skipped.bundleDraft(), SkillsDecision.SKIP).get("skills")).isEmpty();
  }

  @Test
  void aChallengeInheritsTheCourseSkillsUntilTheTeacherChoosesOthersWhichReplaceThem() {
    UUID course = UUID.randomUUID();
    UUID challenge = UUID.randomUUID();
    jdbc.update("insert into llm.evaluator_skill_attachments (course_id, challenge_id, skill_version_id, is_active,"
        + " execution_order, attached_at) values (?, null, ?, true, 0, now())", course, publicVersion);
    Ref ref = newSession(course, challenge, ACTOR);
    CopilotSession fresh = sessions.get(course, ref.sessionId(), ACTOR).session();

    // Nace heredando: el contexto ve las skills que rigen al curso y el bundle no lleva la clave skills.
    assertThat(fresh.draftMeta().path("skills_decision").asText()).isEqualTo("INHERIT");
    var context = assembler.assemble(course, challenge, TEACHER, null, fresh.bundleDraft());
    assertThat(context.skills()).extracting(s -> s.key()).containsExactly(publicKey);
    assertThat(CopilotBundleSkills.forBundle(fresh.bundleDraft(), SkillsDecision.INHERIT).has("skills")).isFalse();

    // Elegir otra skill REEMPLAZA a las del curso: la decisión pasa a USE y el bundle lleva solo la elegida.
    String own = PREFIX + "propia-" + shortId();
    seed(own, "Propia del desafío", "PRIVATE");
    ArrayNode choose = ops();
    choose.addObject().put("op", "select_skill").put("key", own);
    CopilotSession chosen = patch(ref, choose);
    assertThat(chosen.draftMeta().path("skills_decision").asText()).isEqualTo("USE");
    var delivered = CopilotBundleSkills.forBundle(chosen.bundleDraft(), SkillsDecision.USE).get("skills");
    assertThat(delivered).hasSize(1);
    assertThat(delivered.get(0).get("key").asText()).isEqualTo(own);

    // "Ninguna": lista vacía explícita. Volver a heredar vacía las propias.
    ArrayNode none = ops();
    none.addObject().put("op", "set_skills_decision").put("use_skills", false);
    assertThat(patch(ref, none).draftMeta().path("skills_decision").asText()).isEqualTo("SKIP");
    ArrayNode back = ops();
    back.addObject().put("op", "set_skills_decision").put("inherit", true);
    CopilotSession inherited = patch(ref, back);
    assertThat(inherited.draftMeta().path("skills_decision").asText()).isEqualTo("INHERIT");
    assertThat(inherited.bundleDraft().path("skills")).isEmpty();
  }
}
