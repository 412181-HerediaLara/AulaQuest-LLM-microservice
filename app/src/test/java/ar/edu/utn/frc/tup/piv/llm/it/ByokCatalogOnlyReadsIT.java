package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ByokModelPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ByokModelPort.ByokModel;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseStudentKeyPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentAssistantKeyPort;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.StudentKeyCatalog;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.annotation.Transactional;

/** BYOK sale solo de su catálogo (y de Codex): un modelo de las credenciales de la organización no aparece en
 * ninguna lectura, aunque tenga marca del ADMIN o esté fijado. Cada test usa una organización propia. */
@Transactional
@TestPropertySource(properties = "llm.student-keys.admitted-providers=openai")
class ByokCatalogOnlyReadsIT extends AbstractIntegrationIT {
  private static final String OPENAI = "{\"baseUrl\":\"https://api.openai.com/v1\"}";
  private final UUID organization = UUID.randomUUID();
  private final UUID course = UUID.randomUUID();
  private final UUID otherCourse = UUID.randomUUID();
  @Autowired private ByokModelPort models;
  @Autowired private CourseStudentKeyPolicyPort policies;
  @Autowired private StudentAssistantKeyPort keys;
  @Autowired private StudentKeyCatalog catalog;
  private UUID credentialModel;
  private UUID catalogModel;

  @BeforeEach
  void seed() {
    ByokCatalogSeed.enableStudentKeys(jdbc, organization);
    credentialModel = ByokCatalogSeed.credentialModel(jdbc, TEACHER, organization, "openai-compatible", OPENAI,
        "gpt-from-credential");
    catalogModel = ByokCatalogSeed.catalogModel(jdbc, TEACHER, organization, null, "openai-compatible", OPENAI,
        "gpt-from-catalog");
    mark(credentialModel);
    mark(catalogModel);
  }

  private void mark(UUID deployment) {
    jdbc.update("insert into llm.byok_enabled_model(organization_id,deployment_id,tutor_enabled,code_agent_enabled,"
        + "updated_by,updated_at,accepted_for_assisted_levels,accepted_by,accepted_at)"
        + " values (?,?,false,true,?,now(),true,?,now())", organization, deployment, TEACHER, TEACHER);
  }

  @Test
  void theAdminListingHasOnlyCatalogModels() {
    assertThat(models.list(organization)).extracting(ByokModel::deploymentId).containsExactly(catalogModel);
  }

  @Test
  void theCoursePolicyOffersOnlyCatalogModels() {
    assertThat(policies.availableModels(organization, course, List.of("openai")))
        .extracting(CourseStudentKeyPolicyPort.AvailableModel::deploymentId).containsExactly(catalogModel);
    assertThat(policies.availableByFunction(organization, course, List.of("openai")))
        .extracting(CourseStudentKeyPolicyPort.FunctionModel::deploymentId).containsExactly(catalogModel);
  }

  @Test
  void theStudentChainIgnoresTheMarksOfCredentialModels() {
    List<UUID> both = List.of(credentialModel, catalogModel);

    assertThat(keys.enabledDeployments(organization, "code_agent", both)).containsExactly(catalogModel);
    assertThat(keys.retentionOf(organization, both)).containsOnlyKeys(catalogModel);
  }

  @Test
  void theAdmittedProvidersComeFromTheCatalogOfTheOrganizationAndOfTheStudentCourses() {
    UUID groqOfTheCourse = ByokCatalogSeed.catalogModel(jdbc, TEACHER, organization, otherCourse,
        "openai-compatible", "{\"baseUrl\":\"https://api.groq.com/openai/v1\"}", "llama-course");
    mark(groqOfTheCourse);
    ByokCatalogSeed.credentialModel(jdbc, TEACHER, organization, "openai-compatible",
        "{\"baseUrl\":\"https://api.deepseek.com/v1\"}", "deepseek-from-credential");

    assertThat(catalog.admittedIds(organization)).containsExactly("openai");
    assertThat(catalog.admittedIds(organization, Set.of(otherCourse))).containsExactlyInAnyOrder("openai",
        "api-groq-com");
    assertThat(catalog.admittedIds(organization, Set.of(course))).containsExactly("openai");
  }
}
