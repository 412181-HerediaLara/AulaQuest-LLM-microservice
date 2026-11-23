package ar.edu.utn.frc.tup.piv.llm.it;

import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;

import ar.edu.utn.frc.tup.p4.authz.PermissionSnapshot;
import ar.edu.utn.frc.tup.p4.authz.PermissionSource;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseAiModePort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import ar.edu.utn.frc.tup.piv.llm.support.GatewayHeaders;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * Base de los tests de integración: app completa contra un PostgreSQL (pgvector) real con todas las
 * migraciones Flyway. El contenedor es único por JVM y se comparte entre clases (arranca una vez).
 * Requiere Docker; el gate de cobertura de `mvn verify` cuenta con estos tests.
 */
@SpringBootTest(
    properties = {
      "llm.credentials.master-key=MDEyMzQ1Njc4OTAxMjM0NTY3ODkwMTIzNDU2Nzg5MDE=",
      "llm.scheduling.enabled=false",
      // Los manuales y la pregunta de ayuda usan el proveedor determinístico en vez del ONNX local.
      "llm.help.embedding.provider=fake",
      "app.jwks-refresh-ms=3600000",
      "spring.task.scheduling.enabled=false",
      // spring.task.scheduling.enabled no apaga @Scheduled: espaciamos los workers para que no le
      // roben corridas/evaluaciones en cola a los tests que las manejan a mano.
      "llm.calibrations.dispatch-delay-ms=3600000",
      // Los IT de verificación reclaman y completan ventanas con su worker manual.
      "llm.calibrations.verification-poll-ms=3600000",
      // fixedDelay no evita la primera pasada al arrancar el contexto: sin esto el scheduler le
      // gana la ventana al worker manual de PeriodicVerificationWindowConcurrencyIT.
      "llm.calibrations.verification-initial-delay-ms=3600000",

      // El reintento de intentos diferidos (US #369) lo maneja a mano su IT.
      "llm.evaluation.deferred-retry.delay-ms=3600000",
      "llm.evaluation.deferred-retry.initial-delay-ms=3600000",
      // El shadow (E-31) también lo maneja a mano su IT; fixedDelay no evita su primera ejecución.
      "llm.shadow.enabled=false",
      "llm.shadow.dispatch-delay-ms=3600000",
      // El worker de ingesta RAG tampoco debe levantar los jobs que cada IT arma a mano.
      "llm.rag.worker-delay-ms=3600000",
      // El heartbeat no debe renovar jobs RUNNING que los IT de recuperación fuerzan como viejos.
      "llm.rag.worker-heartbeat-ms=3600000",
      // fixedDelay no evita la primera pasada al arrancar el contexto: sin esto el scheduler le roba
      // el job a los ITs que manejan el worker a mano (RagIngestionRetryFlowIT).
      "llm.rag.worker-initial-delay-ms=3600000",
      // El worker de PDF del cuaderno (SDD 22) le robaría a NotebookSummaryPdfIT los trabajos que
      // reclama a mano: los contextos con el cuaderno prendido comparten la base.
      "llm.agent.notebook.pdf.worker-delay-ms=3600000",
      // El worker de re-moderación (EP-08) reclama TODA la cola: si corriera de fondo le robaría los
      // trabajos a los ITs que lo manejan a mano (ModerationQueueRecoveryIT).
      "llm.moderation.queue.poll-delay-ms=3600000",
      // La política activa de la base (MOD-H10a) es compartida entre ITs: recargarla de fondo le
      // cambiaría la severidad a los que no la activaron. Solo su IT lo prende.
      "llm.moderation.policy.refresh-enabled=false",
      "llm.provider.fake.enabled=true",
      // El registro de llamadas de IA se escribe en el mismo hilo para que los ITs lo lean ya.
      "llm.consumption.async-persist=false",
      // Each IT drives the authoring worker manually; otherwise it would steal requests.
      "llm.authoring.poll-delay-ms=3600000"
    })
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestCourseOwnershipConfiguration.class)
public abstract class AbstractIntegrationIT {

  protected static final java.util.UUID TEACHER =
      java.util.UUID.fromString("11111111-1111-1111-1111-111111111111");

  @org.springframework.beans.factory.annotation.Autowired
  protected org.springframework.test.web.servlet.MockMvc mvc;

  @org.springframework.beans.factory.annotation.Autowired
  protected com.fasterxml.jackson.databind.ObjectMapper json;

  @org.springframework.beans.factory.annotation.Autowired
  protected org.springframework.jdbc.core.JdbcTemplate jdbc;

  @org.springframework.beans.factory.annotation.Autowired
  protected ar.edu.utn.frc.tup.piv.llm.adapter.out.ai.EncryptedSecretService crypto;

  @org.springframework.beans.factory.annotation.Autowired
  protected ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext organizationScope;

  private ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext.Binding organizationBinding;

  private final java.util.Set<String> tablesWithoutAutoOwnership = new java.util.HashSet<>();

  /**
   * Los ITs invocan casos de uso desde el hilo del test, donde en producción ya actuó el filtro o
   * el listener que fija la organización. Solo afecta a este hilo: un worker en otro hilo sigue
   * teniendo que fijar la suya, y {@link TestCourseOwnershipConfiguration} la oculta a los requests.
   */
  @BeforeEach
  void bindDefaultOrganization() {
    organizationBinding = organizationScope.bindOrganization(TestOrganization.ID);
  }

  @org.junit.jupiter.api.AfterEach
  void releaseDefaultOrganization() {
    organizationBinding.close();
  }

  /**
   * Para los tests que necesitan un curso sin dueño: apaga, hasta el final del test, el registro
   * automático de cursos de {@code registerCoursesOnFirstWrite} en esas tablas.
   * @param tables tablas con curso donde el curso debe seguir sin dueño
   */
  protected void withoutAutoCourseOwnership(String... tables) {
    for (String table : tables) {
      jdbc.execute("alter table llm." + table + " disable trigger a_it_register_course");
      tablesWithoutAutoOwnership.add(table);
    }
  }

  /**
   * Borra filas de {@code llm.ai_call_log}, incluidos los intentos económicos durables que el
   * Gateway escribe con REQUIRES_NEW (V147 los hace indelebles, y una llamada con key del alumno
   * deja uno). La base se comparte entre clases, así que un {@code delete} común falla en cuanto
   * otro IT dejó uno. Se omiten los triggers solo para esta sesión y se quitan antes las filas que
   * apuntan a los intentos; el trigger de producción queda intacto.
   * @param condition condición SQL sobre ai_call_log, o {@code null} para vaciarla
   * @param args parámetros de la condición
   */
  protected void purgeCallLog(String condition, Object... args) {
    String where = condition == null ? "true" : condition;
    String attempts = "(select id from llm.ai_call_log where " + where + ")";
    jdbc.execute((org.springframework.jdbc.core.ConnectionCallback<Void>) connection -> {
      var single = new org.springframework.jdbc.core.JdbcTemplate(
          new org.springframework.jdbc.datasource.SingleConnectionDataSource(connection, true));
      single.execute("set session_replication_role = replica");
      try {
        single.update("delete from llm.gateway_economic_events where attempt_id in " + attempts, args);
        single.update("delete from llm.gateway_economic_attempt_balances where attempt_id in " + attempts, args);
        single.update("update llm.gateway_economic_operations set winning_attempt_id = null"
            + " where winning_attempt_id in " + attempts, args);
        single.update("delete from llm.ai_call_log where " + where, args);
      } finally {
        single.execute("set session_replication_role = default");
      }
      return null;
    });
  }

  @org.junit.jupiter.api.AfterEach
  void restoreAutoCourseOwnership() {
    tablesWithoutAutoOwnership.forEach(
        table -> jdbc.execute("alter table llm." + table + " enable trigger a_it_register_course"));
    tablesWithoutAutoOwnership.clear();
  }

  /**
   * La base se comparte entre clases y los ITs sin transacción dejan sus modelos de catálogo
   * (credencial global activa y despliegue) confirmados. Un IT transaccional que cuenta lo que se
   * ofrece a la organización los vería: para este test, y solo dentro de su transacción (se
   * deshace al terminar), se desactivan las credenciales globales que no son las propias.
   * @param own despliegues que el test sembró y deben seguir ofrecidos
   */
  protected void hideCatalogModelsLeftByOtherTests(java.util.UUID... own) {
    String marks = String.join(",", java.util.Collections.nCopies(own.length, "?"));
    jdbc.update("update llm.provider_credentials set state = 'DISABLED' where state = 'ACTIVE'"
        + " and scope = 'GLOBAL' and id not in (select credential_id from llm.model_deployments where id in ("
        + marks + "))", (Object[]) own);
  }

  /**
   * El objetivo de calibración es uno por organización y la base se comparte entre las clases de
   * un mismo proceso: un objetivo que dejó otro test (sin límites certificados, por ejemplo) le
   * ganaría al que arma este, y lo mismo pasa con un evaluador activo o un trabajo de autoría sin
   * terminar. Cada test parte sin nada de eso y siembra lo suyo.
   */
  @BeforeEach
  void startWithoutEvaluatorLeftovers() {
    jdbc.update("update llm.model_deployments set calibration_target=false where calibration_target");
    jdbc.update("update llm.model_deployments set evaluator_state='CANDIDATE' where evaluator_state='ACTIVE'");
    jdbc.update("delete from llm.evaluator_authoring_jobs where status in ('QUEUED', 'RUNNING')");
  }

  /**
   * Desde V223 una fila con curso sin dueño registrado se rechaza. Los ITs escriben filas de
   * cursos al azar sin pasar por el evento de Cursos: este trigger, solo de test y anterior al
   * que llena la organización, registra el curso como propio de la organización de test.
   */
  @BeforeEach
  void registerCoursesOnFirstWrite() {
    if (jdbc.queryForObject("select to_regprocedure('llm.it_register_course()') is not null", Boolean.class)) {
      return;
    }
    jdbc.execute("""
        CREATE OR REPLACE FUNCTION llm.it_register_course() RETURNS trigger AS $$
        DECLARE course_text TEXT;
        BEGIN
          course_text := to_jsonb(NEW) ->> TG_ARGV[0];
          IF NEW.organization_id IS NULL AND course_text ~ '^[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}$' THEN
            INSERT INTO llm.course_organizations (course_id, organization_id)
            VALUES (course_text::uuid, '%s') ON CONFLICT (course_id) DO NOTHING;
          END IF;
          RETURN NEW;
        END $$ LANGUAGE plpgsql
        """.formatted(TestOrganization.ID));
    jdbc.execute("""
        DO $$
        DECLARE rec RECORD;
        BEGIN
          FOR rec IN
            SELECT t.tgrelid::regclass AS rel, convert_from(substring(t.tgargs FROM 1 FOR length(t.tgargs) - 1), 'UTF8') AS col
              FROM pg_trigger t WHERE t.tgname = 'fill_organization_id' AND NOT t.tgisinternal
          LOOP
            EXECUTE format('DROP TRIGGER IF EXISTS a_it_register_course ON %s', rec.rel);
            EXECUTE format('CREATE TRIGGER a_it_register_course BEFORE INSERT ON %s FOR EACH ROW'
                           ' EXECUTE FUNCTION llm.it_register_course(%L)', rec.rel, rec.col);
          END LOOP;
        END $$
        """);
  }

  /**
   * Registra el curso como propio de la organización de test, como hace el evento de Cursos.
   * @param courseId curso que el test usa
   */
  protected void ownCourse(java.util.UUID courseId) {
    jdbc.update(
        "insert into llm.course_organizations (course_id, organization_id) values (?, ?)"
            + " on conflict (course_id) do nothing",
        courseId,
        TestOrganization.ID);
  }

  @MockitoBean
  protected CourseAiModePort modes;

  /**
   * En el entorno de test Courses no está levantado (o no tiene la cohorte); por defecto todos los
   * ITs asumen modo AI_ENABLED salvo que la prueba configure explícitamente otro valor en {@link #modes}.
   */
  @BeforeEach
  void defaultCourseAiMode() {
    lenient().when(modes.modeOf(any())).thenReturn(CourseAiMode.AI_ENABLED);
  }

  /** Users, que no está levantado: con {@code AUTHZ_MODE=off} solo lo consulta el
   * permiso del alumno delegado ({@code requireDelegatedActor}, que falla cerrado). */
  @MockitoBean
  protected PermissionSource permissions;

  /**
   * Por defecto Users responde el pack de alumno en la organización de test; la prueba
   * que quiera otra respuesta reprograma {@link #permissions}.
   */
  @BeforeEach
  void defaultLearnerPermissions() {
    lenient().when(permissions.load(any())).thenAnswer(call -> {
      java.util.UUID userId = call.getArgument(0);
      java.util.Set<String> granted = TEACHER.equals(userId)
          ? java.util.Set.of(
              "llm.generation.read", "llm.generation.write",
              "llm.golden-set.read", "llm.golden-set.write")
          : java.util.Set.of("llm.my-evaluation.read", "llm.evaluation.appeal");
      return new PermissionSnapshot(
          userId, ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID, 1L, granted);
    });
  }

  protected static final java.util.UUID FAKE_CREDENTIAL =
      java.util.UUID.nameUUIDFromBytes(
          "it-fake-credential".getBytes(java.nio.charset.StandardCharsets.UTF_8));

  /**
   * Desde la V26 `function_model_config` referencia un despliegue real y las semillas 'fake' de
   * tutor/evaluator/embedding se retiraron. Los ITs que invocan modelos (tutor, evaluación de
   * intentos, RAG) necesitan esa asignación: acá se crea una credencial y un despliegue por función
   * con proveedor `fake`, resuelto por el provider runtime fake del SPI, y se asignan por función.
   * El upsert es idempotente para todos los métodos.
   */
  @BeforeEach
  void seedFakeFunctionAssignments() {
    var encrypted = crypto.encrypt("{}");
    jdbc.update(
        "insert into llm.provider_credentials (id, provider_key, display_name,"
            + " public_configuration, encrypted_secrets, secret_nonce, secret_mask,"
            + " created_by_user_id, state, organization_id) values (?, 'fake', 'fake', '{}'::jsonb, ?, ?, 'fake', ?,"
            + " 'ACTIVE', ?) on conflict (id) do nothing",
        FAKE_CREDENTIAL,
        encrypted.value(),
        encrypted.nonce(),
        TEACHER,
        TestOrganization.ID);
    for (String function : java.util.List.of("tutor", "evaluator", "embedding", "moderator")) {
      java.util.UUID deployment = fakeDeployment(function);
      String modelId =
          "evaluator".equals(function) ? "fake-evaluator-v1" : "fake-" + function;
      jdbc.update(
          "insert into llm.model_deployments (id, credential_id, provider_key, adapter_version,"
              + " model_id, model_version, capabilities, evaluator_state, state) values (?, ?, 'fake',"
              + " '1', ?, 'v1', '{}'::jsonb, 'CANDIDATE', 'ENABLED') on conflict (id) do update set"
              + " state='ENABLED'",
          deployment,
          FAKE_CREDENTIAL,
          modelId);
      jdbc.update(
          "insert into llm.function_model_config (organization_id, function, model_deployment_id, enabled,"
              + " updated_at) values (?, ?, ?, true, now()) on conflict (organization_id, function) do update set"
              + " model_deployment_id=excluded.model_deployment_id, enabled=true, updated_at=now()",
          TestOrganization.ID,
          function,
          deployment);
    }
    // Desde V276 el agente no hereda del tutor: usa su propia fila, con el mismo modelo fake.
    jdbc.update(
        "insert into llm.function_model_config (organization_id, function, model_deployment_id, enabled,"
            + " updated_at) values (?, 'agent', ?, true, now()) on conflict (organization_id, function) do update"
            + " set model_deployment_id=excluded.model_deployment_id, enabled=true, updated_at=now()",
        TestOrganization.ID,
        fakeDeployment("tutor"));
  }

  /** Despliegue fake estable por función, para reasignarlo desde un IT sin inventar un FK. */
  protected static java.util.UUID fakeDeployment(String function) {
    return java.util.UUID.nameUUIDFromBytes(
        ("it-fake-deployment-" + function).getBytes(java.nio.charset.StandardCharsets.UTF_8));
  }

  /** Reasigna una función al provider fake usando un model id concreto de test. */
  protected void seedFakeFunctionAssignment(String function, String modelId) {
    var encrypted = crypto.encrypt("{}");
    jdbc.update(
        "insert into llm.provider_credentials (id, provider_key, display_name,"
            + " public_configuration, encrypted_secrets, secret_nonce, secret_mask,"
            + " created_by_user_id, state, organization_id) values (?, 'fake', 'fake', '{}'::jsonb, ?, ?, 'fake', ?,"
            + " 'ACTIVE', ?) on conflict (id) do update set encrypted_secrets=excluded.encrypted_secrets,"
            + " secret_nonce=excluded.secret_nonce, state='ACTIVE'",
        FAKE_CREDENTIAL,
        encrypted.value(),
        encrypted.nonce(),
        TEACHER,
        TestOrganization.ID);
    java.util.UUID deployment =
        java.util.UUID.nameUUIDFromBytes(
            ("it-fake-deployment-" + function + "-" + modelId)
                .getBytes(java.nio.charset.StandardCharsets.UTF_8));
    jdbc.update(
        "insert into llm.model_deployments (id, credential_id, provider_key, adapter_version,"
            + " model_id, model_version, capabilities, evaluator_state) values (?, ?, 'fake',"
            + " '1', ?, 'v1', '{}'::jsonb, 'CANDIDATE') on conflict (id) do update set"
            + " model_id=excluded.model_id, state='ENABLED'",
        deployment,
        FAKE_CREDENTIAL,
        modelId);
    jdbc.update(
        "insert into llm.function_model_config (organization_id, function, model_deployment_id, enabled,"
            + " updated_at) values (?, ?, ?, true, now()) on conflict (organization_id, function) do update set"
            + " model_deployment_id=excluded.model_deployment_id, enabled=true, updated_at=now()",
        TestOrganization.ID,
        function,
        deployment);
  }

  /**
   * Identidad de docente de un curso, tal como la propaga el API Gateway (backoffice-service delegando).
   */
  protected static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder
      asTeacher(
          org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request,
          java.util.UUID courseId) {
    // Reemplaza, no acumula: `asTeacher(request, X)` declara la matrícula de ESE request, igual que
    // hacía el header `X-Teacher-Course-Ids`. Así los casos de "otro curso" siguen dando 403.
    resetIdentityStubs();
    CURSOS_DEL_DOCENTE.add(courseId);
    return request
        .header("X-Principal-Type", "service")
        .header("X-Service-Id", "backoffice-service")
        .header("X-Organization-Id", TestOrganization.ID.toString())
        .header(
            "X-Service-Scopes",
            "llm.golden-set.manage llm.rubric-template.manage llm.tutor.interact llm.rag.query"
                + " llm.generator.manage")
        .header("X-Delegated-User", TEACHER.toString())
        .header("X-Actor-Id", TEACHER.toString())
        .header("X-User-Roles", "TEACHER")
        .header("X-Teacher-Course-Ids", courseId.toString())
        .contentType(org.springframework.http.MediaType.APPLICATION_JSON);
  }

  /**
   * Identidad humana de docente (principal {@code user}, sin {@code X-Service-*}): el UUID de
   * {@code X-User-Id} es el actor. Mismo efecto sobre cohortes que {@link #asTeacher}.
   */
  protected static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder
      asHumanTeacher(
          org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request,
          java.util.UUID courseId) {
    resetIdentityStubs();
    CURSOS_DEL_DOCENTE.add(courseId);
    return GatewayHeaders.humanAs(TEACHER, "PROFESSOR").apply(request)
        .header("X-Organization-Id", TestOrganization.ID.toString())
        .header("X-Teacher-Course-Ids", courseId.toString())
        .contentType(org.springframework.http.MediaType.APPLICATION_JSON);
  }

  /** Identidad humana de docente sin declarar cohorte (principal {@code user}, rol TEACHER). */
  protected static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder
      humanTeacher(
          org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request) {
    resetIdentityStubs();
    return GatewayHeaders.humanAs(TEACHER, "TEACHER").apply(request)
        .header("X-Organization-Id", TestOrganization.ID.toString())
        .contentType(org.springframework.http.MediaType.APPLICATION_JSON);
  }

  /** Identidad humana de administrador (principal {@code user} con rol ADMIN). */
  protected static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder
      asHumanAdmin(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request) {
    return asHumanAdminOf(TestOrganization.ID, request);
  }

  /** Identidad humana de administrador de una organización dada.
   * @param organization organización que el gateway firma en el token
   * @param request pedido a completar
   * @return el pedido con la identidad */
  protected static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder
      asHumanAdminOf(java.util.UUID organization,
          org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request) {
    resetIdentityStubs();
    USUARIOS_ADMIN.add(TEACHER.toString());
    return GatewayHeaders.humanAs(TEACHER, "ADMIN").apply(request)
        .header("X-Organization-Id", organization.toString())
        .contentType(org.springframework.http.MediaType.APPLICATION_JSON);
  }

  /** Identidad de administrador institucional. */
  protected static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder
      asAdmin(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request) {
    resetIdentityStubs();
    return request
        .header("X-Principal-Type", "service")
        .header("X-Service-Id", "backoffice-service")
        .header("X-Organization-Id", TestOrganization.ID.toString())
        .header("X-Service-Scopes", "llm.institutional-calibration.manage llm.model-assignment.manage")
        .header("X-Delegated-User", TEACHER.toString())
        .header("X-Actor-Id", TEACHER.toString())
        .header("X-User-Roles", "ADMIN")
        .contentType(org.springframework.http.MediaType.APPLICATION_JSON);
  }

  private static void resetIdentityStubs() {
    IntegrationIdentityStubState.reset();
  }

  protected com.fasterxml.jackson.databind.JsonNode body(
      org.springframework.test.web.servlet.ResultActions result) throws Exception {
    return json.readTree(result.andReturn().getResponse().getContentAsString());
  }

  static final PostgreSQLContainer<?> POSTGRES =
      new PostgreSQLContainer<>(
          DockerImageName.parse("pgvector/pgvector:pg16").asCompatibleSubstituteFor("postgres"));

  static {
    POSTGRES.start();
  }

  /**
   * Cohortes en las que el docente de prueba está matriculado. `asTeacher(request, courseId)` la
   * completa: el propio test declara a qué curso pertenece, igual que antes lo hacía con el header
   * `X-Teacher-Course-Ids`.
   */
  static final java.util.Set<java.util.UUID> CURSOS_DEL_DOCENTE =
      IntegrationIdentityStubState.COURSES;

  /** Cohortes donde el docente de prueba tiene el rol PROFESSOR, el que acepta el generador. */
  static final java.util.Set<java.util.UUID> CURSOS_CON_PROFESSOR =
      IntegrationIdentityStubState.PROFESSOR_COURSES;

  /**
   * Stub de courses-service. Desde la integración main↔dev la autorización de curso ya no se
   * resuelve con headers: `CourseAuthorization` consulta a Courses por el Gateway ({@code
   * GatewayCoursesMembershipClient}). Sin este stub todos los ITs de curso responden 503. Devuelve
   * matrícula solo en las cohortes que el test declaró, para que los casos de "otro curso" sigan
   * dando 403.
   */
  /** Cohortes donde el docente de prueba solo puede leer (PROFESSOR_READ_ONLY, sin escritura). */
  static final java.util.Set<java.util.UUID> CURSOS_SOLO_LECTURA =
      IntegrationIdentityStubState.READ_ONLY_COURSES;

  /** Usuarios que el stub de users-service reporta como ADMIN. */
  static final java.util.Set<String> USUARIOS_ADMIN =
      IntegrationIdentityStubState.ADMIN_USERS;

  /** Token M2M de los stubs: el starter de autorización decodifica el JWT y exige su {@code exp}. */
  private static final String SERVICE_TOKEN =
      "eyJhbGciOiJub25lIn0.eyJleHAiOjQxMDI0NDQ4MDB9.it";

  static final com.sun.net.httpserver.HttpServer COURSES_STUB;

  static {
    try {
      COURSES_STUB = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress(0), 0);
      COURSES_STUB.createContext(
          "/api/course",
          exchange -> {
            String[] partes = exchange.getRequestURI().getPath().split("/");
            // /api/course/course-cohorts/{courseCohortId}/membership?user_id={userId}
            boolean listaDeCursos = exchange.getRequestURI().getPath()
                .equals("/api/courses/memberships/active-teacher");
            if (listaDeCursos) {
              String body = "{\"courseCohortIds\":" + CURSOS_DEL_DOCENTE.stream()
                  .map(id -> "\"" + id + "\"")
                  .collect(java.util.stream.Collectors.joining(",", "[", "]")) + "}";
              byte[] courseIds = body.getBytes(java.nio.charset.StandardCharsets.UTF_8);
              exchange.getResponseHeaders().add("Content-Type", "application/json");
              exchange.sendResponseHeaders(200, courseIds.length);
              exchange.getResponseBody().write(courseIds);
              exchange.close();
              return;
            }
            // /api/courses/{courseCohortId}/members/{userId}
            boolean matriculado = false;
            String cohorte = null;
            if (partes.length >= 6 && "membership".equals(partes[5])) {
              try {
                cohorte = java.util.UUID.fromString(partes[4]).toString();
                matriculado = CURSOS_DEL_DOCENTE.contains(java.util.UUID.fromString(cohorte));
              } catch (IllegalArgumentException noEsUuid) {
                matriculado = false;
              }
            }
            // Courses real responde 200 sin `role` a quien no pertenece a la cohorte. El rol
            // TEACHER es el que aceptan los controles compartidos; PROFESSOR se prueba aparte.
            boolean profesor = cohorte != null && CURSOS_CON_PROFESSOR.contains(java.util.UUID.fromString(cohorte));
            boolean soloLectura = cohorte != null && CURSOS_SOLO_LECTURA.contains(java.util.UUID.fromString(cohorte));
            String rol = !matriculado ? "null" : soloLectura ? "\"PROFESSOR_READ_ONLY\""
                : profesor ? "\"PROFESSOR\"" : "\"TEACHER\"";
            byte[] cuerpo =
                ("{\"course_cohort_id\":\"" + cohorte + "\",\"cohort_status\":\"ACTIVE\",\"role\":"
                        + rol + ",\"can_read\":" + matriculado + ",\"can_write\":" + (matriculado && !soloLectura) + "}")
                    .getBytes(java.nio.charset.StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, cuerpo.length);
            exchange.getResponseBody().write(cuerpo);
            exchange.close();
          });
      // La matrícula por cohorte (/api/course/course-cohorts/{id}/membership) la atiende el
      // contexto anterior, como en develop: devuelve PROFESSOR para las cohortes declaradas.
      // Users-service: token M2M del cliente de Courses y consulta de ADMIN (`/{id}/admin`).
      COURSES_STUB.createContext(
          "/api/users/",
          exchange -> {
            String path = exchange.getRequestURI().getPath();
            byte[] cuerpo;
            if (path.endsWith("/public/auth/token")) {
              cuerpo = ("{\"access_token\":\"" + SERVICE_TOKEN + "\",\"token_type\":\"Bearer\","
                  + "\"expires_in\":3600}").getBytes(java.nio.charset.StandardCharsets.UTF_8);
            } else {
              String[] partes = path.split("/");
              boolean admin = partes.length >= 5
                  && USUARIOS_ADMIN.contains(partes[3]);
              cuerpo = ("{\"admin\":" + admin + "}")
                  .getBytes(java.nio.charset.StandardCharsets.UTF_8);
            }
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, cuerpo.length);
            exchange.getResponseBody().write(cuerpo);
            exchange.close();
          });
      COURSES_STUB.start();
    } catch (java.io.IOException error) {
      throw new IllegalStateException("No se pudo levantar el stub de courses-service", error);
    }
  }

  @DynamicPropertySource
  static void datasource(DynamicPropertyRegistry registry) {
    registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
    registry.add("spring.datasource.username", POSTGRES::getUsername);
    registry.add("spring.datasource.password", POSTGRES::getPassword);
    registry.add(
        "llm.courses.base-url", () -> "http://localhost:" + COURSES_STUB.getAddress().getPort());
    registry.add(
        "llm.users.base-url", () -> "http://localhost:" + COURSES_STUB.getAddress().getPort());
    registry.add(
        "authz.service-token.url",
        () -> "http://localhost:" + COURSES_STUB.getAddress().getPort()
            + "/api/users/public/auth/token");
  }
}
