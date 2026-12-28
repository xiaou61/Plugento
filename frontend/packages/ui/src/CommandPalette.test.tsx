import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { beforeAll, describe, expect, it, vi } from 'vitest';
import { CommandPalette, type CommandPaletteItem } from './CommandPalette';

beforeAll(() => {
  // jsdom 未实现 scrollIntoView，cmdk 选中项时会调用
  Element.prototype.scrollIntoView = () => undefined;
});

function makeItems(onSelect: (id: string) => void): CommandPaletteItem[] {
  return [
    {
      id: 'page:agents',
      label: 'Agent 市场',
      group: '页面',
      description: '管理 Agent 与模板',
      onSelect: () => onSelect('agents'),
    },
    { id: 'page:models', label: '模型配置', group: '页面', keywords: ['llm'], onSelect: () => onSelect('models') },
    { id: 'action:new', label: '新建会话', shortcut: '⌘N', onSelect: () => onSelect('new') },
  ];
}

describe('CommandPalette', () => {
  it('打开时展示分组与条目，点击条目后回调并关闭', () => {
    const onSelect = vi.fn();
    const onOpenChange = vi.fn();
    render(<CommandPalette open onOpenChange={onOpenChange} items={makeItems(onSelect)} />);

    expect(screen.getByText('页面')).toBeTruthy();
    expect(screen.getByText('Agent 市场')).toBeTruthy();
    expect(screen.getByText('模型配置')).toBeTruthy();
    expect(screen.getByText('新建会话')).toBeTruthy();
    expect(screen.getByText('⌘N')).toBeTruthy();

    fireEvent.click(screen.getByText('模型配置'));
    expect(onSelect).toHaveBeenCalledWith('models');
    expect(onOpenChange).toHaveBeenCalledWith(false);
  });

  it('按关键词过滤，无匹配时显示空态', async () => {
    render(<CommandPalette open onOpenChange={() => undefined} items={makeItems(() => undefined)} />);
    const input = screen.getByPlaceholderText('输入命令或搜索…');

    fireEvent.change(input, { target: { value: 'llm' } });
    await waitFor(() => expect(screen.queryByText('Agent 市场')).toBeNull());
    expect(screen.getByText('模型配置')).toBeTruthy();

    fireEvent.change(input, { target: { value: '不存在的命令' } });
    await waitFor(() => expect(screen.getByText('没有匹配的结果')).toBeTruthy());
    expect(screen.queryByText('模型配置')).toBeNull();
  });

  it('禁用的条目不可选中', () => {
    const onSelect = vi.fn();
    render(
      <CommandPalette
        open
        onOpenChange={() => undefined}
        items={[{ id: 'page:disabled', label: '不可用命令', disabled: true, onSelect }]}
      />,
    );
    const item = screen.getByText('不可用命令').closest('[cmdk-item]');
    expect(item?.getAttribute('aria-disabled')).toBe('true');
    fireEvent.click(screen.getByText('不可用命令'));
    expect(onSelect).not.toHaveBeenCalled();
  });
});
