package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.budget;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ExposureResolutionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.CreditPresentationPolicy;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Retenciones EXPOSED pendientes, con lo que pide su resolución.
 * @param courseCohortId cohorte consultada
 * @param unit unidad de los importes en Créditos
 * @param total operaciones EXPOSED pendientes, aunque la página sea menor
 * @param items página, las más antiguas primero */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record ExposureListResponse(@JsonProperty("course_cohort_id") UUID courseCohortId, String unit, long total,
    List<Item> items) {

  /** @param course cohorte de la ruta
   * @param exposures página del ledger
   * @return respuesta pública, sin credenciales ni contenido */
  public static ExposureListResponse from(UUID course, ExposureResolutionPort.Exposures exposures) {
    return new ExposureListResponse(course, CreditPresentationPolicy.UNIT, exposures.total(),
        exposures.items().stream().map(Item::from).toList());
  }

  /** Campos planos en el JSON; los grupos solo ordenan el record.
   * @param target operación, generación, alumno y función
   * @param held retención en USD y Créditos, e intentos
   * @param timeline instantes y correlación de origen
   * @param status si se puede resolver y, si no, por qué */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record Item(@JsonUnwrapped Target target, @JsonUnwrapped Held held, @JsonUnwrapped Timeline timeline,
      @JsonUnwrapped Status status) {

    static Item from(ExposureResolutionPort.Exposure exposure) {
      var origin = exposure.origin();
      var retention = exposure.retention();
      var blocker = exposure.blocker();
      return new Item(new Target(exposure.operationId(), exposure.generation(), origin.studentId(), origin.functionKey()),
          new Held(retention.heldUsd().toPlainString(),
              CreditPresentationPolicy.convert(retention.heldUsd(), RoundingMode.DOWN).exactCredits(), retention.attempts()),
          new Timeline(exposure.timeline().createdAt(), exposure.timeline().leaseExpiresAt(), origin.requestId()),
          new Status(exposure.resolvable(), blocker == null ? null : blocker.name()));
    }
  }

  /** @param operationId operación a resolver
   * @param expectedGeneration valor a enviar en la resolución
   * @param studentId alumno de la cuenta, null en cuentas de curso
   * @param function función del despacho */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record Target(@JsonProperty("operation_id") UUID operationId,
      @JsonProperty("expected_generation") long expectedGeneration, @JsonProperty("student_id") UUID studentId,
      String function) { }

  /** @param heldUsd retención en USD
   * @param heldCredits misma retención en Créditos exactos (released_credits)
   * @param attempts intentos físicos de la operación */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record Held(@JsonProperty("held_usd") String heldUsd, @JsonProperty("held_credits") String heldCredits,
      int attempts) { }

  /** @param createdAt alta de la operación
   * @param leaseExpiresAt vencimiento del lease
   * @param requestId X-Request-Id del pedido que la originó */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record Timeline(@JsonProperty("created_at") Instant createdAt,
      @JsonProperty("lease_expires_at") Instant leaseExpiresAt, @JsonProperty("request_id") String requestId) { }

  /** @param resolvable si la resolución la aceptaría ahora
   * @param blockedBy motivo de los 409 de la resolución, null si se puede */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record Status(boolean resolvable, @JsonProperty("blocked_by") String blockedBy) { }
}
