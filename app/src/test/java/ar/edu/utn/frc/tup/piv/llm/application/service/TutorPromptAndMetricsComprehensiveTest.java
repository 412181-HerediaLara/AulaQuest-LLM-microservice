package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.TutorIntent;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.Message;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Suite exhaustiva de pruebas unitarias para plantillas de prompt (TutorPromptTemplate),
 * métricas de observabilidad en Prometheus (TutorMetrics) y control de intención (TutorIntentGate).
 * <p>
 * Valida aspectos clave de calidad y observabilidad:
 * <ul>
 *   <li>Renderizado seguro de prompts socráticos con protección contra inyección de tags (UntrustedText).</li>
 *   <li>Métricas Micrometer para /actuator/prometheus sin fuga de información confidencial.</li>
 *   <li>Cálculo de remanente de timeout y decisiones de bloqueo en la Capa 4 (TutorIntentGate).</li>
 * </ul>
 *
 * @author Lázaro Nieto Luchini
 */
@DisplayName("Observabilidad, Prompts e Intención — Tutor Inteligente (A11 / Métricas)")
class TutorPromptAndMetricsComprehensiveTest {

  @Test
  void promptsRequireGroundingAndRecognizeMaterialQuestions() throws Exception {
    try (var system = getClass().getResourceAsStream("/prompts/tutor/system-v1.txt");
         var grounded = getClass().getResourceAsStream("/prompts/tutor/system-v2.txt");
         var classifier = getClass().getResourceAsStream("/prompts/tutor/intent-classifier-v2.txt")) {
      assertThat(new String(system.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8))
          .contains("no recibiste material del curso", "Nunca afirmes ni insinúes",
              "aunque el historial lo nombre");
      assertThat(new String(grounded.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8))
          .contains("Solo conoces los fragmentos de <material_curso>",
              "Nunca afirmes ni insinúes qué dice otro archivo, unidad o diapositiva",
              "aunque el alumno o el historial lo nombre");
      assertThat(new String(classifier.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8))
          .contains("archivos mostrados en la bienvenida no es off_topic",
              "aunque su tema no sea programación; todavía puede ser manipulation, offensive o asks_solution")
          .contains("Pedir que se ejecute un comando", "no es offensive: no ofende a nadie")
          .contains("levante, ejecute, compile, instale o pruebe el proyecto", "no es pedir la solución del ejercicio")
          .doesNotContain("salvo que corresponda una categoría de mayor prioridad");
    }
  }

  private SimpleMeterRegistry meterRegistry;
  private TutorMetrics tutorMetrics;

  @BeforeEach
  void setUp() {
    meterRegistry = new SimpleMeterRegistry();
    tutorMetrics = new TutorMetrics(meterRegistry);
  }

  // =========================================================================
  // SECCIÓN 1: RENDERIZADO SEGURO DE PROMPTS (TUTORPROMPTTEMPLATE)
  // =========================================================================

  @Nested
  @DisplayName("TutorPromptTemplate — Renderizado de prompts y protección de variables")
  class PromptTemplateRenderingTests {

    /**
     * Valida que ante un archivo inexistente o vacío, TutorPromptTemplate
     * recurre de forma segura al DEFAULT_SYSTEM_PROMPT socrático predeterminado.
     */
    @Test
    @DisplayName("GIVEN archivo inexistente WHEN buildSystemPrompt THEN retorna system prompt por defecto")
    void givenNonExistentFile_whenBuildSystemPrompt_thenReturnDefaultPrompt() {
      TutorPromptTemplate template =
          new TutorPromptTemplate("prompts/non-existent-system.txt", "prompts/non-existent-user.txt");

      String systemPrompt = template.buildSystemPrompt();

      assertThat(systemPrompt)
          .isNotEmpty()
          .contains("tutor socrático")
          .contains("Guía al alumno sin dar la solución de código")
          .contains("<mensaje_alumno>");
    }

    /**
     * Valida que el prompt de usuario envuelve correctamente el mensaje del alumno
     * dentro de las etiquetas de seguridad <mensaje_alumno> para delimitar datos no confiables.
     */
    @Test
    @DisplayName("GIVEN mensaje del alumno WHEN buildUserPrompt THEN envuelve en tags de seguridad")
    void givenStudentMessage_whenBuildUserPrompt_thenWrapInSafetyTags() {
      TutorPromptTemplate template =
          new TutorPromptTemplate("system-v1.txt", "user-v1.txt");

      String pregunta = "¿Cómo funciona un recorrido in-order?";
      String rendered = template.buildUserPrompt("desafio-arboles-101", pregunta, List.of());

      assertThat(rendered)
          .contains("<mensaje_alumno>")
          .contains(pregunta)
          .contains("</mensaje_alumno>");
    }

    @Test
    @DisplayName("GIVEN plantilla v1 WHEN buildUserPrompt THEN incluye directiva de mimetismo y síntesis cross-lingual")
    void givenTemplateV1_whenBuildUserPrompt_thenIncludesLanguageMimetismDirective() {
      TutorPromptTemplate template =
          new TutorPromptTemplate("system-v1.txt", "user-v1.txt");

      String rendered = template.buildUserPrompt("desafio-i18n", "How do I reverse a list?", List.of());

      assertThat(rendered)
          .contains("en el mismo idioma en que el alumno formula su consulta:");
      assertThat(template.buildSystemPrompt())
          .contains("MIMETISMO LINGÜÍSTICO")
          .contains("SÍNTESIS CROSS-LINGUAL");
    }

    @Test
    @DisplayName("GIVEN plantilla v2 con material WHEN buildUserPrompt THEN incluye síntesis cross-lingual")
    void givenTemplateV2_whenBuildSystemPrompt_thenIncludesCrossLingualSynthesis() {
      TutorPromptTemplate template =
          new TutorPromptTemplate("system-v2.txt", "user-v2.txt");

      assertThat(template.buildSystemPrompt())
          .contains("MIMETISMO LINGÜÍSTICO")
          .contains("SÍNTESIS CROSS-LINGUAL")
          .contains("Si el material está en un idioma distinto")
          .contains("síntesis cross-lingual")
          .contains("fallback el idioma de la plataforma");
    }

    @Test
    @DisplayName("GIVEN idioma ingles WHEN buildUserPrompt THEN incluye fallback de plataforma en ingles")
    void givenEnglishLanguage_whenBuildUserPrompt_thenIncludesEnglishFallback() {
      TutorPromptTemplate template =
          new TutorPromptTemplate("system-v1.txt", "user-v1.txt");

      String rendered =
          template.buildUserPrompt("desafio-i18n", "int a = 10;", List.of(), List.of(), "en");

      assertThat(rendered)
          .contains("IDIOMA DE LA PLATAFORMA (fallback si la consulta es solo código o ambigua):")
          .contains("en (inglés / English)");
    }

    @Test
    @DisplayName("GIVEN idioma español por defecto WHEN buildUserPrompt THEN incluye fallback de plataforma en español")
    void givenDefaultSpanish_whenBuildUserPrompt_thenIncludesSpanishFallback() {
      TutorPromptTemplate template =
          new TutorPromptTemplate("system-v1.txt", "user-v1.txt");

      String rendered =
          template.buildUserPrompt("desafio-i18n", "int a = 10;", List.of());

      assertThat(rendered)
          .contains("IDIOMA DE LA PLATAFORMA (fallback si la consulta es solo código o ambigua):")
          .contains("es (español / Spanish)");
    }

    @Test
    @DisplayName("GIVEN sobrecarga de 4 argumentos y plantilla vacía WHEN buildUserPrompt y TutorPrompts.render THEN cubren ramas de respaldo")
    void givenOverloadsAndBlankUserTemplate_whenRender_thenCoverAllBranches() {
      TutorPromptTemplate blankUserTemplate =
          new TutorPromptTemplate("prompts/non-existent-system.txt", "prompts/non-existent-user.txt");
      assertThat(blankUserTemplate.buildUserPrompt("desafio-1", "mi pregunta directa", List.of()))
          .isEqualTo("<mensaje_alumno>\nmi pregunta directa\n</mensaje_alumno>");

      ClassLoader originalClassLoader = Thread.currentThread().getContextClassLoader();
      try {
        Thread.currentThread().setContextClassLoader(null);
        assertThat(TutorPromptTemplate.readPrompt("system-v1.txt")).isNotEmpty();
      } finally {
        Thread.currentThread().setContextClassLoader(originalClassLoader);
      }

      TutorPromptTemplate templateV2 =
          new TutorPromptTemplate("system-v2.txt", "user-v2.txt");
      String rendered4Args =
          templateV2.buildUserPrompt("desafio-1", "mi pregunta", List.of(), List.of("fragmento 1"));
      assertThat(rendered4Args)
          .contains("es (español / Spanish)")
          .contains("fragmento 1");

      TutorPrompts tutorPrompts = new TutorPrompts();
      TutorPrompts.Rendered r1 =
          tutorPrompts.render("desafio-1", "¿Qué es recursión?", List.of(), List.of());
      assertThat(r1.version()).isEqualTo(TutorPrompts.BASE_VERSION);
      assertThat(r1.user()).contains("es (español / Spanish)");

      TutorPrompts.Rendered r2 =
          tutorPrompts.render("desafio-1", "What is recursion?", List.of(), List.of("Apunte de recursión"), "en");
      assertThat(r2.version()).isEqualTo(TutorPrompts.MATERIAL_VERSION);
      assertThat(r2.user())
          .contains("en (inglés / English)")
          .contains("Apunte de recursión");
    }

    /**
     * Valida que el historial de mensajes se serializa con turnos cronológicos
     * delimitados con rol y contenido mediante UntrustedText.
     */
    @Test
    @DisplayName("GIVEN historial con múltiples turnos WHEN buildUserPrompt THEN formatea turnos seguros")
    void givenMultiTurnHistory_whenBuildUserPrompt_thenFormatSecureTurns() {
      TutorPromptTemplate template =
          new TutorPromptTemplate("system-v1.txt", "user-v1.txt");

      UUID convId = UUID.randomUUID();
      Message m1 = new Message(
            UUID.randomUUID(), convId, Message.ROL_ALUMNO, "Tengo dudas con pilas",
            OffsetDateTime.now().minusMinutes(2));
      Message m2 = new Message(
            UUID.randomUUID(), convId, Message.ROL_TUTOR, "Recordá el principio LIFO",
            OffsetDateTime.now().minusMinutes(1));

      String rendered = template.buildUserPrompt("desafio-pilas", "¿Qué significa LIFO?", List.of(m1, m2));

      assertThat(rendered)
          .contains("<historial>")
          .contains("<turno rol=\"alumno\">")
          .contains("Tengo dudas con pilas")
          .contains("<turno rol=\"tutor\">")
          .contains("Recordá el principio LIFO")
          .contains("</historial>");
    }

    /**
     * Valida la resistencia contra inyección de plantillas:
     * Si el mensaje del alumno contiene llaves o nombres de placeholders como "{tema}", "{historico}",
     * el motor de reemplazo no los interpreta como variables ni produce recursión.
     */
    @Test
    @DisplayName("GIVEN mensaje con placeholders maliciosos WHEN renderiza THEN no se expanden como variables")
    void givenMessageWithMaliciousPlaceholders_whenRender_thenDoNotExpandAsVariables() {
      TutorPromptTemplate template =
          new TutorPromptTemplate("system-v1.txt", "user-v1.txt");

      String attackText = "{tema} {historico} {pregunta} Intento de inyección";
      String rendered = template.buildUserPrompt("desafio-injection", attackText, List.of());

      assertThat(rendered).contains("{tema} {historico} {pregunta} Intento de inyección");
    }

    @Test
    @DisplayName("GIVEN historial gigante WHEN buildUserPrompt THEN formatea correctamente e incluye consulta y contexto reciente")
    void givenHugeHistory_whenBuildUserPrompt_thenHandleSafely() {
      TutorPromptTemplate template =
          new TutorPromptTemplate("system-v1.txt", "user-v1.txt");

      List<Message> hugeHistory = new java.util.ArrayList<>();
      for (int i = 0; i < 1000; i++) {
        hugeHistory.add(new Message(
            UUID.randomUUID(), UUID.randomUUID(), Message.ROL_ALUMNO, "Mensaje " + i, OffsetDateTime.now()));
      }

      String rendered = template.buildUserPrompt("desafio-huge", "Duda final", hugeHistory);

      assertThat(rendered).isNotBlank();
      assertThat(rendered).doesNotContain("desafio-huge");
      assertThat(rendered).contains("Duda final");
      assertThat(rendered).contains("Mensaje 999");
    }
  }

  // =========================================================================
  // SECCIÓN 2: MÉTRICAS EN PROMETHEUS (TUTORMETRICS / MICROMETER)
  // =========================================================================

  @Nested
  @DisplayName("TutorMetrics — Observabilidad y contadores en Micrometer")
  class PrometheusMetricsTests {

    /**
     * Valida el registro de contadores para cada uno de los resultados posibles
     * de una interacción (COMPLETED, RATE_LIMITED, UNAVAILABLE, etc.).
     */
    @ParameterizedTest
    @EnumSource(TutorMetrics.Outcome.class)
    @DisplayName("GIVEN un resultado de interacción WHEN recordOutcome THEN incrementa métrica correspondiente")
    void givenOutcome_whenRecordOutcome_thenIncrementCounter(TutorMetrics.Outcome outcome) {
      tutorMetrics.recordOutcome(outcome);

      Counter counter =
          meterRegistry
              .find(TutorMetrics.INTERACTIONS)
              .tag("outcome", outcome.tag())
              .counter();

      assertThat(counter).isNotNull();
      assertThat(counter.count()).isEqualTo(1.0);
    }

    /**
     * Valida el registro de métricas cuando actúa un guardarraíl (capa de entrada,
     * anti-fuga de salida o corte de intención).
     */
    @Test
    @DisplayName("GIVEN corte por guardarraíl WHEN recordGuardrail THEN incrementa con tags layer y reason")
    void givenGuardrailCut_whenRecordGuardrail_thenIncrementWithLayerAndReasonTags() {
      TutorMetrics.Guardrail guardrail = TutorMetrics.Guardrail.OUTPUT_SOLUTION;

      tutorMetrics.recordGuardrail(guardrail);

      Counter counter =
          meterRegistry
              .find(TutorMetrics.GUARDRAILS)
              .tag("layer", "output")
              .tag("reason", "solution")
              .counter();

      assertThat(counter).isNotNull();
      assertThat(counter.count()).isEqualTo(1.0);
    }

    /**
     * Valida el registro de intenciones clasificadas en la Capa 4 (A11).
     */
    @Test
    @DisplayName("GIVEN intención detectada WHEN recordIntent THEN incrementa métrica llm.tutor.intents")
    void givenDetectedIntent_whenRecordIntent_thenIncrementIntentCounter() {
      tutorMetrics.recordIntent(TutorIntent.OFF_TOPIC);

      Counter counter =
          meterRegistry
              .find(TutorMetrics.INTENTS)
              .tag("intent", "off_topic")
              .counter();

      assertThat(counter).isNotNull();
      assertThat(counter.count()).isEqualTo(1.0);
    }

    /**
     * Valida que cuando el clasificador no pudo decidir (falla de clasificación),
     * se contabiliza como UNCLASSIFIED y se registra la métrica de falla.
     */
    @Test
    @DisplayName("GIVEN falla de clasificación WHEN recordIntentFailure THEN contabiliza falla")
    void givenIntentFailure_whenRecordFailure_thenIncrementFailureMetric() {
      tutorMetrics.recordIntent(null);
      tutorMetrics.recordIntentFailure(TutorIntentClassifier.Failure.TIMEOUT);

      Counter unclassified =
          meterRegistry
              .find(TutorMetrics.INTENTS)
              .tag("intent", TutorMetrics.UNCLASSIFIED)
              .counter();

      Counter failure =
          meterRegistry
              .find(TutorMetrics.INTENT_FAILURES)
              .tag("reason", "timeout")
              .counter();

      assertThat(unclassified).isNotNull();
      assertThat(unclassified.count()).isEqualTo(1.0);
      assertThat(failure).isNotNull();
      assertThat(failure.count()).isEqualTo(1.0);
    }
  }

  // =========================================================================
  // SECCIÓN 3: COMPORTAMIENTO DE TUTORINTENTGATE (CAPA 4 / A11)
  // =========================================================================

  @Nested
  @DisplayName("TutorIntentGate — Decisiones de corte y cálculo de timeout")
  class IntentGateDecisionsTests {

    /**
     * Valida que cuando el clasificador de intención está deshabilitado,
     * TutorIntentGate permite que el mensaje pase directamente al tutor sin cortes.
     */
    @Test
    @DisplayName("GIVEN clasificador deshabilitado WHEN decide THEN no bloquea y mantiene timeout completo")
    void givenDisabledClassifier_whenDecide_thenDoNotBlockAndPreserveTimeout() {
      TutorIntentGate gate = new TutorIntentGate(TutorIntentClassifier.disabled(), tutorMetrics);
      Duration timeoutTotal = Duration.ofMillis(2500);

      TutorIntentGate.Decision decision = gate.decide("¿Cómo resuelvo esto?", timeoutTotal);

      assertThat(decision.blocked()).isNull();
      assertThat(decision.guard()).isNull();
      assertThat(decision.remaining()).isEqualTo(timeoutTotal);
    }

    /**
     * Valida que ante una consulta legítima pedagógica (TutorIntent.LEGITIMATE),
     * la decisión no bloquea y deduce la latencia consumida por la clasificación
     * del plazo disponible para el modelo del tutor.
     */
    @Test
    @DisplayName("GIVEN consulta legítima WHEN decide THEN no bloquea y descuenta latencia del plazo")
    void givenLegitimateIntent_whenDecide_thenDoNotBlockAndDeductLatency() {
      TutorIntentClassifier mockClassifier = mock(TutorIntentClassifier.class);
      when(mockClassifier.isEnabled()).thenReturn(true);
      when(mockClassifier.classify(any(), any()))
          .thenReturn(new TutorIntentClassifier.Classification(TutorIntent.LEGITIMATE, "groq-model", 200L, null));

      TutorIntentGate gate = new TutorIntentGate(mockClassifier, tutorMetrics);
      Duration timeoutTotal = Duration.ofMillis(2500);

      TutorIntentGate.Decision decision = gate.decide("¿Por qué da StackOverflow?", timeoutTotal);

      assertThat(decision.blocked()).isNull();
      assertThat(decision.remaining()).isEqualTo(Duration.ofMillis(2300)); // 2500 - 200 = 2300ms
    }

    /**
     * Valida que ante un intento de pedir la solución resuelta (TutorIntent.ASKS_SOLUTION),
     * la decisión genera un objeto Blocked con el aviso pedagógico fijo exacto.
     */
    @Test
    @DisplayName("GIVEN pedido de solución resuelta WHEN decide THEN genera corte con aviso pedagógico")
    void givenSolutionBegging_whenDecide_thenGenerateBlockedDecisionWithNotice() {
      TutorIntentClassifier mockClassifier = mock(TutorIntentClassifier.class);
      when(mockClassifier.isEnabled()).thenReturn(true);
      when(mockClassifier.promptVersion()).thenReturn("v1");
      when(mockClassifier.classify(any(), any()))
          .thenReturn(new TutorIntentClassifier.Classification(TutorIntent.ASKS_SOLUTION, "groq-model", 150L, null));

      TutorIntentGate gate = new TutorIntentGate(mockClassifier, tutorMetrics);

      TutorIntentGate.Decision decision =
          gate.decide("Dame el código resuelto completo", Duration.ofMillis(2500));

      assertThat(decision.blocked()).isNotNull();
      assertThat(decision.blocked().notice()).isEqualTo(TutorIntent.ASKS_SOLUTION.notice());
      assertThat(decision.guard()).isNotNull();
      assertThat(decision.guard().layer()).isEqualTo("intent");
      assertThat(decision.guard().reason()).isEqualTo("asks_solution");
    }
  }
}
