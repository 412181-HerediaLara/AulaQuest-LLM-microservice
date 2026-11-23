package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.InteractionUsagePort.Lane;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentChatAllowance;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookKeyChoice;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookStatusService;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.time.OffsetDateTime;
import java.util.List;

/** Lo que el alumno ve arriba del cuaderno: interacciones, créditos y key. */
interface NotebookStatusView {

  /** Campos viejos del contador, en null cuando responde con su key.
   * @param remainingQuestions interacciones que le quedan
   * @param dailyQuota interacciones por período */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  record Quota(@JsonProperty("remaining_questions") Integer remainingQuestions,
      @JsonProperty("daily_quota") Integer dailyQuota) {
    static Quota of(AgentChatAllowance.Usage usage) {
      return usage == null || usage.lane() == Lane.STUDENT_KEY ? new Quota(null, null)
          : new Quota(usage.remaining(), usage.limit());
    }
  }

  // Uso del carril que rige: el límite del curso o el techo de la key propia.
  /** @param unlimited si responde con su key: sin límite del curso ni créditos
   * @param lane COURSE o STUDENT_KEY
   * @param limit interacciones por período del carril
   * @param used usadas en el período
   * @param period DAILY, WEEKLY o MONTHLY
   * @param resetsAt cuándo se restablecen */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  record Usage(boolean unlimited, String lane, Integer limit, Integer used, String period,
      @JsonProperty("resets_at") OffsetDateTime resetsAt) {
    static Usage of(AgentChatAllowance.Usage usage) {
      return new Usage(usage.lane() == Lane.STUDENT_KEY, usage.lane().name(), usage.limit(), usage.used(),
          usage.period(), usage.resetsAt());
    }

    /** @return las que le quedan en el carril */
    @JsonProperty("remaining")
    Integer remaining() {
      return Math.max(0, limit - used);
    }
  }

  /** @param enforcement ENFORCE, OBSERVE u OFF
   * @param availableCredits créditos disponibles, sin pasar a float
   * @param resetsAt siempre null: los créditos los recarga el docente */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  record Credits(String enforcement, @JsonProperty("available_credits") String availableCredits,
      @JsonProperty("resets_at") OffsetDateTime resetsAt) {
    static Credits of(NotebookStatusService.Credits credits) {
      return credits == null ? null : new Credits(credits.enforcement(), credits.availableCredits(), null);
    }
  }

  /** @param source student o course: con cuál responde
   * @param hasKey si el alumno tiene alguna key cargada
   * @param applicable si su key, activa y del proveedor del curso, podría responder
   * @param reason por qué no responde con su key, o null
   * @param courseProviders proveedores del modelo del curso
   * @param chosen lo que eligió el alumno y el tope con su key */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  record Key(String source, @JsonProperty("has_key") boolean hasKey, boolean applicable, String reason,
      @JsonProperty("course_providers") List<String> courseProviders, @JsonUnwrapped Chosen chosen) {
    static Key of(NotebookKeyChoice choice, Integer studentDailyLimit) {
      return new Key(choice.source(), choice.hasKey(), choice.applicable(), choice.reason(),
          choice.courseProviders(), new Chosen(choice.choice().wireName(), studentDailyLimit));
    }
  }

  /** @param choice student o course: lo que eligió el alumno
   * @param studentDailyLimit tope diario que rige en el curso con su key */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  record Chosen(String choice, @JsonProperty("student_daily_limit") Integer studentDailyLimit) { }
}
