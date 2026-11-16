package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.help;

import ar.edu.utn.frc.tup.piv.llm.application.service.help.HelpFeatureRouteService;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpInvalidParameterException;
import org.springframework.web.bind.annotation.BindParam;

/** Paginación opcional de cada tabla del listado de rutas.
 * @param page página de guías, desde cero
 * @param size guías por página, 1 a 200
 * @param orphansPage página de huérfanas, desde cero
 * @param orphansSize huérfanas por página, 1 a 200 */
public record HelpRoutePageParameters(Integer page, Integer size,
    @BindParam("orphans_page") Integer orphansPage, @BindParam("orphans_size") Integer orphansSize) {

  /** Filas por página si se pide página sin tamaño. */
  private static final int DEFAULT_SIZE = 50;

  /** Máximo de filas por página. */
  private static final int MAX_SIZE = 200;

  /** @return página de guías, o null si no se pidió */
  public HelpFeatureRouteService.Paging items() {
    return paging(page, size);
  }

  /** @return página de huérfanas, o null si no se pidió */
  public HelpFeatureRouteService.Paging orphans() {
    return paging(orphansPage, orphansSize);
  }

  private static HelpFeatureRouteService.Paging paging(Integer pageValue, Integer sizeValue) {
    if (pageValue == null && sizeValue == null) {
      return null;
    }
    int number = pageValue == null ? 0 : pageValue;
    int rows = sizeValue == null ? DEFAULT_SIZE : sizeValue;
    if (number < 0 || rows < 1 || rows > MAX_SIZE) {
      throw new HelpInvalidParameterException("page debe ser >= 0 y size entre 1 y " + MAX_SIZE);
    }
    return new HelpFeatureRouteService.Paging(number, rows);
  }
}
