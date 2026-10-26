import { TestBed } from '@angular/core/testing';
import { describe, expect, it } from 'vitest';
import { PIPELINE } from '../../scenarios/demo-content';
import { EvaluationPipelineComponent } from './evaluation-pipeline.component';

describe('EvaluationPipelineComponent', () => {
  it('lista los pasos y resalta el que decidió', () => {
    const fixture = TestBed.createComponent(EvaluationPipelineComponent);
    fixture.componentRef.setInput('steps', PIPELINE);
    fixture.componentRef.setInput('highlighted', 'modelo');
    fixture.detectChanges();
    const el = fixture.nativeElement as HTMLElement;

    expect(el.querySelectorAll('li').length).toBe(PIPELINE.length);
    expect(el.querySelector('#step-modelo')?.classList.contains('flash')).toBe(true);
    expect(el.querySelector('#step-modelo')?.getAttribute('aria-current')).toBe('step');
    expect(el.querySelector('#step-salida')?.classList.contains('flash')).toBe(false);
  });
});
