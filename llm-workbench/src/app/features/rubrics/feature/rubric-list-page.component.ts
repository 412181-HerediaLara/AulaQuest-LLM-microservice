import { ChangeDetectionStrategy, Component, effect, inject, signal } from '@angular/core';
import { Router } from '@angular/router';
import { GenericBadge, GenericButton, GenericCard, GenericDisclosure, GenericEmptyState, GenericInput, GenericSelect, type GenericSelectOption } from '@2026-p4-fe/ui';

import { WorkbenchContextStore } from '../../../core/context/workbench-context.store';
import { RubricStore } from '../data-access/rubric.store';
import type { RubricSummary } from '../models/rubric.models';

@Component({
  selector: 'wb-rubric-list-page',
  standalone: true,
  imports: [GenericBadge, GenericButton, GenericCard, GenericDisclosure, GenericEmptyState, GenericInput, GenericSelect],
  templateUrl: './rubric-list-page.component.html',
  styleUrl: './rubric-list-page.component.css',
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class RubricListPageComponent {
  private readonly router = inject(Router);
  private readonly context = inject(WorkbenchContextStore);
  readonly store = inject(RubricStore);

  readonly rubrics = this.store.rubrics;
  readonly templates = this.store.templates;
  readonly loading = this.store.loading;

  readonly showCreateForm = signal(false);
  readonly rubricName = signal('');
  readonly selectedTemplateId = signal<string>('10000000-0000-0000-0000-000000000002');
  readonly guideMessage = signal<string | null>(null);
  readonly templateOptions = signal<GenericSelectOption[]>([]);

  readonly rubricExample = `{
  "name": "Rúbrica de acompañamiento algorítmico",
  "weights": {
    "AUTONOMY": 25,
    "CLARITY": 20,
    "PROGRESSION": 25,
    "COMPLIANCE": 20,
    "EFFICIENCY": 10
  }
}`;

  readonly rubricPrompt = `Proponé una distribución de pesos para una rúbrica de evaluación de un tutor educativo.\n\nContexto del curso/desafío:\n[DESCRIBIR CURSO, NIVEL Y OBJETIVOS]\n\nLas únicas dimensiones disponibles son AUTONOMY, CLARITY, PROGRESSION, COMPLIANCE y EFFICIENCY. Asigná a cada una un peso entero entre 0 y 100 y asegurate de que la suma sea exactamente 100. Explicá brevemente la decisión de cada peso.\n\nAl final devolvé un objeto JSON válido con esta estructura (sin Markdown):\n${this.rubricExample}\n\nLa pantalla permite ajustar los pesos de estas dimensiones sobre una plantilla institucional; no inventes dimensiones ni criterios nuevos.`;

  async copyGuide(value: string): Promise<void> {
    try {
      await navigator.clipboard.writeText(value);
      this.guideMessage.set('Copiado. Pegalo en tu IA y luego aplicá la propuesta en el editor.');
    } catch {
      this.guideMessage.set('No se pudo copiar automáticamente; seleccioná el texto del ejemplo para copiarlo.');
    }
  }

  constructor() {
    effect(() => {
      this.context.mode();
      this.context.courseId();
      void this.store.loadRubrics();
      void this.store.loadTemplates();
    });
    effect(() => this.templateOptions.set(this.templates().map((template) => ({ value: template.id, label: template.name }))));
  }

  onSelectRubric(rubric: RubricSummary): void {
    void this.router.navigate(['/rubrics', rubric.id]);
  }

  onCreateDraft(): void {
    const name = this.rubricName().trim();
    const templateVersionId = this.selectedTemplateId();
    if (!name || !templateVersionId) return;

    void this.store.createDraft({
      name,
      templateVersionId
    }).then((created) => {
      this.rubricName.set('');
      this.showCreateForm.set(false);
      void this.router.navigate(['/rubrics', created.id]);
    });
  }
}
