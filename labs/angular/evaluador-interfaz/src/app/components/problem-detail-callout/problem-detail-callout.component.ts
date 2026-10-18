import { ChangeDetectionStrategy, Component, computed, input, output } from '@angular/core';
import { ArcadeTone, GenericButton, GenericCallout } from '@2026-p4-fe/ui';
import { ProblemDetail } from '../../models/evaluador.models';

/** Título por código para los errores que la US pide explicar (400, 429 y 5xx). */
const TITLE_BY_STATUS: Record<number, string> = {
  0: 'Sin conexión con el Gateway',
  400: 'La solicitud tiene datos inválidos',
  401: 'Falta autenticación',
  403: 'Sin permiso para esta operación',
  404: 'No existe',
  409: 'Conflicto con el estado actual',
  422: 'La solicitud no se puede procesar',
  429: 'Demasiadas solicitudes: esperá antes de reintentar',
};

/**
 * Banner accesible de un error del servicio (RFC 7807). Pieza compartida entre demos: misma API
 * que el de labs/angular/generador-interfaz, sin la parte propia del generador. No reintenta nada: el
 * botón «Cerrar» solo emite `dismiss`. Muestra título, detalle, violaciones y `retry_after`.
 */
@Component({
  selector: 'app-problem-detail-callout',
  standalone: true,
  imports: [GenericCallout, GenericButton],
  templateUrl: './problem-detail-callout.component.html',
  styleUrl: './problem-detail-callout.component.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class ProblemDetailCalloutComponent {
  /** ProblemDetail o mensaje de texto; null oculta el banner. */
  readonly problem = input<ProblemDetail | string | null>(null);
  /** Título propio; si no se da, sale del código HTTP. */
  readonly customTitle = input<string | null>(null);
  /** Tono del banner (por defecto 'red'). */
  readonly tone = input<ArcadeTone>('red');
  /** Si se puede desplegar el JSON crudo del error. */
  readonly allowRawInspection = input<boolean>(true);
  /** El usuario cerró el banner. */
  readonly dismiss = output<void>();

  readonly displayTitle = computed(() => {
    const custom = this.customTitle();
    if (custom) {
      return custom;
    }
    const p = this.problem();
    if (!p || typeof p === 'string') {
      return 'Error';
    }
    const status = p.status;
    if (status === undefined) {
      return p.title ?? 'Error en la operación';
    }
    const known = TITLE_BY_STATUS[status] ?? (status >= 500 ? 'El servicio falló: reintentá más tarde' : null);
    return `HTTP ${status} — ${known ?? p.title ?? 'Error en la operación'}`;
  });

  readonly displayDetail = computed(() => {
    const p = this.problem();
    if (!p) {
      return '';
    }
    return typeof p === 'string' ? p : (p.detail ?? '');
  });

  readonly violations = computed(() => {
    const p = this.problem();
    return !p || typeof p === 'string' ? [] : (p.violations ?? []);
  });

  readonly retryAfter = computed(() => {
    const p = this.problem();
    if (!p || typeof p === 'string' || p.retry_after == null) {
      return null;
    }
    return `${p.retry_after} s`;
  });

  readonly rawJson = computed(() => {
    const p = this.problem();
    return !p || typeof p === 'string' ? null : JSON.stringify(p, null, 2);
  });
}
