import { fireEvent, render } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import { A2uiRenderer, normalizeA2uiSpec } from './A2uiRenderer';

describe('A2uiRenderer', () => {
  it('渲染白名单组件并按 data 插值，按钮回传 action 与表单值', () => {
    const onAction = vi.fn();
    const spec = {
      version: 'a2ui/v1',
      title: '对账确认',
      data: { diff: 12.5, rows: [{ name: '甲', amount: 100 }] },
      components: [
        { id: 'root', type: 'Card', props: { title: '差异 {{diff}}' }, children: ['t1', 'inp', 'tbl', 'btn'] },
        { id: 't1', type: 'Text', props: { text: '合计差异 {{diff}} 元', variant: 'title' } },
        { id: 'inp', type: 'Input', props: { bind: 'note', label: '备注' } },
        {
          id: 'tbl',
          type: 'Table',
          props: {
            columns: [
              { key: 'name', title: '名称' },
              { key: 'amount', title: '金额' },
            ],
            rows: [{ name: '甲', amount: 100 }],
          },
        },
        { id: 'btn', type: 'Button', props: { text: '确认', action: 'confirm', payload: { ok: true } } },
      ],
    };
    const { container, getByText } = render(<A2uiRenderer spec={spec} onAction={onAction} />);
    expect(getByText('差异 12.5')).toBeTruthy();
    expect(getByText('合计差异 12.5 元')).toBeTruthy();
    expect(container.textContent).toContain('金额');
    fireEvent.change(container.querySelector('input')!, { target: { value: '已核对' } });
    fireEvent.click(container.querySelector('button.ant-btn-primary')!);
    expect(onAction).toHaveBeenCalledTimes(1);
    expect(onAction.mock.calls[0][0]).toMatchObject({
      action: 'confirm',
      payload: { ok: true },
      values: { note: '已核对' },
    });
  });

  it('忽略不在白名单的组件与重复 id，非法描述显示告警', () => {
    const { spec, errors } = normalizeA2uiSpec({
      components: [
        { id: 'root', type: 'Stack', children: ['html', 't1'] },
        { id: 'html', type: 'Html', props: { html: '<script>alert(1)</script>' } },
        { id: 't1', type: 'Text', props: { text: '<b>纯文本</b>' } },
        { id: 't1', type: 'Text', props: { text: '重复' } },
      ],
    });
    expect(spec?.components.map((component) => component.id)).toEqual(['root', 't1']);
    expect(errors.join('；')).toContain('Html');
    expect(errors.join('；')).toContain('重复');
    const { container, queryByText } = render(<A2uiRenderer spec={spec} />);
    expect(container.textContent).toContain('<b>纯文本</b>');
    expect(queryByText('重复')).toBeNull();
    expect(container.querySelector('script')).toBeNull();

    const invalid = render(<A2uiRenderer spec={{ components: [] }} />);
    expect(invalid.getByText('A2UI 声明式界面描述无效')).toBeTruthy();
  });

  it('拒绝非法版本以外的结构：非对象或空组件', () => {
    expect(normalizeA2uiSpec('oops').spec).toBeNull();
    expect(normalizeA2uiSpec({ components: 'x' }).spec).toBeNull();
  });
});
