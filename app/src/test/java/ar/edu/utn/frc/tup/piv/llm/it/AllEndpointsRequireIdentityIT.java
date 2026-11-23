package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.support.GatewayHeaders;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.core.DefaultParameterNameDiscoverer;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * Defensa estructural contra F1/F16: ningún endpoint real de {@code /api/llm/**} puede responder
 * algo distinto de 401/403 sin identidad válida, ni aceptar un principal del tipo equivocado.
 *
 * <p>Las operaciones se descubren en runtime desde el {@link RequestMappingHandlerMapping}, no desde
 * fuentes. La clasificación humano/servicio se lee de {@code clasificacion-endpoints-m2m.md}; las
 * filas ambiguas no se usan para afirmar nada y se registran en el log con su motivo.
 */
// `demo` activa la consola de moderación (@Profile("demo")); el trabajo de generación necesita su
// property y un GeneratorMaterialPort (como AbstractGenerationIT). Sin ellos esos 12 endpoints no
// existen en el contexto de prueba y el descubrimiento quedaría corto. El corrector de preguntas
// abiertas (LLM-EP12-H01) también está apagado por defecto: se enciende para verificar su identidad.
@ActiveProfiles("demo")
@TestPropertySource(
    properties = {
      "llm.generator.jobs.enabled=true",
      "llm.generator.jobs.poll-delay-ms=3600000",
      "llm.open-answer.enabled=true"
    })
@Import(AbstractGenerationIT.Config.class)
class AllEndpointsRequireIdentityIT extends AbstractIntegrationIT {

  private static final String DOC_CLASIFICACION =
      "docs/07-planificacion-y-trabajo-equipo/09-epicas-historias-tareas-sprints/"
          + "clasificacion-endpoints-m2m.md";
  // 193 + 7 rutas de CourseRubricPackController (packs de rúbrica configurables)
  // + 1 ruta nueva POST .../rubric-packs/{versionId}/derive-golden-set (wizard)
  // + 1 ruta POST /admin/skill-incidents/{incidentId}/reprocess (reproceso admin)
  // + 25 rutas de EP-02 (proveedores y modelos por curso: /courses/{courseId}/providers,
  //   /secret-store/status, /provider-credentials..., /model-assignments..., /admin/course-model-overrides).
  // + 1 ruta POST /v1/courses/{courseCohortId}/open-answer-corrections (LLM-EP12-H01).
  // + 14 rutas del 16/10: 11 de "Mis keys" (/me/**), POST /courses/{courseId}/ai-setup y los fondos
  //   por key (GET /admin/consumption/credentials, PUT .../credentials/{credential_id}/funds).
  // + 4 rutas de la calibración propia del desafío (/challenge-calibrations/{challengeId}/runs,
  //   POST y DELETE .../activation, GET .../governing): retiradas en la 4.104.0 (ver más abajo).
  // + 4 recursos financieros prospectivos: saldo propio, saldo administrado, recarga e historial.
  // - 5 rutas del Modo A del curso (preflights, proposals y lock de /courses/{courseId}/rubric-authoring),
  //   reemplazadas por el copiloto: retiradas en la 4.105.0.
  // - 12 rutas de casos de prueba nuevos con IA y su confirmación (golden-set-authoring y golden-set-confirmations,
  //   de curso y admin), sin llamador: retiradas en la 4.105.0 (465 -> 448).
  // + 1 lectura ADMIN de proveedores de moderación incorporada desde develop (#251).
  // + 3 consultas docentes de consumo por cohorte (resumen, dominios y evolución).
  // + 3 rutas de la key personal por curso (GET, PUT y DELETE /courses/{courseId}/personal-keys).
  // + 5 rutas de autoría del evaluador incorporadas desde develop (borradores del prompt de evaluación,
  //   prompt detallado de la rúbrica y propuestas del golden set sintético).
  // + 2 rutas del switch del agente por curso (GET y PUT /courses/{courseId}/agent).
  // + 3 rutas de Authoring: POST /v1/courses/{courseCohortId}/practical-change-set-requests
  //   y sus GET de estado y ChangeSet, con autorización M2M de Prácticos.
  // + 10 lecturas CREDITS_V1: 2 propias, 4 ADMIN y 4 de cohorte/docente.
  // + 5 rutas del saldo por key: recarga ADMIN y corrección/recarga en las keys de curso y personales.
  // + 9 rutas del golden set institucional del admin (/admin/golden-sets).
  // + 2 rutas de la key personal en más funciones: POST /courses/{courseId}/personal-keys/{function}/probe
  //   y GET /me/ai-consumption/credentials.
  // - 4 rutas del retiro de gobierno de calibración (2026-10-25): GET /admin/audit-events,
  //   GET y PUT /admin/calibration-verification-policy y PUT /admin/calibration-limits.
  // + 6 rutas del asistente de ayuda (/help/manuals GET/POST/DELETE, GET /{id}/file y /help/chat POST/DELETE).
  // + 2 rutas de lectura del Centro de ayuda (GET /help/features y GET /help/features/{featureNumber}).
  // + 3 rutas de gestión de la ruta de pantalla de cada guía (GET/PUT/DELETE /help/routes).
  // + 2 rutas de administración de Créditos: bolsa distribuible y recarga incremental masiva.
  // + 4 rutas netas: casos de prueba nuevos del admin y modelos de calibración del curso.
  // + 5 rutas del asistente por niveles: POST /assistant/steps (JSON y SSE) y DELETE /assistant/steps/{step_id}
  //   (solo servicio a servicio: rol MS y scope llm.assistant.step; sin token de servicio responden 401/403).
  // + 4 rutas: 3 que llegaron con develop sin actualizar el conteo y las métricas por caso
  //   de una corrida de calibración institucional (descubiertas tras el merge: 351).
  // + 1 ruta: GET /admin/consumption/credits/platform, el resumen de créditos de toda la plataforma.
  // + 3 rutas de la fase 3 de la activación docente: GET /personal-keys/terms,
  //   PATCH /courses/{courseId}/personal-keys/{function}/student-cap y
  //   POST /admin/courses/{courseId}/personal-keys/{function}/deactivate (351 -> 354).
  // + 6 rutas de excepciones por curso bajo /function-policies (lectura, cambio, baja, impacto e historial).
  // + 1 ruta de lectura del panel de funciones de IA del curso: GET /courses/{courseId}/ai-functions.
  // + 1 ruta: GET /function-policies/fallback-usage (informe de uso del respaldo).
  // + GET /courses/{courseId}/personal-keys/embedding/reindex-estimate.
  // + 8 rutas de la key propia del alumno (BYOK): 4 de /me/assistant-key, 3 de la política del curso
  //   (/courses/{courseId}/student-key-policy), GET /courses/{courseId}/student-keys y
  //   GET /assistant/student-key-mode (servicio a servicio).
  // + 1 ruta: PUT /me/assistant-key/order, el orden de la key principal y la de respaldo del alumno.
  // + 2 rutas: GET y PUT /admin/byok-models, las marcas BYOK por modelo y función.
  // + 1 ruta: GET /courses/{courseId}/student-key-policy/provider-impact, el aviso al quitar un proveedor.
  // + 1 ruta: GET /me/assistant-key/courses, qué key usa cada curso del alumno.
  // + 4 rutas de la integración con Codex: POST /me/assistant-key/chatgpt-codex/device-authorization
  //   y su /poll, POST y DELETE /admin/byok-models/catalog.
  // 399: con las excepciones por curso y sus operaciones masivas, el descubrimiento real da 399.
  // + 12 rutas del copiloto de calibración (/courses/{courseId}/calibration-copilot/**).
  // 333: inventario de controladores de producción. El descubrimiento filtra
  // los @RestController de src/test (target/test-classes), que se colaban según
  // qué contexto cacheado reutilizara la corrida y movían el conteo. Con el
  // filtro, el número es estable y la tolerancia ±3 sigue detectando un alta de
  // endpoints sin revisar.
  // 402: suma las 13 rutas del cuaderno del alumno (info, fuentes del curso, preguntas,
  // las 6 de fuentes propias y las 4 de etiquetas), revisadas: llevan @RequirePermission y el 503
  // de la guarda en el contrato.
  // 408: suma las 5 rutas de conversaciones del cuaderno (F5: historial, y listar, crear, renombrar y
  // borrar conversaciones), revisadas: llevan @RequirePermission y el 503 de la guarda en el contrato.
  // 423: 418 plus GET and PUT /admin/practical-grader-models and GET, PUT and DELETE of
  // /admin/courses/{courseId}/practical-grader-budget (practical grading admin).
  // 424: 423 plus GET /courses/{courseId}/practical-grader-models (the teacher reads the admitted models).
  // 418: las 399 de develop (excepciones por curso y BYOK) más las 19 del cuaderno de arriba.
  // 471: develop (438) más las rutas del camino 1 de calibración (corrección de puntajes, ensayo del
  // modelo, borradores y demás), menos las que el camino 1 retiró (activaciones, grupos de estabilidad).
  // 483: las 471 de arriba más las 12 rutas del copiloto de calibración (/courses/{courseId}/calibration-copilot/**).
  // 459: las 483 de arriba menos las 25 rutas que retira el camino 2 (8 del mecanismo viejo de overlays de
  // desafío en la 4.104.0: 4 de /challenge-calibrations (create, draft, rebase y reviews) y 4 de sub-calibración
  // (runs, activation POST y DELETE y governing); 5 del Modo A del curso y 12 de casos nuevos con IA en la 4.105.0),
  // más GET /courses/{courseId}/calibration/challenges (panel "Desafíos del curso").
  // 461: las 459 de arriba más PUT y DELETE /admin/provider-credentials/{credentialId}/deployments/{deploymentId}/
  // capability-limits (alta manual auditada de los límites de un modelo, ADMIN, documentadas en el contrato).
  // 466: las 461 más 5 rutas de develop que trae la integración del alta de límites (Codex y disponibilidad de
  // secciones del material), ya clasificadas en el documento de endpoints M2M.
  // 448: las 466 menos las 18 rutas que retira la poda sin llamador (decisiones 12 y 19): verification-candidates,
  // lista de corridas, audit-events, required-resources, calibration-status del curso, resumen de diferidas,
  // propuestas de actualización, casos sintéticos (2), borradores de prompt (2), borradores admin (2), apelación
  // del alumno y presets (4).
  // 455: las 448 más 6 rutas de la guía base del evaluador de la organización (/evaluator-base-guide: la vigente, el
  // historial, una versión, las diferencias, guardar una versión nueva y volver a una anterior), ADMIN, con
  // @RequirePermission y documentadas en el contrato, más GET /model-assignments/evaluation-team (lectura del
  // equipo de evaluación por organización).
  // 458: las 455 más 2 rutas de la edición del borrador en la revisión (PUT .../review/rubric y
  // PUT .../review/cases/{caseId}, B5) y GET /calibration-glossary (glosario único del docente, B7).
  // 426: con las 6 operaciones del perfil del profesor (SDD 19, F9: GET, PUT y DELETE de /profile y
  // de /conversations/{id}/profile) el descubrimiento real da 426. Revisadas: llevan
  // @RequirePermission, figuran en develop-route-roles.tsv y el contrato documenta su 503.
  // 427: suma POST /messages/{messageId}/save-as-note (SDD 19, F10: guardar un resumen con el
  // alfiler), revisada igual que las anteriores.
  // 442: descubrimiento real tras mergear develop el 2026-11-18. Develop da 432 (las rutas del cuaderno de
  // la 4.98.0 a la 4.102.0 todavía no estaban en su 427) y el corrector de prácticos suma 6 (las 5 de
  // administración y la lectura docente de los modelos admitidos, ver 423 y 424 arriba).
  // 446: 442 más las 4 rutas de los interruptores de keys de alumnos
  // (GET/PUT /admin/student-keys/settings y GET/PUT /admin/student-keys/providers).
  // 449: 446 más la lectura de una fuente propia y el alta y baja de fijados del cuaderno.
  // 481: descubrimiento real con la tercera integración con develop: nuestras 479 rutas de la segunda integración
  // (que ya incluían las 8 del catálogo BYOK sin credencial de ADR-036) más GET y PUT /admin/notebook/settings
  // que suma develop (4.114.0).
  // 494: lo que da develop (487, ver abajo) más las 7 rutas del resumen en PDF del cuaderno (SDD 22, 4.131.0):
  // GET/PUT .../messages/{id}/summary-plan, POST .../summary-pdf, GET/PUT .../settings/pdf y GET/PUT
  // /admin/notebook/settings/pdf. La descarga del PDF usa GET .../sources/{id}/file, que ya estaba. Revisadas:
  // llevan @RequirePermission, figuran en develop-route-roles.tsv y el contrato documenta su 503.
  // develop: 481 más POST /admin/deployments/{id}/verify-tool-calling (verificación de tool calling del modelo,
  // ADMIN o Back Office con llm.provider.write, documentada en el contrato) más las 5 rutas que develop
  // ya traía por encima del 481 anterior.
  private static final int INVENTARIO_ESPERADO = 494;
  private static final int TOLERANCIA_INVENTARIO = 3;
  /** Rutas aditivas que deben descubrirse y seguir cubiertas por las pruebas de identidad. */
  private static final Set<String> CREDITOS = Set.of(
      "GET /api/llm/me/ai-consumption",
      "GET /api/llm/me/ai-consumption/history",
      "GET /api/llm/admin/consumption/credit-policy",
      "GET /api/llm/admin/consumption/credits",
      "GET /api/llm/admin/consumption/credits/history",
      "GET /api/llm/admin/consumption/credits/platform",
      "GET /api/llm/admin/consumption/calls",
      "GET /api/llm/courses/{course_cohort_id}/ai-consumption/credits",
      "GET /api/llm/courses/{course_cohort_id}/ai-consumption/credits/students",
      "GET /api/llm/courses/{course_cohort_id}/ai-consumption/credits/students/{student_id}",
      "GET /api/llm/courses/{course_cohort_id}/ai-consumption/credits/history",
      "GET /api/llm/courses/{course_cohort_id}/ai-budget/credits",
      "POST /api/llm/courses/{course_cohort_id}/ai-budget/students/bulk/top-ups/credits");
  private static final String PAQUETE_SERVICIO = "ar.edu.utn.frc.tup.piv.llm";
  private static final Pattern VARIABLE_DE_RUTA = Pattern.compile("\\{[^}]+}");
  private static final String VALOR_UUID = "00000000-0000-4000-8000-0000000000ab";
  private static final String TRACEPARENT =
      "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";
  private static final UUID USUARIO_PRUEBA = UUID.fromString("00000000-0000-4000-8000-0000000000cd");
  private static final String SIN_VERIFICAR = "sin verificar";

  /** Únicas operaciones que pueden responder sin identidad: lista explícita y justificada. */
  private static final Map<String, String> PUBLICAS =
      Map.of(
          "GET /api/llm/public/ping",
          "Diagnóstico público del gateway (`GatewayDiagnosticsController`), `permitAll` bajo"
              + " `app.api.public-path`");

  /**
   * Operaciones que responden 400 por validación antes de que su guard de identidad se evalúe. Son
   * HALLAZGOS: la autorización debería ir primero. Cualquier 400 con principal equivocado fuera de
   * esta lista hace fallar el IT, y una entrada que deja de responder 400 también.
   */
  private static final Map<String, String> VALIDA_ANTES =
      Map.ofEntries(
          Map.entry("PATCH /api/llm/courses/{courseId}/calibration-drafts/{draftId}",
              "@Valid @RequestBody: el cuerpo `{}` no cumple el DTO; la validación del cuerpo corre antes de la guarda de identidad"),
          Map.entry("PATCH /api/llm/evaluator-skills/{skillKey}/visibility",
              "@Valid @RequestBody: el cuerpo `{}` no cumple el DTO; la validación del cuerpo corre antes de la guarda de identidad"),
          Map.entry("POST /api/llm/admin/calibration-activations/{activationId}/verifications",
              "@Valid @RequestBody (reason) con error de calibración genérico; la validación del cuerpo corre antes de la guarda de identidad"),
          Map.entry("POST /api/llm/admin/evaluator-models/{id}/chat",
              "@Valid @RequestBody: el cuerpo `{}` no cumple el DTO; la validación del cuerpo corre antes de la guarda de identidad"),
          Map.entry("POST /api/llm/admin/evaluator-models/{id}/chat/stream",
              "@Valid @RequestBody: el cuerpo `{}` no cumple el DTO; la validación del cuerpo corre antes de la guarda de identidad"),
          Map.entry("POST /api/llm/admin/provider-credentials",
              "@Valid @RequestBody: el cuerpo `{}` no cumple el DTO; la validación del cuerpo corre antes de la guarda de identidad"),
          Map.entry("POST /api/llm/admin/provider-credentials/{id}/deployments",
              "@Valid @RequestBody: el cuerpo `{}` no cumple el DTO; la validación del cuerpo corre antes de la guarda de identidad"),
          Map.entry("PUT /api/llm/admin/provider-credentials/{credentialId}/deployments/{deploymentId}/capability-limits",
              "@Valid @RequestBody: el cuerpo `{}` no cumple el DTO; la validación del cuerpo corre antes de la guarda de identidad"),
          Map.entry("POST /api/llm/admin/provider-credentials/{id}/test-model",
              "@Valid @RequestBody: el cuerpo `{}` no cumple el DTO; la validación del cuerpo corre antes de la guarda de identidad"),
          Map.entry("POST /api/llm/admin/rag/benchmark/cases",
              "@Valid @RequestBody: el cuerpo `{}` no cumple el DTO; la validación del cuerpo corre antes de la guarda de identidad"),
          Map.entry("POST /api/llm/admin/rag/benchmark/runs",
              "@Valid @RequestBody: el cuerpo `{}` no cumple el DTO; la validación del cuerpo corre antes de la guarda de identidad"),
          Map.entry("POST /api/llm/courses/{courseId}/calibration-activations",
              "@Valid @RequestBody: el cuerpo `{}` no cumple el DTO; la validación del cuerpo corre antes de la guarda de identidad"),
          Map.entry("POST /api/llm/courses/{courseId}/calibration-drafts",
              "@Valid @RequestBody: el cuerpo `{}` no cumple el DTO; la validación del cuerpo corre antes de la guarda de identidad"),
          Map.entry("POST /api/llm/courses/{courseId}/calibration-verifications",
              "@Valid @RequestBody (reason) con error de calibración genérico; la validación del cuerpo corre antes de la guarda de identidad"),
          Map.entry("POST /api/llm/courses/{courseId}/calibrations/{runId}/reactivate",
              "@Valid @RequestBody (reason) con error de calibración genérico; la validación del cuerpo corre antes de la guarda de identidad"),
          Map.entry("POST /api/llm/courses/{courseId}/evaluator-skill-attachments",
              "@Valid @RequestBody: el cuerpo `{}` no cumple el DTO; la validación del cuerpo corre antes de la guarda de identidad"),
          Map.entry("POST /api/llm/courses/{courseId}/rubrics",
              "@Valid @RequestBody: el cuerpo `{}` no cumple el DTO; la validación del cuerpo corre antes de la guarda de identidad"),
          Map.entry("POST /api/llm/evaluator-skill-tags/promote",
              "@Valid @RequestBody: el cuerpo `{}` no cumple el DTO; la validación del cuerpo corre antes de la guarda de identidad"),
          Map.entry("POST /api/llm/evaluator-skill-versions/{skillVersionId}/clones",
              "@Valid @RequestBody: el cuerpo `{}` no cumple el DTO; la validación del cuerpo corre antes de la guarda de identidad"),
          Map.entry("POST /api/llm/evaluator-skill-versions/{skillVersionId}/replacements",
              "@Valid @RequestBody: el cuerpo `{}` no cumple el DTO; la validación del cuerpo corre antes de la guarda de identidad"),
          Map.entry("POST /api/llm/evaluator-skill-versions/{skillVersionId}/transitions",
              "@Valid @RequestBody: el cuerpo `{}` no cumple el DTO; la validación del cuerpo corre antes de la guarda de identidad"),
          Map.entry("POST /api/llm/evaluator-skills",
              "@Valid @RequestBody: el cuerpo `{}` no cumple el DTO; la validación del cuerpo corre antes de la guarda de identidad"),
          Map.entry("POST /api/llm/evaluator-skills/{skillKey}/versions",
              "@Valid @RequestBody: el cuerpo `{}` no cumple el DTO; la validación del cuerpo corre antes de la guarda de identidad"),
          Map.entry("PUT /api/llm/admin/rag/support-policy",
              "@Valid @RequestBody: el cuerpo `{}` no cumple el DTO; la validación del cuerpo corre antes de la guarda de identidad"),
          Map.entry("PUT /api/llm/courses/{courseId}/evaluator-skill-catalog/order",
              "@Valid @RequestBody: el cuerpo `{}` no cumple el DTO; la validación del cuerpo corre antes de la guarda de identidad"),
          Map.entry("PUT /api/llm/model-assignments/{function}/candidates",
              "@Valid @RequestBody: el cuerpo `{}` no cumple el DTO; la validación del cuerpo corre antes de la guarda de identidad"),
          Map.entry("POST /api/llm/rag/chat",
              "learner_id es obligatorio: la validación del cuerpo corre antes de la guarda de identidad"));

  @Autowired private RequestMappingHandlerMapping mapeo;

  @Test
  void descubreElInventarioRealDelServicio() throws IOException {
    List<Operacion> operaciones = descubrir();
    int diferencia = operaciones.size() - INVENTARIO_ESPERADO;

    System.out.println(
        "[AllEndpointsRequireIdentityIT] operaciones descubiertas="
            + operaciones.size()
            + " inventario="
            + INVENTARIO_ESPERADO
            + " diferencia="
            + diferencia);
    System.out.println(
        "[AllEndpointsRequireIdentityIT] sin verificar A/C (doc): "
            + clasificacionDelDoc().entrySet().stream()
                .filter(e -> SIN_VERIFICAR.equals(e.getValue().clase()))
                .map(e -> e.getKey() + " [" + e.getValue().celda() + "]")
                .toList());

    assertThat(Math.abs(diferencia))
        .as("El descubrimiento en runtime debe estar dentro de ±%d del inventario", TOLERANCIA_INVENTARIO)
        .isLessThanOrEqualTo(TOLERANCIA_INVENTARIO);
    assertThat(operaciones.stream().map(Operacion::clave))
        .as("Las rutas públicas declaradas deben existir en el servicio (exención no vencida)")
        .containsAll(PUBLICAS.keySet());
    assertThat(operaciones.stream().map(Operacion::clave))
        .contains("GET /api/llm/admin/notebook/settings", "PUT /api/llm/admin/notebook/settings");
    assertThat(operaciones.stream().map(Operacion::clave))
        .as("Las rutas de Créditos deben formar parte del inventario protegido")
        .containsAll(CREDITOS);
  }

  @Test
  void todasLasOperacionesSinCredencialesResponden401o403() throws Exception {
    List<String> fallos = new ArrayList<>();
    for (Operacion op : descubrir()) {
      if (PUBLICAS.containsKey(op.clave())) {
        continue;
      }
      Respuesta r = ejecutar(op, UnaryOperator.identity());
      if (r.status() != 401 && r.status() != 403) {
        fallos.add(op.clave() + " -> " + r);
      }
    }
    assertThat(fallos)
        .as("Operaciones no públicas que respondieron algo distinto de 401/403 sin credenciales")
        .isEmpty();
  }

  @Test
  void laOperacionPublicaRespondeSinIdentidad() throws Exception {
    for (String clave : PUBLICAS.keySet()) {
      Operacion op =
          descubrir().stream().filter(o -> o.clave().equals(clave)).findFirst().orElseThrow();
      int status = ejecutar(op, UnaryOperator.identity()).status();
      assertThat(status).as("Exención pública %s", clave).isBetween(200, 299);
    }
  }

  @Test
  void operacionesHumanasNoAceptanPrincipalDeServicio() throws Exception {
    Map<String, Clasificacion> doc = clasificacionDelDoc();
    List<String> fallos = new ArrayList<>();
    Set<String> validanAntes = new TreeSet<>();
    for (Operacion op : descubrir()) {
      Clasificacion clasificacion = doc.get(op.normalizada());
      if (clasificacion == null || !"A".equals(clasificacion.clase())) {
        continue;
      }
      Respuesta r =
          ejecutar(op, s -> GatewayHeaders.serviceAs("it-servicio-no-humano", "it:todos").apply(s));
      if (r.status() == 400 && VALIDA_ANTES.containsKey(op.clave())) {
        validanAntes.add(op.clave());
      } else if (r.status() != 401 && r.status() != 403) {
        fallos.add(op.clave() + " -> " + r);
      } else if (VALIDA_ANTES.containsKey(op.clave())) {
        fallos.add(op.clave() + " figura en validaEntes pero respondió " + r);
      }
    }
    System.out.println(
        "[AllEndpointsRequireIdentityIT] humanas (A) validan antes de autorizar ("
            + validanAntes.size()
            + "): "
            + validanAntes);
    assertThat(fallos)
        .as("Operaciones humanas (A) que aceptaron o validaron un principal de servicio")
        .isEmpty();
  }

  @Test
  void operacionesDeServicioConSujetoNoAceptanUsuario() throws Exception {
    Map<String, Clasificacion> doc = clasificacionDelDoc();
    List<String> fallos = new ArrayList<>();
    for (Operacion op : descubrir()) {
      Clasificacion clasificacion = doc.get(op.normalizada());
      if (clasificacion == null || !"C".equals(clasificacion.clase())) {
        continue;
      }
      Respuesta r =
          ejecutar(
              op,
              s ->
                  GatewayHeaders.humanAs(USUARIO_PRUEBA, "ADMIN", "TEACHER", "PROFESSOR").apply(s));
      if (r.status() == 400 && VALIDA_ANTES.containsKey(op.clave())) {
        continue;
      }
      if (r.status() == 422 && VALIDA_ANTES.containsKey(op.clave())) {
        continue;
      }
      if (r.status() != 401 && r.status() != 403) {
        fallos.add(op.clave() + " -> " + r);
      }
    }
    assertThat(fallos)
        .as("Operaciones de servicio con sujeto (C) que aceptaron un principal de usuario")
        .isEmpty();
  }

  /** Operaciones de los controllers del servicio: método HTTP, patrón de ruta y handler real. */
  private List<Operacion> descubrir() {
    List<Operacion> operaciones = new ArrayList<>();
    for (Map.Entry<RequestMappingInfo, HandlerMethod> entrada :
        mapeo.getHandlerMethods().entrySet()) {
      Class<?> controller = entrada.getValue().getBeanType();
      if (!controller.isAnnotationPresent(RestController.class)
          || !controller.getPackageName().startsWith(PAQUETE_SERVICIO)
          || !isProductionController(controller)) {
        continue;
      }
      Set<String> patrones = entrada.getKey().getPatternValues();
      Set<RequestMethod> metodos = entrada.getKey().getMethodsCondition().getMethods();
      Set<MediaType> consumibles = entrada.getKey().getConsumesCondition().getConsumableMediaTypes();
      for (String patron : patrones) {
        for (RequestMethod metodo : metodos) {
          operaciones.add(new Operacion(metodo.name(), patron, entrada.getValue(), consumibles));
        }
      }
    }
    return operaciones.stream()
        .distinct()
        .sorted(Comparator.comparing(Operacion::clave))
        .toList();
  }

  /**
   * Descarta los controladores que viven en {@code target/test-classes}: son fixtures de otras
   * pruebas y no forman parte del inventario que expone el servicio. Sin este filtro, el conteo
   * dependía de qué contexto cacheado reutilizara la corrida.
   *
   * @param controller clase del handler descubierto
   * @return true si la clase se cargó desde las clases de producción
   */
  private static boolean isProductionController(Class<?> controller) {
    var source = controller.getProtectionDomain().getCodeSource();
    return source == null
        || source.getLocation() == null
        || !source.getLocation().toString().contains("test-classes");
  }

  /** Ejecuta la operación con la identidad indicada; devuelve status y detalle del ProblemDetail. */
  private Respuesta ejecutar(Operacion op, UnaryOperator<MockHttpServletRequestBuilder> identidad)
      throws Exception {
    var respuesta = mvc.perform(peticion(op, identidad)).andReturn().getResponse();
    return new Respuesta(respuesta.getStatus(), detalleDe(respuesta.getContentAsString()));
  }

  /**
   * Construye la petición según la firma real del handler: variables de ruta tipadas, headers y
   * parámetros requeridos, archivos si consume multipart, y cuerpo {@code {}} en escrituras JSON. Así
   * un 400 que sobreviva significa validación de cuerpo o de tipos, no un parámetro que el harness
   * olvidó. La identidad se agrega al final con {@link GatewayHeaders}.
   */
  private MockHttpServletRequestBuilder peticion(
      Operacion op, UnaryOperator<MockHttpServletRequestBuilder> identidad) {
    List<MethodParameter> parametros = parametrosDe(op.handler());
    String uri = op.patron();
    for (MethodParameter p : parametros) {
      if (p.hasParameterAnnotation(PathVariable.class)) {
        PathVariable pv = p.getParameterAnnotation(PathVariable.class);
        String nombre = nombreDe(pv.value(), pv.name(), p);
        uri =
            uri.replaceAll(
                "\\{" + Pattern.quote(nombre) + "(:[^}]*)?}",
                Matcher.quoteReplacement(valorPara(p.getParameterType())));
      }
    }
    uri = VARIABLE_DE_RUTA.matcher(uri).replaceAll(VALOR_UUID);

    HttpMethod metodo = HttpMethod.valueOf(op.metodo());
    boolean multipart =
        op.consumibles().stream().anyMatch(MediaType.MULTIPART_FORM_DATA::includes)
            || parametros.stream().anyMatch(AllEndpointsRequireIdentityIT::esParteMultipart);
    MockHttpServletRequestBuilder builder =
        multipart
            ? armarMultipart(metodo, uri, parametros)
            : MockMvcRequestBuilders.request(metodo, uri);
    builder
        .header("Idempotency-Key", UUID.randomUUID().toString())
        .header("X-Request-Id", UUID.randomUUID().toString())
        .header("traceparent", TRACEPARENT);

    for (MethodParameter p : parametros) {
      if (p.hasParameterAnnotation(RequestHeader.class)) {
        RequestHeader rh = p.getParameterAnnotation(RequestHeader.class);
        String nombre = nombreDe(rh.value(), rh.name(), p);
        if (rh.required() && !CORRELACION.contains(nombre.toLowerCase(Locale.ROOT))) {
          builder.header(nombre, valorPara(p.getParameterType()));
        }
      } else if (p.hasParameterAnnotation(RequestParam.class)
          && !MultipartFile.class.isAssignableFrom(p.getParameterType())) {
        RequestParam rp = p.getParameterAnnotation(RequestParam.class);
        if (rp.required()) {
          builder.param(nombreDe(rp.value(), rp.name(), p), valorPara(p.getParameterType()));
        }
      }
    }
    if (!multipart
        && (metodo == HttpMethod.POST || metodo == HttpMethod.PUT || metodo == HttpMethod.PATCH)) {
      builder.contentType(MediaType.APPLICATION_JSON).content("{}");
    }
    return identidad.apply(builder);
  }

  /** Nombres de parámetros como los ve Spring MVC (requiere compilación con `-parameters`). */
  private static List<MethodParameter> parametrosDe(HandlerMethod handler) {
    var descubridor = new DefaultParameterNameDiscoverer();
    return java.util.Arrays.stream(handler.getMethodParameters())
        .peek(p -> p.initParameterNameDiscovery(descubridor))
        .toList();
  }

  /** Headers de correlación que el harness ya envía en cada petición. */
  private static final Set<String> CORRELACION =
      Set.of("idempotency-key", "x-request-id", "traceparent");

  /** Un parámetro de archivo o parte solo llega con multipart, aunque el mapping no lo declare. */
  private static boolean esParteMultipart(MethodParameter p) {
    return p.hasParameterAnnotation(RequestPart.class)
        || MultipartFile.class.isAssignableFrom(p.getParameterType());
  }

  /** Arma la petición multipart con un archivo o parte JSON por cada parámetro de archivo. */
  private static MockMultipartHttpServletRequestBuilder armarMultipart(
      HttpMethod metodo, String uri, List<MethodParameter> parametros) {
    MockMultipartHttpServletRequestBuilder builder = MockMvcRequestBuilders.multipart(metodo, uri);
    for (MethodParameter p : parametros) {
      if (p.hasParameterAnnotation(RequestPart.class)) {
        RequestPart rp = p.getParameterAnnotation(RequestPart.class);
        builder.file(
            new MockMultipartFile(
                nombreDe(rp.value(), rp.name(), p), "", "application/json", "{}".getBytes()));
      } else if (p.hasParameterAnnotation(RequestParam.class)
          && MultipartFile.class.isAssignableFrom(p.getParameterType())) {
        RequestParam rp = p.getParameterAnnotation(RequestParam.class);
        builder.file(
            new MockMultipartFile(
                nombreDe(rp.value(), rp.name(), p),
                "fixture.bin",
                "application/octet-stream",
                new byte[] {1}));
      }
    }
    return builder;
  }

  private static String nombreDe(String valor, String alias, MethodParameter p) {
    if (!valor.isBlank()) {
      return valor;
    }
    if (!alias.isBlank()) {
      return alias;
    }
    return Objects.requireNonNull(
        p.getParameterName(), "Falta -parameters para el parámetro " + p.getParameterIndex());
  }

  /** Valor válido para un tipo de ruta o parámetro: número, booleano, enum, o UUID por defecto. */
  private static String valorPara(Class<?> tipo) {
    if (tipo == int.class || tipo == Integer.class || tipo == long.class || tipo == Long.class) {
      return "1";
    }
    if (tipo == boolean.class || tipo == Boolean.class) {
      return "true";
    }
    if (tipo.isEnum()) {
      return ((Enum<?>) tipo.getEnumConstants()[0]).name();
    }
    return VALOR_UUID;
  }

  /** Status HTTP y `detail` del ProblemDetail, para que cada fallo diga por qué respondió así. */
  private record Respuesta(int status, String detalle) {
    @Override
    public String toString() {
      return status + (detalle.isBlank() ? "" : " (" + detalle + ")");
    }
  }

  private String detalleDe(String cuerpo) {
    try {
      var nodo = json.readTree(cuerpo);
      return nodo == null ? "" : nodo.path("detail").asText("");
    } catch (IOException noEsJson) {
      return "";
    }
  }

  /** Clasificación de una fila del doc: clase A/B/C o {@link #SIN_VERIFICAR}. */
  private record Clasificacion(String clase, String celda) {}

  /**
   * Lee la tabla de §5 del doc: columnas `#`, método, ruta, controller y clase. Las rutas se
   * normalizan reemplazando cada variable por `{}` para comparar sin depender de sus nombres.
   */
  private static Map<String, Clasificacion> clasificacionDelDoc() throws IOException {
    Path doc = localizarDoc();
    Map<String, Clasificacion> mapa = new LinkedHashMap<>();
    for (String linea : Files.readAllLines(doc)) {
      if (!linea.matches("^\\|\\s*\\d+\\s*\\|.*")) {
        continue;
      }
      String[] celdas = linea.split("\\|", -1);
      String metodo = celdas[2].trim();
      String ruta = celdas[3].trim().replace("`", "");
      String celdaClase = celdas[5].trim();
      String clase = celdaClase.replace("*", "");
      String tipo = clase.matches("[ABC]") ? clase : SIN_VERIFICAR;
      mapa.put(
          metodo + " " + VARIABLE_DE_RUTA.matcher(ruta).replaceAll("{}"),
          new Clasificacion(tipo, celdaClase));
    }
    return mapa;
  }

  /** Busca el doc subiendo desde el directorio de trabajo, para no depender de dónde corre Maven. */
  private static Path localizarDoc() throws IOException {
    for (Path base = Path.of("").toAbsolutePath(); base != null; base = base.getParent()) {
      Path candidato = base.resolve(DOC_CLASIFICACION);
      if (Files.isRegularFile(candidato)) {
        return candidato;
      }
    }
    throw new IOException("No se encontró " + DOC_CLASIFICACION + " subiendo desde el módulo");
  }

  /**
   * Operación HTTP concreta del inventario: método, patrón de ruta de Spring, handler real y los
   * tipos que consume (para elegir multipart o JSON).
   */
  private record Operacion(
      String metodo, String patron, HandlerMethod handler, Set<MediaType> consumibles) {

    String clave() {
      return metodo + " " + patron;
    }

    /** Clave comparable con el doc: variables de ruta normalizadas a `{}`. */
    String normalizada() {
      return metodo + " " + VARIABLE_DE_RUTA.matcher(patron).replaceAll("{}");
    }

    @Override
    public boolean equals(Object otro) {
      return otro instanceof Operacion o && metodo.equals(o.metodo) && patron.equals(o.patron);
    }

    @Override
    public int hashCode() {
      return Objects.hash(metodo, patron);
    }
  }
}
