import { TestBed } from '@angular/core/testing';
import { describe, expect, it } from 'vitest';

import { ProfilePreviewComponent, goldenSetNotes, type ProfileCase } from './profile-preview.component';

const caso = (id: string, scores: Record<string, number>, key: string): ProfileCase => ({
  id,
  label: `Caso ${id}`,
  selected: true,
  scores,
  transcriptKey: key
});

const uniform = { AUTONOMY: 60, CLARITY: 60, PROGRESSION: 60, COMPLIANCE: 60, EFFICIENCY: 60 };
const mixed = { AUTONOMY: 90, CLARITY: 60, PROGRESSION: 90, COMPLIANCE: 60, EFFICIENCY: 25 };

describe('goldenSetNotes', () => {
  it('avisa de los casos con el mismo puntaje en todas las dimensiones', () => {
    const notes = goldenSetNotes([caso('1', uniform, 'a'), caso('2', mixed, 'b')]);

    expect(notes).toHaveLength(1);
    expect(notes[0]).toContain('1 de 2 casos tienen el mismo puntaje en todas las dimensiones');
  });

  it('avisa de las conversaciones repetidas', () => {
    const notes = goldenSetNotes([caso('1', mixed, 'a'), caso('2', mixed, 'a'), caso('3', mixed, 'b')]);

    expect(notes).toEqual(['Hay 1 conversación(es) repetida(s) en el Golden Set: un mismo desacuerdo cuenta varias veces.']);
  });

  it('no avisa nada con casos variados y distintos', () => {
    expect(goldenSetNotes([caso('1', mixed, 'a'), caso('2', { ...mixed, CLARITY: 90 }, 'b')])).toEqual([]);
  });

  it('tolera casos sin detalle cargado', () => {
    expect(goldenSetNotes([{ id: '1', label: 'Caso 1', selected: true }])).toEqual([]);
  });

  it('no considera uniforme un caso con una sola dimensión', () => {
    expect(goldenSetNotes([caso('1', { AUTONOMY: 90 }, 'a')])).toEqual([]);
  });
});

describe('ProfilePreviewComponent', () => {
  it('muestra una tabla de casos por dimensión, con los nombres en español y en orden canónico', () => {
    const fixture = TestBed.createComponent(ProfilePreviewComponent);
    fixture.componentRef.setInput('rubric', { id: 'r', name: 'Normal', version: 1, state: 'PUBLISHED' });
    fixture.componentRef.setInput('goldenSet', { id: 'g', name: 'Demo', version: 1, state: 'PUBLISHED' });
    fixture.componentRef.setInput('cases', [caso('1', mixed, 'a'), caso('2', uniform, 'a')]);
    fixture.detectChanges();
    const element = fixture.nativeElement as HTMLElement;

    const headers = Array.from(element.querySelectorAll('.wb-profile-preview__table thead th')).map((item) => item.textContent?.trim());
    expect(headers).toEqual(['Caso', 'Autonomía', 'Claridad', 'Progresión', 'Cumplimiento', 'Eficiencia']);
    const rows = Array.from(element.querySelectorAll('.wb-profile-preview__table tbody tr')).map((row) =>
      Array.from(row.children).map((cell) => cell.textContent?.trim())
    );
    expect(rows).toEqual([
      ['Caso 1', '90', '60', '90', '60', '25'],
      ['Caso 2', '60', '60', '60', '60', '60']
    ]);
    expect(element.querySelectorAll('.wb-profile-preview__note')).toHaveLength(2);
  });

  it('muestra un guion donde un caso no tiene puntaje de una dimensión', () => {
    const fixture = TestBed.createComponent(ProfilePreviewComponent);
    fixture.componentRef.setInput('rubric', { id: 'r', name: 'Normal', version: 1, state: 'PUBLISHED' });
    fixture.componentRef.setInput('goldenSet', { id: 'g', name: 'Demo', version: 1, state: 'PUBLISHED' });
    fixture.componentRef.setInput('cases', [caso('1', { AUTONOMY: 90, EXTRA: 10 }, 'a'), caso('2', { AUTONOMY: 60 }, 'b')]);
    fixture.detectChanges();
    const element = fixture.nativeElement as HTMLElement;

    const headers = Array.from(element.querySelectorAll('.wb-profile-preview__table thead th')).map((item) => item.textContent?.trim());
    expect(headers).toEqual(['Caso', 'Autonomía', 'EXTRA']);
    expect(element.querySelector('.wb-profile-preview__table tbody tr:last-child td:last-child')?.textContent?.trim()).toBe('—');
  });

  it('calcula si la rúbrica y el Golden Set se heredan o reemplazan', () => {
    const fixture = TestBed.createComponent(ProfilePreviewComponent);
    fixture.componentRef.setInput('rubric', { id: 'r', name: 'Normal', version: 1, state: 'PUBLISHED' });
    fixture.componentRef.setInput('goldenSet', { id: 'g', name: 'Demo', version: 1, state: 'PUBLISHED' });
    expect(fixture.componentInstance.rubricStatus()).toBeNull();
    expect(fixture.componentInstance.goldenSetStatus()).toBeNull();

    fixture.componentRef.setInput('inheritedRubricId', 'r');
    fixture.componentRef.setInput('inheritedGoldenSetId', 'g');
    fixture.detectChanges();
    expect(fixture.componentInstance.rubricStatus()).toBe('Heredada');
    expect(fixture.componentInstance.goldenSetStatus()).toBe('Heredado');

    fixture.componentRef.setInput('inheritedRubricId', 'otra');
    fixture.componentRef.setInput('inheritedGoldenSetId', 'otro');
    fixture.detectChanges();
    expect(fixture.componentInstance.rubricStatus()).toBe('Reemplazada');
    expect(fixture.componentInstance.goldenSetStatus()).toBe('Reemplazado');
    const badges = Array.from((fixture.nativeElement as HTMLElement).querySelectorAll('.wb-profile-preview__status'));
    expect(badges.map((badge) => badge.textContent?.trim())).toEqual(['Reemplazada', 'Reemplazado']);
  });

  it('ordena las skills por prioridad y manda al final las que no la declaran', () => {
    const fixture = TestBed.createComponent(ProfilePreviewComponent);
    fixture.componentRef.setInput('rubric', { id: 'r', name: 'Normal', version: 1, state: 'PUBLISHED' });
    fixture.componentRef.setInput('goldenSet', { id: 'g', name: 'Demo', version: 1, state: 'PUBLISHED' });
    fixture.componentRef.setInput('skills', [
      { id: 'sin-orden', name: 'Sin orden', version: 1, enabledByDefault: false, isActive: true },
      { id: 'segunda', name: 'Segunda', version: 1, enabledByDefault: false, isActive: true, order: 2 },
      { id: 'primera', name: 'Primera', version: 1, enabledByDefault: false, isActive: true, order: 1 }
    ]);
    fixture.detectChanges();

    expect(fixture.componentInstance.orderedSkills().map((skill) => skill.id)).toEqual(['primera', 'segunda', 'sin-orden']);
  });

  it('muestra el estado de perfil incompleto sin rúbrica o sin Golden Set', () => {
    const fixture = TestBed.createComponent(ProfilePreviewComponent);
    fixture.componentRef.setInput('rubric', { id: 'r', name: 'Normal', version: 1, state: 'PUBLISHED' });
    fixture.detectChanges();

    expect(fixture.componentInstance.hasProfile()).toBe(false);
    expect((fixture.nativeElement as HTMLElement).querySelector('generic-empty-state')?.textContent).toContain('Perfil incompleto');
  });

  it('sigue mostrando solo la etiqueta mientras no hay detalle', () => {
    const fixture = TestBed.createComponent(ProfilePreviewComponent);
    fixture.componentRef.setInput('rubric', { id: 'r', name: 'Normal', version: 1, state: 'PUBLISHED' });
    fixture.componentRef.setInput('goldenSet', { id: 'g', name: 'Demo', version: 1, state: 'PUBLISHED' });
    fixture.componentRef.setInput('cases', [{ id: '1', label: 'Caso 1', selected: true }]);
    fixture.detectChanges();
    const element = fixture.nativeElement as HTMLElement;

    expect(element.querySelector('.wb-profile-preview__table')).toBeNull();
    expect(element.querySelector('.wb-profile-preview__note')).toBeNull();
  });
});
