package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ByokModelPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ByokModelPort.ByokModel;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ByokModelPort.Mark;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ByokProviderPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ByokProviderPort.CatalogProvider;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ByokProviderPort.NewProvider;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseStudentKeyPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentAssistantKeyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentKeySettingsPort;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.RetentionClass;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.annotation.Transactional;

/** Modelos de catálogo sin credencial contra Postgres: alcance de organización y de curso, URL efectiva, marcas,
 * bajas y que las consultas de siempre (credencial y Codex) sigan igual. */
@Transactional
class ByokCatalogPersistenceIT extends AbstractIntegrationIT {
  private static final Instant NOW = Instant.parse("2026-11-21T10:00:00Z");
  private static final String URL = "https://api.catalog-llm.test/v1";
  private static final String PROVIDER = "api-catalog-llm-test";
  private static final List<String> ADMITTED = List.of(PROVIDER, "chatgpt-codex", "api-credential-llm-test");

  @Autowired private ByokModelPort models;
  @Autowired private ByokProviderPort providers;
  @Autowired private CourseStudentKeyPolicyPort policies;
  @Autowired private StudentAssistantKeyPort keys;
  @Autowired private StudentKeySettingsPort settings;

  private final UUID organization = UUID.randomUUID();
  private final UUID course = UUID.randomUUID();
  private final UUID actor = UUID.randomUUID();
  private CatalogProvider orgProvider;

  @BeforeEach
  void provider() {
    orgProvider = providers.create(organization, new NewProvider(null, PROVIDER, "Catálogo", URL, null), actor, NOW);
  }

  private List<UUID> listed(UUID org) {
    return models.list(org).stream().map(ByokModel::deploymentId).toList();
  }

  private List<UUID> availableFor(UUID courseId) {
    return policies.availableModels(organization, courseId, ADMITTED).stream()
        .map(CourseStudentKeyPolicyPort.AvailableModel::deploymentId).toList();
  }

  @Test
  void anOrganizationModelHasTheProviderIdTheEffectiveUrlAndNoMarks() {
    ByokModel added = models.addProviderModel(organization, orgProvider.id(), null, "model-a");

    assertThat(added.provider()).isEqualTo(PROVIDER);
    assertThat(added.origin().baseUrl()).isEqualTo(URL);
    assertThat(added.origin().providerKey()).isEqualTo("openai-compatible");
    assertThat(added.marked()).isFalse();
    assertThat(models.list(organization)).extracting(ByokModel::deploymentId).containsExactly(added.deploymentId());
    assertThat(models.catalogModel(organization, added.deploymentId())).isPresent();
    assertThat(models.existing(organization, Set.of(added.deploymentId()))).containsExactly(added.deploymentId());
    assertThat(models.providerModelExists(organization, PROVIDER, null, "model-a")).isTrue();
    assertThat(models.providerModelExists(organization, PROVIDER, course, "model-a")).isFalse();
    assertThat(models.countCatalogModels(organization, null)).isEqualTo(1);
    assertThat(providers.modelCounts(organization)).containsEntry(orgProvider.id(), 1);
  }

  @Test
  void aCourseModelIsOnlyVisibleWithItsCourse() {
    UUID other = UUID.randomUUID();
    ByokModel orgModel = models.addProviderModel(organization, orgProvider.id(), null, "model-org");
    ByokModel courseModel = models.addProviderModel(organization, orgProvider.id(), course, "model-course");

    assertThat(listed(organization)).containsExactly(orgModel.deploymentId());
    assertThat(models.catalogModel(organization, courseModel.deploymentId())).isEmpty();
    assertThat(models.listCourse(organization, course)).extracting(ByokModel::deploymentId)
        .containsExactly(courseModel.deploymentId());
    assertThat(models.listCourse(organization, other)).isEmpty();
    assertThat(availableFor(course)).containsExactlyInAnyOrder(orgModel.deploymentId(), courseModel.deploymentId());
    assertThat(availableFor(other)).containsExactly(orgModel.deploymentId());
    assertThat(models.countCatalogModels(organization, course)).isEqualTo(1);
    assertThat(models.countCatalogModels(organization, null)).isEqualTo(1);
    assertThat(models.providerModelExists(organization, PROVIDER, course, "model-course")).isTrue();
    assertThat(providers.modelCounts(organization)).containsEntry(orgProvider.id(), 1);
  }

  @Test
  void aCourseProviderServesOnlyItsOwnCourse() {
    CatalogProvider own = providers.create(organization,
        new NewProvider(course, "api-own-llm-test", "Propio", "https://api.own-llm.test/v1", null), actor, NOW);
    ByokModel model = models.addProviderModel(organization, own.id(), course, "model-own");

    assertThat(model.origin().baseUrl()).isEqualTo("https://api.own-llm.test/v1");
    assertThat(policies.availableModels(organization, course, List.of("api-own-llm-test")))
        .extracting(CourseStudentKeyPolicyPort.AvailableModel::deploymentId).containsExactly(model.deploymentId());
    assertThat(policies.availableModels(organization, UUID.randomUUID(), List.of("api-own-llm-test"))).isEmpty();
  }

  @Test
  void theMarkOfACatalogModelMakesItAvailableByFunctionWithItsRetention() {
    ByokModel model = models.addProviderModel(organization, orgProvider.id(), null, "model-marked");

    models.markCatalogModel(organization, model.deploymentId(), RetentionClass.UNKNOWN, true, actor, NOW);

    assertThat(policies.availableByFunction(organization, course, ADMITTED)).singleElement().satisfies(found -> {
      assertThat(found.deploymentId()).isEqualTo(model.deploymentId());
      assertThat(found.function()).isEqualTo(CourseStudentKeyPolicyPort.CODE_AGENT);
      assertThat(found.retentionClass()).isEqualTo(RetentionClass.UNKNOWN);
      assertThat(found.acceptedForAssistedLevels()).isTrue();
    });
    assertThat(keys.enabledDeployments(organization, "code_agent", List.of(model.deploymentId())))
        .containsExactly(model.deploymentId());
    assertThat(keys.retentionOf(organization, List.of(model.deploymentId()))).containsKey(model.deploymentId());
    assertThat(models.list(organization)).singleElement().satisfies(found -> {
      assertThat(found.codeAgentEnabled()).isTrue();
      assertThat(found.policy().acceptedForAssistedLevels()).isTrue();
      assertThat(found.policy().acceptedBy()).isEqualTo(actor);
    });
  }

  @Test
  void anUnmarkedCatalogModelIsNotAvailableByFunction() {
    models.addProviderModel(organization, orgProvider.id(), null, "model-unmarked");

    assertThat(policies.availableByFunction(organization, course, ADMITTED)).isEmpty();
  }

  @Test
  void replaceKeepsTheMarksOfCourseDeployments() {
    ByokModel orgModel = models.addProviderModel(organization, orgProvider.id(), null, "model-org");
    ByokModel courseModel = models.addProviderModel(organization, orgProvider.id(), course, "model-course");
    models.markCatalogModel(organization, orgModel.deploymentId(), RetentionClass.UNKNOWN, true, actor, NOW);
    models.markCatalogModel(organization, courseModel.deploymentId(), RetentionClass.UNKNOWN, true, actor, NOW);

    models.replace(organization, List.of(), actor, NOW);

    assertThat(count("select count(*) from llm.byok_enabled_model where deployment_id = ?",
        orgModel.deploymentId())).isZero();
    assertThat(count("select count(*) from llm.byok_enabled_model where deployment_id = ?",
        courseModel.deploymentId())).isEqualTo(1);
    assertThat(models.listCourse(organization, course)).singleElement()
        .satisfies(found -> assertThat(found.policy().acceptedForAssistedLevels()).isTrue());
  }

  @Test
  void replaceKeepsWhoAcceptedACatalogModel() {
    ByokModel model = models.addProviderModel(organization, orgProvider.id(), null, "model-accepted");
    models.markCatalogModel(organization, model.deploymentId(), RetentionClass.UNKNOWN, true, actor, NOW);

    models.replace(organization, List.of(new Mark(model.deploymentId(), false, true, RetentionClass.UNKNOWN, true,
        ByokModelPort.PROBE_MODELS)), UUID.randomUUID(), NOW.plusSeconds(60));

    assertThat(models.list(organization)).singleElement()
        .satisfies(found -> assertThat(found.policy().acceptedBy()).isEqualTo(actor));
  }

  @Test
  void anUnreferencedModelIsDeletedAndAReferencedOneIsDisabled() {
    ByokModel free = models.addProviderModel(organization, orgProvider.id(), null, "model-free");
    ByokModel used = models.addProviderModel(organization, orgProvider.id(), course, "model-used");
    models.markCatalogModel(organization, used.deploymentId(), RetentionClass.UNKNOWN, true, actor, NOW);
    jdbc.update("insert into llm.function_model_config (organization_id, function, model_deployment_id, enabled,"
        + " updated_at) values (?, 'agent', ?, true, now())", organization, used.deploymentId());

    assertThat(models.removeCatalogModel(organization, free.deploymentId())).isTrue();
    assertThat(models.removeCatalogModel(organization, used.deploymentId())).isTrue();
    assertThat(models.removeCatalogModel(UUID.randomUUID(), used.deploymentId())).isFalse();

    assertThat(count("select count(*) from llm.model_deployments where id = ?", free.deploymentId())).isZero();
    assertThat(jdbc.queryForObject("select state from llm.model_deployments where id = ?", String.class,
        used.deploymentId())).isEqualTo("DISABLED");
    assertThat(availableFor(course)).isEmpty();
    assertThat(models.providerModelExists(organization, PROVIDER, course, "model-used")).isFalse();
  }

  @Test
  void removingAProviderRemovesItsModelsAndHidesTheDeployments() {
    ByokModel orgModel = models.addProviderModel(organization, orgProvider.id(), null, "model-org");
    ByokModel courseModel = models.addProviderModel(organization, orgProvider.id(), course, "model-course");

    assertThat(models.removeProviderModels(organization, orgProvider.id())).isEqualTo(2);
    assertThat(providers.remove(organization, orgProvider.id(), NOW)).isTrue();

    assertThat(count("select count(*) from llm.model_deployments where id in (?)", orgModel.deploymentId()))
        .isZero();
    assertThat(count("select count(*) from llm.model_deployments where id in (?)", courseModel.deploymentId()))
        .isZero();
    assertThat(models.list(organization)).isEmpty();
  }

  @Test
  void aDisabledProviderHidesItsDeploymentsEvenIfTheyRemain() {
    ByokModel model = models.addProviderModel(organization, orgProvider.id(), null, "model-orphan");
    models.markCatalogModel(organization, model.deploymentId(), RetentionClass.UNKNOWN, true, actor, NOW);

    providers.remove(organization, orgProvider.id(), NOW);

    assertThat(models.list(organization)).isEmpty();
    assertThat(availableFor(course)).isEmpty();
    assertThat(policies.availableByFunction(organization, course, ADMITTED)).isEmpty();
    assertThat(keys.enabledDeployments(organization, "code_agent", List.of(model.deploymentId()))).isEmpty();
  }

  @Test
  void aModelOfAnotherOrganizationIsInvisible() {
    ByokModel model = models.addProviderModel(organization, orgProvider.id(), null, "model-a");

    assertThat(listed(UUID.randomUUID())).doesNotContain(model.deploymentId());
    assertThat(models.catalogModel(UUID.randomUUID(), model.deploymentId())).isEmpty();
  }

  @Test
  void codexStaysInTheCatalogAndCredentialDeploymentsAreNoLongerByok() {
    ByokModel codex = models.addCatalogModel(organization, "gpt-codex-x");
    UUID credential = UUID.randomUUID();
    jdbc.update("insert into llm.provider_credentials (id, provider_key, display_name, public_configuration,"
        + " secret_mask, created_by_user_id, state, scope, secret_source, secret_ref, secret_version,"
        + " organization_id) values (?, 'openai-compatible', 'Credencial', '{\"baseUrl\":\"https://api.credential-llm.test/v1/\"}'::jsonb,"
        + " 'x', ?, 'ACTIVE', 'GLOBAL'::llm.provider_credential_scope, 'VAULT', 'tpi/it/x', 1, ?)",
        credential, actor, organization);
    UUID viaCredential = UUID.randomUUID();
    jdbc.update("insert into llm.model_deployments(id,provider_key,model_id,model_version,state,capabilities,"
        + "credential_id,organization_id) values (?,'openai-compatible','cred-model','cred-model','ENABLED',"
        + "'{\"kind\":\"chat\"}'::jsonb,?,?)", viaCredential, credential, organization);
    models.addProviderModel(organization, orgProvider.id(), null, "model-catalog");

    assertThat(models.list(organization)).filteredOn(found -> !PROVIDER.equals(found.provider()))
        .extracting(ByokModel::deploymentId).containsExactly(codex.deploymentId());
    assertThat(availableFor(course)).contains(codex.deploymentId()).doesNotContain(viaCredential);
    assertThat(models.catalogModel(organization, codex.deploymentId())).isPresent();
    assertThat(models.catalogModel(organization, viaCredential)).isEmpty();
    assertThat(models.removeCatalogModel(organization, viaCredential)).isFalse();
  }

  @Test
  void aCatalogDeploymentCanBeNativeButNotCodexOrCarryACredential() {
    String insert = "insert into llm.model_deployments(id,provider_key,model_id,model_version,state,capabilities,"
        + "organization_id,byok_provider_id) values (?,?,'m','m','ENABLED','{\"kind\":\"chat\"}'::jsonb,?,?)";
    assertThat(jdbc.update(insert, UUID.randomUUID(), "gemini", organization, orgProvider.id())).isEqualTo(1);
    assertThat(jdbc.update(insert, UUID.randomUUID(), "anthropic", organization, orgProvider.id())).isEqualTo(1);
    assertThatThrownBy(() -> jdbc.update(insert, UUID.randomUUID(), "chatgpt-codex", organization,
        orgProvider.id())).isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  void teachersCanAddIsOffByDefaultAndIndependentFromTheOrganizationSwitch() {
    assertThat(settings.teachersCanAdd(organization)).isFalse();

    settings.saveTeachersCanAdd(organization, true, actor, NOW);

    assertThat(settings.teachersCanAdd(organization)).isTrue();
    assertThat(settings.find(organization)).hasValueSatisfying(found -> assertThat(found.enabled()).isFalse());

    settings.save(new StudentKeySettingsPort.Settings(organization, true, null, actor, NOW));

    assertThat(settings.teachersCanAdd(organization)).isTrue();
    assertThat(settings.find(organization)).hasValueSatisfying(found -> assertThat(found.enabled()).isTrue());

    settings.saveTeachersCanAdd(organization, false, actor, NOW);

    assertThat(settings.teachersCanAdd(organization)).isFalse();
    assertThat(settings.find(organization)).hasValueSatisfying(found -> assertThat(found.enabled()).isTrue());
  }

  @Test
  void aRepeatedModelIsFoundByThePublicProviderIdAcrossProviderRows() {
    // El curso creó su propia fila con el mismo id público que el proveedor de la organización.
    CatalogProvider ofCourse = providers.create(organization, new NewProvider(course, PROVIDER, "Curso", URL, null),
        actor, NOW);
    models.addProviderModel(organization, ofCourse.id(), course, "model-shared");

    assertThat(models.providerModelExists(organization, PROVIDER, course, "model-shared")).isTrue();
    assertThat(models.providerModelExists(organization, PROVIDER, null, "model-shared")).isFalse();
    assertThat(models.providerModelExists(organization, "api-other-llm-test", course, "model-shared")).isFalse();
    assertThat(models.courseCopies(organization, PROVIDER, "model-shared")).hasSize(1);
    assertThat(models.courseCopies(organization, PROVIDER, "model-other")).isEmpty();
  }

  @Test
  void promotingCourseCopiesRepointsTheirPinsAndTakesThemOutOfTheCatalog() {
    UUID other = UUID.randomUUID();
    CatalogProvider ofCourse = providers.create(organization, new NewProvider(course, PROVIDER, "Curso", URL, null),
        actor, NOW);
    ByokModel copyA = models.addProviderModel(organization, ofCourse.id(), course, "model-shared");
    ByokModel copyB = models.addProviderModel(organization, orgProvider.id(), other, "model-shared");
    pin(course, copyA.deploymentId(), 0);
    pin(other, copyB.deploymentId(), 3);
    ByokModel target = models.addProviderModel(organization, orgProvider.id(), null, "model-shared");

    models.promoteCourseCopies(organization, models.courseCopies(organization, PROVIDER, "model-shared"),
        target.deploymentId());

    assertThat(models.courseCopies(organization, PROVIDER, "model-shared")).isEmpty();
    assertThat(count("select count(*) from llm.model_deployments where id = ?", copyA.deploymentId())).isZero();
    assertThat(count("select count(*) from llm.model_deployments where id = ?", copyB.deploymentId())).isZero();
    assertThat(jdbc.queryForList("select deployment_id from llm.course_student_key_model where organization_id = ?"
        + " order by position", UUID.class, organization))
        .containsExactly(target.deploymentId(), target.deploymentId());
    assertThat(jdbc.queryForObject("select position from llm.course_student_key_model where course_cohort_id = ?",
        Integer.class, other)).isEqualTo(3);
  }

  @Test
  void aCourseThatAlreadyPinsTheOrganizationModelKeepsASinglePin() {
    ByokModel copy = models.addProviderModel(organization, orgProvider.id(), course, "model-shared");
    ByokModel target = models.addProviderModel(organization, orgProvider.id(), null, "model-shared");
    pin(course, copy.deploymentId(), 0);
    pin(course, target.deploymentId(), 1);

    models.promoteCourseCopies(organization, List.of(copy.deploymentId()), target.deploymentId());

    assertThat(jdbc.queryForList("select deployment_id from llm.course_student_key_model where course_cohort_id = ?",
        UUID.class, course)).containsExactly(target.deploymentId());
  }

  private void pin(UUID courseId, UUID deploymentId, int position) {
    jdbc.update("insert into llm.course_student_key_policy (organization_id, course_cohort_id, practice_mode,"
        + " assessment_mode, updated_by, updated_at) values (?, ?, 'STUDENT_ONLY', 'SYSTEM_ONLY', ?, now())"
        + " on conflict (organization_id, course_cohort_id) do nothing", organization, courseId, actor);
    jdbc.update("insert into llm.course_student_key_model (organization_id, course_cohort_id, provider, model_id,"
        + " deployment_id, position, function) values (?, ?, ?, 'model-shared', ?, ?, 'code_agent')",
        organization, courseId, PROVIDER, deploymentId, position);
  }

  private int count(String sql, UUID id) {
    Integer found = jdbc.queryForObject(sql, Integer.class, id);
    return found == null ? 0 : found;
  }
}
