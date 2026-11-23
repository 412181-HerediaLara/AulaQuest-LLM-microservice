package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rag;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Enlace a probar antes de cargarlo como material (issue #557).
 * @param url enlace http o https */
public record RagLinkCheckRequest(
    @NotBlank(message = "url es obligatoria")
    @Size(max = RagLinkCheckRequest.MAX_URL_LENGTH, message = "url no puede superar los 2048 caracteres")
    @Pattern(regexp = "(?i)^https?://\\S+$", message = "url debe ser un enlace http o https")
    String url) {
  /** Largo máximo aceptado, el habitual de los navegadores. */
  public static final int MAX_URL_LENGTH = 2048;

  /** Quita espacios de los extremos. */
  public RagLinkCheckRequest {
    if (url != null) {
      url = url.trim();
    }
  }
}
