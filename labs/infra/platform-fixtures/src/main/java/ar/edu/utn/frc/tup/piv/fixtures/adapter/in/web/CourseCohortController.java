package ar.edu.utn.frc.tup.piv.fixtures.adapter.in.web;

import ar.edu.utn.frc.tup.piv.fixtures.adapter.in.web.dto.CohortResponse;
import ar.edu.utn.frc.tup.piv.fixtures.adapter.in.web.dto.MembershipResponse;
import ar.edu.utn.frc.tup.piv.fixtures.application.exception.InvalidRequestException;
import ar.edu.utn.frc.tup.piv.fixtures.application.service.CourseCohortService;
import java.util.List;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Endpoints de cohortes. La identidad llega validada desde el
 * simulador de Gateway en X-User-Id; no se valida JWT aquí.
 */
@RestController
@RequestMapping(path = "/api/course/course-cohorts", produces = MediaType.APPLICATION_JSON_VALUE)
public final class CourseCohortController {

  /** Servicio de cohortes y membresías. */
  private final CourseCohortService service;

  /**
   * @param serviceParam servicio de cohortes y membresías
   */
  public CourseCohortController(CourseCohortService serviceParam) {
    this.service = serviceParam;
  }

  /**
   * @param userIdHeader identidad del usuario inyectada por el Gateway
   * @return cohortes del usuario
   */
  @GetMapping("/me")
  public List<CohortResponse> myCohorts(@RequestHeader("X-User-Id") String userIdHeader) {
    UUID userId = parseUuid(userIdHeader, "X-User-Id debe ser un UUID válido");
    return service.cohortsOf(userId).stream().map(CohortResponse::fromDomain).toList();
  }

  /**
   * @param id identificador de la cohorte
   * @param userIdParam usuario a consultar
   * @return membresía con permisos derivados
   */
  @GetMapping("/{id}/membership")
  public MembershipResponse membership(
      @PathVariable("id") String id,
      @RequestParam("user_id") String userIdParam) {
    UUID cohortId = parseUuid(id, "id de cohorte debe ser un UUID válido");
    UUID userId = parseUuid(userIdParam, "user_id debe ser un UUID válido");
    return MembershipResponse.fromDomain(service.membershipOf(cohortId, userId));
  }

  private static UUID parseUuid(String raw, String message) {
    try {
      return UUID.fromString(raw);
    } catch (IllegalArgumentException ex) {
      throw new InvalidRequestException(message, ex);
    }
  }
}
