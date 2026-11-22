package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import java.lang.reflect.Method;
import org.springframework.core.MethodParameter;
import org.springframework.validation.BeanPropertyBindingResult;
import org.springframework.validation.beanvalidation.SpringValidatorAdapter;
import org.springframework.web.bind.MethodArgumentNotValidException;

/**
 * Valida un cuerpo después de la guarda de identidad. Con {@code @Valid} en el
 * parámetro, Spring valida el cuerpo antes de entrar al método y un principal
 * de servicio recibiría un 400 en lugar de ser rechazado. Las rutas humanas
 * reciben el cuerpo sin {@code @Valid}, corren la guarda y recién entonces
 * llaman a {@link #validate(Object)}, que responde igual que {@code @Valid}.
 */
public final class GuardedBodyValidation {

  /** Validador de Bean Validation, igual al de {@code @Valid}. */
  private static final Validator VALIDATOR = Validation.buildDefaultValidatorFactory().getValidator();
  /** Método que da el parámetro del error. */
  private static final Method PARAMETER_OWNER = owner();

  private GuardedBodyValidation() { }

  /**
   * Valida el cuerpo y falla con el mismo error que {@code @Valid}.
   *
   * @param body cuerpo ya leído
   * @param <T> tipo del cuerpo
   * @return el mismo cuerpo, válido
   * @throws MethodArgumentNotValidException si alguna restricción falla
   */
  public static <T> T validate(T body) throws MethodArgumentNotValidException {
    var errors = new BeanPropertyBindingResult(body, "body");
    new SpringValidatorAdapter(VALIDATOR).validate(body, errors);
    if (errors.hasErrors()) {
      throw new MethodArgumentNotValidException(new MethodParameter(PARAMETER_OWNER, 0), errors);
    }
    return body;
  }

  private static Method owner() {
    try {
      return GuardedBodyValidation.class.getDeclaredMethod("validate", Object.class);
    } catch (NoSuchMethodException e) {
      throw new IllegalStateException(e);
    }
  }
}
