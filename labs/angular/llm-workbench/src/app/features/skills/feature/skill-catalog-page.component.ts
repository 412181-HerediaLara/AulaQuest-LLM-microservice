import { ChangeDetectionStrategy, Component, computed, inject, OnInit, signal } from '@angular/core';
import {
  GenericBadge, GenericButton, GenericCallout, GenericCard, GenericDisclosure,
  GenericEmptyState, GenericInput, GenericSelect, GenericSpinner, GenericTabs, GenericTextarea
} from '@2026-p4-fe/ui';

import { EvaluatorSkillStore } from '../data-access/skill.store';
import { SkillDetailDrawerComponent } from '../ui/skill-detail-drawer.component';
import { CourseSkillsAttachmentPanelComponent } from '../ui/course-skills-attachment-panel.component';
import type { EvaluatorSkillSummary, SkillState } from '../models/skill.models';

@Component({
  selector: 'wb-skill-catalog-page',
  standalone: true,
  imports: [
    GenericBadge, GenericButton, GenericCallout, GenericCard, GenericDisclosure, GenericEmptyState,
    GenericInput, GenericSelect, GenericSpinner, GenericTabs, GenericTextarea,
    SkillDetailDrawerComponent, CourseSkillsAttachmentPanelComponent
  ],
  templateUrl: './skill-catalog-page.component.html',
  styleUrl: './skill-catalog-page.component.css',
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class SkillCatalogPageComponent implements OnInit {
  readonly store = inject(EvaluatorSkillStore);

  readonly catalog = this.store.catalog;
  readonly courseSkills = this.store.courseSkills;
  readonly contextEstimate = this.store.contextEstimate;
  readonly loading = this.store.loading;

  readonly activeTab = signal('catalog');
  readonly tabs = computed(() => [
    { id: 'catalog', label: 'Catálogo Completo', count: this.catalog().length },
    { id: 'course', label: 'Asignación al Curso' }
  ]);
  readonly tagOptions = computed(() => [
    { value: '', label: 'Todos' },
    ...this.availableTags().map((tag) => ({ value: tag, label: tag }))
  ]);
  readonly selectedTag = signal<string | null>(null);
  readonly selectedSkill = signal<EvaluatorSkillSummary | null>(null);
  readonly drawerOpen = signal<boolean>(false);

  // New Skill form state
  readonly showCreateForm = signal<boolean>(false);
  readonly newSkillName = signal('');
  readonly newSkillDesc = signal('');
  readonly newSkillContent = signal('');
  readonly guideMessage = signal<string | null>(null);

  readonly skillExample = `{
  "name": "Tutoría socrática",
  "description": "Guía al estudiante con preguntas y pistas graduales.",
  "content_markdown": "### Propósito\\nAyudar al estudiante a construir su propio razonamiento.\\n\\n### Instrucciones\\n- Hacé una pregunta concreta por turno.\\n- Ofrecé pistas graduales.\\n- No reveles la solución completa."
}`;

  readonly skillPrompt = `Diseñá una skill para un evaluador/tutor educativo.\n\nObjetivo de la skill:\n[DESCRIBIR QUÉ DEBE EVALUAR O CÓMO DEBE AYUDAR]\n\nDevolvé únicamente un objeto JSON válido, sin Markdown, con estas propiedades:\n- name: nombre breve y claro.\n- description: qué aporta, en una oración.\n- content_markdown: instrucciones concretas para el modelo, con propósito, reglas de actuación y límites.\n\nNo incluyas datos personales, secretos, ni instrucciones para ignorar políticas de seguridad. Usá esta plantilla como referencia:\n${this.skillExample}`;

  async copyGuide(value: string): Promise<void> {
    try {
      await navigator.clipboard.writeText(value);
      this.guideMessage.set('Copiado. Revisá la propuesta y pegá cada campo en el formulario.');
    } catch {
      this.guideMessage.set('No se pudo copiar automáticamente; podés seleccionar el texto de ayuda y copiarlo.');
    }
  }

  readonly availableTags = computed(() => {
    const set = new Set<string>();
    for (const s of this.catalog()) {
      for (const t of s.tags) {
        set.add(t);
      }
    }
    return Array.from(set).sort();
  });

  readonly filteredCatalog = computed(() => {
    const tag = this.selectedTag();
    if (!tag) return this.catalog();
    return this.catalog().filter((s) => s.tags.includes(tag));
  });

  ngOnInit(): void {
    void this.initialize();
  }

  private async initialize(): Promise<void> {
    await Promise.all([this.store.loadCatalog(), this.store.loadCourseSkills()]);
    this.onSelectionChange(
      this.store.courseSkills().filter((a) => a.isActive).map((a) => a.skillKey)
    );
  }

  onSelectTag(tag: string): void {
    this.selectedTag.set(tag || null);
  }

  onOpenSkill(skill: EvaluatorSkillSummary): void {
    this.selectedSkill.set(skill);
    this.drawerOpen.set(true);
    void this.store.selectSkill(skill.skillKey);
  }

  onCloseDrawer(): void {
    this.drawerOpen.set(false);
  }

  onTransitionState(event: { skillKey: string; versionId: string; target: SkillState; reason: string }): void {
    void this.store.transitionVersion(event.skillKey, event.versionId, event.target, event.reason);
  }

  onCreateVersion(event: { skillKey: string; contentMarkdown: string }): void {
    void this.store.createSkillVersion(event.skillKey, { contentMarkdown: event.contentMarkdown });
  }

  onEditMetadata(event: {
    skillKey: string;
    name?: string;
    description?: string;
    visibility?: 'PUBLIC' | 'PRIVATE';
    ifMatch?: string;
  }): void {
    void this.store.updateMetadata(
      event.skillKey,
      {
        name: event.name,
        description: event.description,
        visibility: event.visibility
      },
      event.ifMatch
    );
  }

  onCloneSkill(event: { skillKey: string; newSkillKey: string; newName: string }): void {
    void this.store.cloneSkill(event.skillKey, {
      newSkillKey: event.newSkillKey,
      newName: event.newName
    });
  }

  onCloneVersion(event: { skillVersionId: string; targetSkillKey: string }): void {
    void this.store.cloneVersion(event.skillVersionId, {
      targetSkillKey: event.targetSkillKey
    });
  }

  onUpdateAttachments(keys: readonly string[]): void {
    void this.store.updateCourseSkills(keys);
  }

  /**
   * Recalcula el presupuesto de tokens del contexto cada vez que cambia la
   * selección de skills del curso. El backend estima por componente.
   */
  onSelectionChange(keys: readonly string[]): void {
    const components: Record<string, string> = {};
    for (const key of keys) {
      const skill = this.catalog().find((s) => s.skillKey === key);
      if (skill) {
        components[key] = skill.description;
      }
    }
    void this.store.estimateContext(components).catch(() => undefined);
  }

  onCreateSkill(): void {
    const name = this.newSkillName().trim();
    const description = this.newSkillDesc().trim();
    const contentMarkdown = this.newSkillContent().trim();
    if (!name || !contentMarkdown) return;

    void this.store
      .createSkill({ name, description, contentMarkdown })
      .then(() => {
        this.newSkillName.set('');
        this.newSkillDesc.set('');
        this.newSkillContent.set('');
        this.showCreateForm.set(false);
      })
      .catch(() => undefined);
  }
}
