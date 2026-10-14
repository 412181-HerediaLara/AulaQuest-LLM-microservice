import { TestBed } from '@angular/core/testing';
import { By } from '@angular/platform-browser';
import { afterEach, describe, expect, it, vi } from 'vitest';

import { BatchImportDialogComponent } from './batch-import-dialog.component';

function build(): { fixture: ReturnType<typeof TestBed.createComponent<BatchImportDialogComponent>>; component: BatchImportDialogComponent; element: HTMLElement } {
  TestBed.configureTestingModule({ imports: [BatchImportDialogComponent] });
  const fixture = TestBed.createComponent(BatchImportDialogComponent);
  fixture.componentRef.setInput('versionId', 'gs-1');
  fixture.detectChanges();
  return { fixture, component: fixture.componentInstance, element: fixture.nativeElement as HTMLElement };
}

describe('BatchImportDialogComponent', () => {
  afterEach(() => {
    TestBed.resetTestingModule();
    vi.unstubAllGlobals();
  });

  it('carga la plantilla en el área de contenido y limpia errores previos', () => {
    const { component } = build();
    component.parseError.set('error previo');
    component.useTemplate();

    expect(component.jsonContent()).toBe(component.exampleJson);
    expect(component.parseError()).toBeNull();
  });

  it('copia el prompt y la plantilla con confirmación; avisa si el clipboard falla', async () => {
    const writeText = vi.fn().mockResolvedValue(undefined);
    vi.stubGlobal('navigator', { clipboard: { writeText } });
    const { fixture, component, element } = build();

    await component.copy(component.generationPrompt);
    fixture.detectChanges();
    expect(writeText).toHaveBeenCalledWith(component.generationPrompt);
    expect(component.copyMessage()).toContain('Copiado');
    expect(element.querySelector('.copy-message')?.textContent).toContain('Copiado');

    writeText.mockRejectedValueOnce(new Error('denegado'));
    await component.copy(component.exampleJson);
    expect(component.copyMessage()).toContain('No se pudo copiar');
  });

  it('emite las filas de un arreglo JSON válido', () => {
    const { component } = build();
    const emit = vi.fn();
    component.importData.subscribe(emit);

    component.jsonContent.set(JSON.stringify([{ a: 1 }, { a: 2 }]));
    component.onProcess();

    expect(component.parseError()).toBeNull();
    expect(emit).toHaveBeenCalledWith({ format: 'JSON', rows: [{ a: 1 }, { a: 2 }] });
  });

  it('acepta un objeto con propiedad rows', () => {
    const { component } = build();
    const emit = vi.fn();
    component.importData.subscribe(emit);

    component.jsonContent.set(JSON.stringify({ rows: [{ a: 1 }] }));
    component.onProcess();

    expect(emit).toHaveBeenCalledWith({ format: 'JSON', rows: [{ a: 1 }] });
  });

  it('envuelve un objeto único sin rows en un arreglo', () => {
    const { component } = build();
    const emit = vi.fn();
    component.importData.subscribe(emit);

    component.jsonContent.set(JSON.stringify({ a: 1 }));
    component.onProcess();

    expect(emit).toHaveBeenCalledWith({ format: 'JSON', rows: [{ a: 1 }] });
  });

  it('rechaza un arreglo vacío con mensaje controlado', () => {
    const { fixture, component, element } = build();
    const emit = vi.fn();
    component.importData.subscribe(emit);

    component.jsonContent.set('[]');
    component.onProcess();
    fixture.detectChanges();

    expect(component.parseError()).toContain('arreglo de casos no vacío');
    expect(emit).not.toHaveBeenCalled();
    expect(element.querySelector('generic-callout[role="alert"]')).not.toBeNull();
  });

  it('rechaza rows que no es un arreglo', () => {
    const { component } = build();
    const emit = vi.fn();
    component.importData.subscribe(emit);

    component.jsonContent.set(JSON.stringify({ rows: 3 }));
    component.onProcess();

    expect(component.parseError()).toContain('arreglo de casos no vacío');
    expect(emit).not.toHaveBeenCalled();
  });

  it('reporta JSON inválido sin lanzar excepción', () => {
    const { component } = build();
    component.jsonContent.set('{ no es json');
    component.onProcess();

    expect(component.parseError()).toContain('JSON inválido');
  });

  it('emite cancelación desde el botón de cierre', () => {
    const { component, element } = build();
    const cancel = vi.fn();
    component.cancelRequested.subscribe(cancel);

    (element.querySelector('.dialog-actions generic-button') as HTMLElement).click();
    expect(cancel).toHaveBeenCalled();
  });
});

describe('BatchImportDialogComponent · eventos de plantilla', () => {
  afterEach(() => {
    TestBed.resetTestingModule();
    vi.unstubAllGlobals();
  });

  it('conecta copiar prompt, copiar plantilla y usar plantilla', async () => {
    const writeText = vi.fn().mockResolvedValue(undefined);
    vi.stubGlobal('navigator', { clipboard: { writeText } });
    const { fixture, component } = build();

    const buttons = fixture.debugElement.queryAll(By.css('.guide-actions generic-button'));
    (buttons[0]?.nativeElement as HTMLElement).click();
    await Promise.resolve();
    expect(writeText).toHaveBeenCalledWith(component.generationPrompt);

    (buttons[1]?.nativeElement as HTMLElement).click();
    await Promise.resolve();
    expect(writeText).toHaveBeenCalledWith(component.exampleJson);

    (buttons[2]?.nativeElement as HTMLElement).click();
    expect(component.jsonContent()).toBe(component.exampleJson);
  });

  it('deshabilita validar sin contenido y lo envía con contenido', () => {
    const { fixture, component } = build();
    const emit = vi.fn();
    component.importData.subscribe(emit);

    const validate = () => fixture.debugElement.queryAll(By.css('.dialog-actions generic-button'))[1];
    (validate()?.nativeElement as HTMLElement).click();
    expect(emit).not.toHaveBeenCalled();

    fixture.debugElement.query(By.css('generic-textarea')).triggerEventHandler('valueChange', '[{"a":1}]');
    expect(component.jsonContent()).toBe('[{"a":1}]');
    fixture.detectChanges();
    (validate()?.nativeElement as HTMLElement).click();
    expect(emit).toHaveBeenCalledWith({ format: 'JSON', rows: [{ a: 1 }] });
  });

  it('ejecuta el cierre del drawer', () => {
    const { fixture, component } = build();
    const cancel = vi.fn();
    component.cancelRequested.subscribe(cancel);
    fixture.debugElement.query(By.css('generic-drawer')).triggerEventHandler('closed', undefined);
    expect(cancel).toHaveBeenCalled();
  });
});
