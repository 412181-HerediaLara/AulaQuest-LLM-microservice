package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.ModelInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagQueryGuardrail;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.IndividualBudgetInvocation;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.LogicalInvocationRequest;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.MultidomainBudgetGate;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookPdfException;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookPdfProperties;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookRuntime;
import ar.edu.utn.frc.tup.piv.llm.configuration.MultidomainBudgetSettings;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.PdfConfig;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.PdfContent;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.SummaryPlan;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.TutorProfile;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class NotebookPdfWriterTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID STUDENT_ID = UUID.randomUUID();
  private static final UUID DOC = UUID.randomUUID();
  private static final CallerIdentity STUDENT = CallerIdentity.ofUser(STUDENT_ID, "req", "00-t-01");
  private static final DocumentChunk CHUNK =
      DocumentChunk.nuevo(COURSE, DOC, "apunte.pdf", 4, 1, "Kafka reparte particiones.").conSimilitud(0.9);

  private final ModelInvocationService models = mock(ModelInvocationService.class);
  private final NotebookRuntime runtime = mock(NotebookRuntime.class);
  private final AgentChatPolicy policy = mock(AgentChatPolicy.class);
  private final AtomicInteger beats = new AtomicInteger();
  private NotebookPdfWriter writer;

  private static SummaryPlan plan(SummaryPlan.Depth depth) {
    return new SummaryPlan("Microservicios", "Parcial", null, List.of(
        new SummaryPlan.Section("s1", "Kafka", "Particiones", depth, true, false),
        new SummaryPlan.Section("s2", "Seguridad", "", SummaryPlan.Depth.BRIEF, false, true)),
        List.of("ejemplos"), List.of("Docker"));
  }

  private NotebookPdfWriter.Request request(int pages, boolean ownKey, SummaryPlan.Depth depth) {
    var config = new PdfConfig("Microservicios", pages, null, null, true, true, true, List.of());
    return new NotebookPdfWriter.Request(UUID.randomUUID(), UUID.randomUUID(), STUDENT, COURSE, UUID.randomUUID(),
        new NotebookPdfWriter.Frozen(plan(depth), config, Set.of(DOC), Set.of(), ownKey), beats::incrementAndGet);
  }

  private void modelSays(String... replies) {
    var stub = when(models.invokeWithActor(eq(ModelFunction.AGENT), anyString(), anyString(), any(), any()));
    for (String reply : replies) {
      stub = stub.thenReturn(new ModelInvocationResult(reply, "tok", "model"));
    }
  }

  @BeforeEach
  void setUp() {
    var budget = new MultidomainBudgetGate(new MultidomainBudgetSettings(Set.of()),
        mock(IndividualBudgetInvocation.class));
    var limits = new AgentChatService.Limits(mock(AgentChatAllowance.class), budget, mock(RagQueryGuardrail.class),
        new AgentMentionMetrics(new SimpleMeterRegistry()), Clock.systemUTC(), policy);
    writer = new NotebookPdfWriter(models, limits, runtime, new NotebookPdfProperties(true, 100, 1000));
    when(runtime.tutorProfile(any(), any(), any())).thenReturn(TutorProfile.SYSTEM);
    when(runtime.retrieve(eq(COURSE), eq(STUDENT), eq("Kafka\nParticiones"), any(), any()))
        .thenReturn(new NotebookRuntime.Retrieved(List.of(CHUNK), List.of()));
    when(runtime.retrieve(eq(COURSE), eq(STUDENT), eq("Seguridad"), any(), any()))
        .thenReturn(new NotebookRuntime.Retrieved(List.of(), List.of()));
  }

  // Un reintento manual vuelve a contar los intentos desde cero: las claves de
  // cobro salen del reclamo, así no repiten las de la ronda anterior.
  @Test
  void eachClaimOfTheSameJobChargesWithItsOwnKeys() {
    var gate = mock(MultidomainBudgetGate.class);
    when(gate.invoke(any(), any(), any(), any())).thenAnswer(call -> call.<Supplier<?>>getArgument(3).get());
    var limits = new AgentChatService.Limits(mock(AgentChatAllowance.class), gate, mock(RagQueryGuardrail.class),
        new AgentMentionMetrics(new SimpleMeterRegistry()), Clock.systemUTC(), policy);
    var charged = new NotebookPdfWriter(models, limits, runtime, new NotebookPdfProperties(true, 100, 1000));
    modelSays("Kafka reparte particiones [1].");
    UUID job = UUID.randomUUID();
    var config = new PdfConfig("Microservicios", 1, null, null, true, true, true, List.of());
    var frozen = new NotebookPdfWriter.Frozen(plan(SummaryPlan.Depth.NORMAL), config, Set.of(DOC), Set.of(), false);

    charged.write(new NotebookPdfWriter.Request(job, UUID.randomUUID(), STUDENT, COURSE, null, frozen, () -> { }));
    charged.write(new NotebookPdfWriter.Request(job, UUID.randomUUID(), STUDENT, COURSE, null, frozen, () -> { }));

    ArgumentCaptor<LogicalInvocationRequest> requests = ArgumentCaptor.forClass(LogicalInvocationRequest.class);
    verify(gate, atLeast(4)).invoke(any(), requests.capture(), any(), any());
    var keys = requests.getAllValues().stream().map(request -> request.key().idempotencyKey()).toList();
    assertThat(keys).doesNotHaveDuplicates();
  }

  @Test
  void writesEachSectionWithTheSourcesAndSaysWhenTheyDoNotCoverIt() {
    modelSays("[MATERIAL] ## Kafka\nKafka reparte particiones [1] y también [9].");

    PdfContent content = writer.write(request(1, false, SummaryPlan.Depth.NORMAL));

    assertThat(content.title()).isEqualTo("Microservicios");
    assertThat(content.sources()).containsExactly("apunte.pdf (p. 4)");
    assertThat(content.sections().get(0).markdown()).isEqualTo("Kafka reparte particiones [1] y también.");
    assertThat(content.sections().get(1).uncovered()).isTrue();
    assertThat(content.sections().get(1).markdown()).isEqualTo(NotebookPdfWriter.UNCOVERED_TEXT);
    ArgumentCaptor<String> system = ArgumentCaptor.forClass(String.class);
    ArgumentCaptor<String> user = ArgumentCaptor.forClass(String.class);
    verify(models).invokeWithActor(eq(ModelFunction.AGENT), system.capture(), user.capture(), any(), eq(STUDENT));
    assertThat(system.getValue()).isEqualTo(NotebookPdfWriter.SECTION_SYSTEM_PROMPT);
    assertThat(user.getValue()).contains("<plan_del_resumen>", "<seccion>", "Título: Kafka", "Foco: Particiones",
        "Ejemplos: sí", "[1] Fuente: \"apunte.pdf (p. 4)\"", "Kafka reparte particiones.");
    assertThat(beats.get()).isGreaterThanOrEqualTo(3);
  }

  @Test
  void writesALongSectionInPartsWithTheEndOfThePreviousOne() {
    modelSays("Primera parte [1].", "Segunda parte [1].", "Tercera parte.", "Cuarta.", "Quinta.", "Sexta.");

    PdfContent content = writer.write(request(10, false, SummaryPlan.Depth.DEEP));

    assertThat(content.sections().get(0).markdown()).startsWith("Primera parte [1].\n\nSegunda parte [1].");
    ArgumentCaptor<String> user = ArgumentCaptor.forClass(String.class);
    verify(models, atLeast(2)).invokeWithActor(eq(ModelFunction.AGENT), anyString(), user.capture(), any(), any());
    assertThat(user.getAllValues().get(1)).contains("<texto_anterior>", "Primera parte", "Parte 2 de ");
  }

  @Test
  void failsWhenNoSectionHasMaterial() {
    when(runtime.retrieve(eq(COURSE), eq(STUDENT), eq("Kafka\nParticiones"), any(), any()))
        .thenReturn(new NotebookRuntime.Retrieved(List.of(), List.of()));

    assertThatThrownBy(() -> writer.write(request(1, false, SummaryPlan.Depth.NORMAL)))
        .isInstanceOf(NotebookPdfException.class).extracting(failure -> ((NotebookPdfException) failure).code())
        .isEqualTo("PDF_NO_MATERIAL");
    verify(models, never()).invokeWithActor(any(), anyString(), anyString(), any(), any());
  }

  @Test
  void anEmptyAnswerLeavesTheSectionUncoveredAndWithoutAnyTextThereIsNoPdf() {
    modelSays("");

    assertThatThrownBy(() -> writer.write(request(1, false, SummaryPlan.Depth.NORMAL)))
        .isInstanceOf(NotebookPdfException.class).extracting(failure -> ((NotebookPdfException) failure).code())
        .isEqualTo("PDF_NO_MATERIAL");
  }

  @Test
  void withTheOwnKeyItFailsIfTheKeyIsGone() {
    when(runtime.studentKey(COURSE, STUDENT)).thenReturn(null);

    assertThatThrownBy(() -> writer.write(request(1, true, SummaryPlan.Depth.NORMAL)))
        .isInstanceOf(NotebookPdfException.class).extracting(failure -> ((NotebookPdfException) failure).code())
        .isEqualTo("PDF_STUDENT_KEY_FAILED");
  }

  @Test
  void withCosmeticCreditsItCallsTheModelDirectly() {
    when(policy.usesCosmeticCredits()).thenReturn(true);
    modelSays("Kafka [1].");

    writer.write(request(1, false, SummaryPlan.Depth.NORMAL));

    verify(models, times(1)).invokeWithActor(any(), anyString(), anyString(), any(), any());
  }

  @Test
  void condensesTheLongestSectionOnce() {
    modelSays("Corto [1].");
    var content = new PdfContent("T", List.of(new PdfContent.Section("Kafka", "uno ".repeat(900), false),
        new PdfContent.Section("Seguridad", NotebookPdfWriter.UNCOVERED_TEXT, true)), List.of("a"));

    var shorter = writer.condense(request(2, false, SummaryPlan.Depth.NORMAL), content, 1);

    assertThat(shorter.sections().get(0).markdown()).isEqualTo("Corto [1].");
    ArgumentCaptor<String> system = ArgumentCaptor.forClass(String.class);
    verify(models).invokeWithActor(any(), system.capture(), anyString(), any(), any());
    assertThat(system.getValue()).isEqualTo(NotebookPdfWriter.CONDENSE_SYSTEM_PROMPT);
  }

  @Test
  void doesNotCondenseUncoveredOrEmptyContentAndKeepsItIfTheModelAnswersNothing() {
    var uncovered = new PdfContent("T", List.of(new PdfContent.Section("A", "x", true)), List.of());
    assertThat(writer.condense(request(1, false, SummaryPlan.Depth.NORMAL), uncovered, 1)).isSameAs(uncovered);
    var empty = new PdfContent("T", List.of(), List.of());
    assertThat(writer.condense(request(1, false, SummaryPlan.Depth.NORMAL), empty, 1)).isSameAs(empty);

    modelSays("");
    var content = new PdfContent("T", List.of(new PdfContent.Section("A", "uno dos", false)), List.of());
    assertThat(writer.condense(request(1, false, SummaryPlan.Depth.NORMAL), content, 1)).isSameAs(content);
  }
}
