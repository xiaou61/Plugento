import { render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { ExtensionRegistry, ExtensionSlot, registerExtension } from './index';

describe('前端扩展点 2.0 注册表', () => {
  it('按 order 排序渲染插槽并按 id 去重，注销后移除', () => {
    const registry = new ExtensionRegistry();
    const disposeA = registry.register({
      id: 'a',
      slot: 'composer.toolbar',
      order: 20,
      component: ({ label }) => <span>B-{String(label)}</span>,
    });
    registry.register({
      id: 'b',
      slot: 'composer.toolbar',
      order: 10,
      component: ({ label }) => <span>A-{String(label)}</span>,
    });
    registry.register({ id: 'a', slot: 'composer.toolbar', component: () => <span>重复</span> });
    expect(registry.list('composer.toolbar').map((item) => item.id)).toEqual(['b', 'a']);

    const dispose = registerExtension({
      id: 'global.probe',
      slot: 'file.previewer',
      component: () => <span>全局扩展</span>,
    });
    render(
      <>
        <ExtensionSlot slot="file.previewer" fileId={1} />
        <ExtensionSlot slot="settings.section" />
      </>,
    );
    expect(screen.getByText('全局扩展')).toBeTruthy();
    dispose();
    disposeA();
    expect(registry.list('composer.toolbar').map((item) => item.id)).toEqual(['b']);
  });
});
