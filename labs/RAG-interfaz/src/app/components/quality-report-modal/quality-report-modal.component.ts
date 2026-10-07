import { ChangeDetectionStrategy, Component, computed, input, model, output } from '@angular/core';
import { GenericBadge, GenericCallout, GenericModal, GenericStat } from '@2026-p4-fe/ui';
import { RagQualityReport } from '../../models/rag-dashboard.models';

@Component({
  selector: 'app-quality-report-modal',
  standalone: true,
  imports: [GenericModal, GenericBadge, GenericCallout, GenericStat],
  templateUrl: './quality-report-modal.component.html',
  styleUrl: './quality-report-modal.component.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class QualityReportModalComponent {
  /** Abre/cierra el modal (model de dos vías con el dashboard). */
  readonly open = model(false);

  /** Reporte a mostrar; `null` mientras no haya uno cargado. */
  readonly report = input<RagQualityReport | null>(null);

  /** Emite cuando el modal se cierra (Escape, clic fuera o botón). */
  readonly closed = output<void>();

  readonly subtitle = computed(() => {
    const r = this.report();
    return r ? `${r.content_id ?? 'material'} · v${r.version}` : '';
  });

  readonly nonPrintablePercent = computed(() =>
    (((this.report()?.non_printable_ratio ?? 0) * 100)).toFixed(2),
  );
}
