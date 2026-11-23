package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent;

import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.startsWith;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.ApiExceptionHandler;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.ActiveStudentAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AgentEnablementPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookSourcePort.Original;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentEnablementService;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.NotebookSettings;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookSourceFileService;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookSourceOriginalService.OriginalFile;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayCallerDetails;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** El alumno ve su PDF incrustado o descarga el original; nadie más lo ve. */
class NotebookSourceFileControllerTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID STUDENT = UUID.randomUUID();
  private static final UUID SOURCE = UUID.randomUUID();
  private static final byte[] BYTES = "%PDF-1.7 contenido".getBytes(StandardCharsets.ISO_8859_1);

  private final ActiveStudentAuthorization courses = mock(ActiveStudentAuthorization.class);
  private final AgentEnablementPort enablementPort = mock(AgentEnablementPort.class);
  private final CourseAiGuard guard = mock(CourseAiGuard.class);
  private final NotebookSourceFileService originals = mock(NotebookSourceFileService.class);
  private MockMvc mvc;

  @BeforeEach
  void setUp() {
    when(courses.require(eq(COURSE), any())).thenAnswer(call -> call.getArgument(1));
    when(enablementPort.setting(COURSE)).thenReturn(Optional.empty());
    when(guard.allows(COURSE)).thenReturn(true);
    var access = new NotebookAccess(courses, new AgentEnablementService(enablementPort, "all"), guard,
        new NotebookSettings(true, true, 10, 20L * 1024 * 1024));
    mvc = MockMvcBuilders.standaloneSetup(new NotebookSourceFileController(access, originals))
        .setControllerAdvice(new ApiExceptionHandler())
        .addPlaceholderValue("app.api.private-path", "/api/llm")
        .build();
    var token = UsernamePasswordAuthenticationToken.authenticated(STUDENT.toString(), null, List.of());
    token.setDetails(new GatewayCallerDetails(STUDENT.toString(), "req-1", null, Set.of(), Set.of("STUDENT")));
    SecurityContextHolder.getContext().setAuthentication(token);
  }

  @AfterEach
  void clearSecurity() {
    SecurityContextHolder.clearContext();
  }

  private String url() {
    return "/api/llm/courses/" + COURSE + "/agent/notebook/sources/" + SOURCE + "/file";
  }

  @Test
  void aPdfIsServedInlineWithoutSniffingNorSharedCache() throws Exception {
    when(originals.file(eq(COURSE), any(), eq(SOURCE)))
        .thenReturn(new OriginalFile(new Original("Apunte ñandú.pdf", "application/pdf", BYTES), true));

    mvc.perform(get(url())).andExpect(status().isOk())
        .andExpect(header().string("Content-Type", "application/pdf"))
        .andExpect(header().string("Content-Disposition", allOf(startsWith("inline"), containsString("filename*="))))
        .andExpect(header().string("X-Content-Type-Options", "nosniff"))
        .andExpect(header().string("Cache-Control", allOf(containsString("no-store"), containsString("private"))))
        .andExpect(content().bytes(BYTES));
  }

  @Test
  void anythingElseIsAnAttachmentWithItsStoredType() throws Exception {
    when(originals.file(eq(COURSE), any(), eq(SOURCE))).thenReturn(new OriginalFile(new Original("tp.docx",
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document", BYTES), false));

    mvc.perform(get(url())).andExpect(status().isOk())
        .andExpect(header().string("Content-Type", startsWith("application/vnd.openxmlformats")))
        .andExpect(header().string("Content-Disposition", startsWith("attachment")))
        .andExpect(header().string("X-Content-Type-Options", "nosniff"));
  }

  @Test
  void anUnreadableStoredTypeIsServedAsPlainBytes() throws Exception {
    when(originals.file(eq(COURSE), any(), eq(SOURCE)))
        .thenReturn(new OriginalFile(new Original(null, "no es un tipo", BYTES), false));

    mvc.perform(get(url())).andExpect(status().isOk())
        .andExpect(header().string("Content-Type", "application/octet-stream"))
        .andExpect(header().string("Content-Disposition", containsString("original")));
    when(originals.file(eq(COURSE), any(), eq(SOURCE)))
        .thenReturn(new OriginalFile(new Original("x", " ", BYTES), false));
    mvc.perform(get(url())).andExpect(header().string("Content-Type", "application/octet-stream"));
  }

  @Test
  void withoutAnOriginalOrFromAnotherStudentItIsAProblemNotFound() throws Exception {
    when(originals.file(eq(COURSE), any(), eq(SOURCE))).thenThrow(new CodedException(
        CatalogCodes.LLM_NOTEBOOK_SOURCE_NOT_FOUND, "La fuente no tiene el archivo original guardado"));

    mvc.perform(get(url())).andExpect(status().isNotFound())
        .andExpect(header().string("Content-Type", startsWith("application/problem+json")))
        .andExpect(jsonPath("$.code").value("LLM_NOTEBOOK_SOURCE_NOT_FOUND"));
  }

  // SDD 22: la misma ruta sirve el PDF generado; mientras se genera es un 409.
  @Test
  void aGeneratedPdfThatIsStillBeingWrittenIsAProblemConflict() throws Exception {
    when(originals.file(eq(COURSE), any(), eq(SOURCE))).thenThrow(new CodedException(
        CatalogCodes.LLM_NOTEBOOK_PDF_NOT_READY, "El PDF todavía se está generando"));

    mvc.perform(get(url())).andExpect(status().isConflict())
        .andExpect(header().string("Content-Type", startsWith("application/problem+json")))
        .andExpect(jsonPath("$.code").value("LLM_NOTEBOOK_PDF_NOT_READY"));
  }

  @Test
  void onlyAnActiveStudentOfTheCourseGetsIt() throws Exception {
    when(courses.require(eq(COURSE), any())).thenThrow(LlmErrorCode.LLM_STUDENT_NOT_ACTIVE.exception("no"));

    mvc.perform(get(url())).andExpect(status().isForbidden());

    SecurityContextHolder.clearContext();
    mvc.perform(get(url())).andExpect(status().is4xxClientError());
    verify(originals, never()).file(any(), any(), any());
  }
}
