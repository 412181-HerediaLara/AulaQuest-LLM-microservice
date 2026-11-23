package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.AssistantTurnCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AssistantTurnCredentialPort.TurnCredential;
import ar.edu.utn.frc.tup.piv.llm.application.service.StudentKeyRouting;
import ar.edu.utn.frc.tup.piv.llm.application.service.StudentKeyRouting.ChoiceRequest;
import ar.edu.utn.frc.tup.piv.llm.application.service.StudentKeyRouting.CredentialChoice;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.Assistance;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** La credencial fija de cada turno contra PostgreSQL real: se identifica por organización, alumno,
 * intento y turno, y su decisión se serializa por turno. */
class AssistantTurnCredentialIT extends AbstractIntegrationIT {
  private static final String THEN = "STUDENT_THEN_SYSTEM";
  private static final String ONLY = "STUDENT_ONLY";

  @Autowired private AssistantTurnCredentialPort turns;
  @Autowired private StudentKeyRouting routing;
  @Autowired private PlatformTransactionManager transactions;

  private UUID catalogOpenAi;
  private final UUID student = UUID.randomUUID();
  private final UUID course = UUID.randomUUID();
  private final UUID attempt = UUID.randomUUID();
  private final UUID systemCredential = UUID.randomUUID();
  private final UUID studentCredential = UUID.randomUUID();
  private final UUID deployment = UUID.randomUUID();

  @BeforeEach
  void fixture() throws Exception {
    var secret = crypto.encrypt("{\"apiKey\":\"sk-turn-RAWSECRET-0123456789\"}");
    String configuration = json.writeValueAsString(Map.of("baseUrl", "http://127.0.0.1:1/v1"));
    jdbc.update("insert into llm.provider_credentials(organization_id,id,provider_key,display_name,"
        + "public_configuration,encrypted_secrets,secret_nonce,secret_mask,created_by_user_id,state)"
        + " values (?,?,'openai-compatible',?,?::jsonb,?,?,'sk-t...6789',?,'ACTIVE')",
        TestOrganization.ID, systemCredential, "Sistema " + systemCredential, configuration, secret.value(),
        secret.nonce(), TEACHER);
    // El modelo que el curso fija para la key del alumno es del catálogo BYOK.
    ByokCatalogSeed.catalogModel(jdbc, deployment, TEACHER, TestOrganization.ID, null, "openai-compatible",
        "{\"baseUrl\":\"https://api.openai.com/v1\"}", "pinned-model");
    jdbc.update("insert into llm.provider_credentials(organization_id,id,provider_key,display_name,"
        + "public_configuration,encrypted_secrets,secret_nonce,secret_mask,created_by_user_id,state,scope,"
        + "owner_user_id) values (?,?,'openai-compatible','Asistente OpenAI',?::jsonb,?,?,'sk-t...6789',?,'ACTIVE',"
        + "'STUDENT',?)", TestOrganization.ID, studentCredential, configuration, secret.value(), secret.nonce(),
        student, student);
    jdbc.update("insert into llm.student_assistant_key(id,organization_id,student_id,provider,credential_id,"
        + "status,consent_version,consent_accepted_at,created_at) values (?,?,?,'openai',?,'ACTIVE','byok-v1',now(),"
        + "now())", UUID.randomUUID(), TestOrganization.ID, student, studentCredential);
    jdbc.update("insert into llm.course_student_key_policy(organization_id,course_cohort_id,practice_mode,"
        + "assessment_mode,updated_by,updated_at) values (?,?,?,'SYSTEM_ONLY',?,now())",
        TestOrganization.ID, course, ONLY, TEACHER);
    jdbc.update("insert into llm.course_student_key_model(organization_id,course_cohort_id,provider,model_id,"
        + "deployment_id,position) values (?,?,'openai','pinned-model',?,0)", TestOrganization.ID, course,
        deployment);
    jdbc.update("insert into llm.byok_enabled_model(organization_id,deployment_id,tutor_enabled,code_agent_enabled,"
        + "updated_by,updated_at,accepted_for_assisted_levels,accepted_by,accepted_at)"
        + " values (?,?,false,true,?,now(),true,?,now())", TestOrganization.ID, deployment, TEACHER, TEACHER);
    catalogOpenAi = ByokCatalogSeed.openAi(jdbc, TEACHER);
    ByokCatalogSeed.enableStudentKeys(jdbc, TestOrganization.ID);
  }

  @AfterEach
  void cleanUp() {
    ByokCatalogSeed.withdraw(jdbc, catalogOpenAi);
    jdbc.update("delete from llm.assistant_turn_credential where student_id = ?", student);
    jdbc.update("delete from llm.course_student_key_policy where course_cohort_id = ?", course);
    jdbc.update("delete from llm.student_assistant_key where student_id = ?", student);
    jdbc.update("delete from llm.byok_enabled_model where deployment_id = ?", deployment);
    jdbc.update("delete from llm.model_deployments where id = ?", deployment);
    ByokCatalogSeed.dropEmptyProviders(jdbc);
    jdbc.update("delete from llm.provider_credentials where id in (?, ?)", systemCredential, studentCredential);
  }

  private TurnCredential row(UUID attemptId, String turn, String scope) {
    return new TurnCredential(TestOrganization.ID, turn, student, course, scope, null, null, null, null,
        Instant.now(), attemptId, null, null, null, null);
  }

  private ChoiceRequest request(UUID attemptId, String turn, String mode) {
    return new ChoiceRequest(TestOrganization.ID, AiCallDomain.ASSISTANT, Assistance.ASSISTED,
        Assistance.ASSISTED.modelFunction(), student, attemptId, course, "PRACTICE", mode, turn);
  }

  private int rows(String turn) {
    return jdbc.queryForObject("select count(*) from llm.assistant_turn_credential where student_id = ?"
        + " and turn_id = ?", Integer.class, student, turn);
  }

  @Test
  void aTurnIdReusedInAnotherAttemptDoesNotRecoverTheRowOfTheFirstOne() {
    UUID other = UUID.randomUUID();

    assertThat(turns.insertIfAbsent(row(attempt, "turn-1", "SYSTEM"))).isTrue();
    assertThat(turns.insertIfAbsent(row(attempt, "turn-1", "STUDENT"))).isFalse();
    assertThat(turns.find(TestOrganization.ID, student, other, "turn-1")).isEmpty();
    assertThat(turns.insertIfAbsent(row(other, "turn-1", "STUDENT"))).isTrue();

    assertThat(turns.find(TestOrganization.ID, student, attempt, "turn-1")).get()
        .extracting(TurnCredential::credentialScope).isEqualTo("SYSTEM");
    assertThat(turns.find(TestOrganization.ID, student, other, "turn-1")).get()
        .extracting(TurnCredential::credentialScope).isEqualTo("STUDENT");
    assertThat(turns.find(TestOrganization.ID, student, "turn-1")).isEmpty();
    assertThat(rows("turn-1")).isEqualTo(2);
  }

  @Test
  void aRowWithoutAttemptKeepsItsOwnIdentityAndIsNotDuplicated() {
    assertThat(turns.insertIfAbsent(row(null, "turn-old", "SYSTEM"))).isTrue();
    assertThat(turns.insertIfAbsent(row(null, "turn-old", "STUDENT"))).isFalse();

    assertThat(turns.find(TestOrganization.ID, student, "turn-old")).isPresent();
    assertThat(turns.find(TestOrganization.ID, student, attempt, "turn-old")).isEmpty();
  }

  @Test
  void theLockOfATurnBlocksAnotherTransactionOfTheSameTurnUntilTheFirstEnds() throws Exception {
    var template = new TransactionTemplate(transactions);
    var held = new CountDownLatch(1);
    var release = new CountDownLatch(1);
    ExecutorService pool = Executors.newFixedThreadPool(3);
    try {
      Future<?> first = pool.submit(() -> template.executeWithoutResult(status -> {
        turns.lockTurn(TestOrganization.ID, student, attempt, "turn-1");
        held.countDown();
        await(release);
      }));
      assertThat(held.await(10, TimeUnit.SECONDS)).isTrue();
      Future<?> second = pool.submit(() -> template.executeWithoutResult(
          status -> turns.lockTurn(TestOrganization.ID, student, attempt, "turn-1")));
      Future<?> otherTurn = pool.submit(() -> template.executeWithoutResult(
          status -> turns.lockTurn(TestOrganization.ID, student, attempt, "turn-2")));

      otherTurn.get(10, TimeUnit.SECONDS);
      assertThatThrownBy(() -> second.get(500, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
      release.countDown();
      first.get(10, TimeUnit.SECONDS);
      second.get(10, TimeUnit.SECONDS);
    } finally {
      release.countDown();
      pool.shutdownNow();
    }
  }

  @Test
  void twoConcurrentStepsOfTheSameStudentOnlyTurnEndWithTheSameChoiceAndOneRow() throws Exception {
    ExecutorService pool = Executors.newFixedThreadPool(2);
    try {
      for (int round = 0; round < 10; round++) {
        String turn = "turn-" + round;
        var barrier = new CyclicBarrier(2);
        List<Future<CredentialChoice>> results = new ArrayList<>();
        for (int step = 0; step < 2; step++) {
          results.add(pool.submit(() -> {
            barrier.await(10, TimeUnit.SECONDS);
            return routing.choose(request(attempt, turn, ONLY));
          }));
        }
        CredentialChoice first = results.get(0).get(30, TimeUnit.SECONDS);
        CredentialChoice second = results.get(1).get(30, TimeUnit.SECONDS);

        assertThat(first.student()).isTrue();
        assertThat(second).isEqualTo(first);
        assertThat(first.credentialId()).isEqualTo(studentCredential);
        assertThat(rows(turn)).isEqualTo(1);
      }
    } finally {
      pool.shutdownNow();
    }
  }

  @Test
  void theChoiceIsStoredWithTheSecretVersionTheTurnStartedWith() {
    jdbc.update("update llm.student_assistant_key set secret_version = 4 where student_id = ?", student);

    routing.choose(request(attempt, "turn-1", THEN));

    assertThat(turns.find(TestOrganization.ID, student, attempt, "turn-1")).get()
        .extracting(TurnCredential::secretVersion, TurnCredential::credentialId, TurnCredential::deploymentId)
        .containsExactly(4, studentCredential, deployment);
  }

  private static void await(CountDownLatch latch) {
    try {
      latch.await(30, TimeUnit.SECONDS);
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
    }
  }
}
