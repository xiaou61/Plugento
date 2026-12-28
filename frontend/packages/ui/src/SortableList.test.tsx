import { act, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { useState } from 'react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { SortableList } from './SortableList';

type Row = { id: string; name: string };

const rows: Row[] = [
  { id: 'a', name: '步骤一' },
  { id: 'b', name: '步骤二' },
  { id: 'c', name: '步骤三' },
];

function Harness({ onReorder, disabled }: { onReorder: (next: Row[]) => void; disabled?: boolean }) {
  const [items, setItems] = useState(rows);
  return (
    <SortableList
      items={items}
      getId={(item) => item.id}
      disabled={disabled}
      onReorder={(next) => {
        setItems(next);
        onReorder(next);
      }}
      renderItem={(item, _index, handle) => (
        <div className="row">
          {handle}
          <span>{item.name}</span>
        </div>
      )}
    />
  );
}

/** jsdom 没有布局：按 DOM 顺序给每个条目一个 300×60 的矩形，让键盘拖拽的坐标计算有据可依 */
function mockItemRects() {
  const rect = (top: number): DOMRect =>
    ({
      top,
      bottom: top + 60,
      left: 0,
      right: 300,
      width: 300,
      height: 60,
      x: 0,
      y: top,
      toJSON: () => ({}),
    }) as DOMRect;
  vi.spyOn(Element.prototype, 'getBoundingClientRect').mockImplementation(function (this: Element) {
    const el = this as HTMLElement;
    if (el.classList?.contains('plugento-sortable-item') && el.parentElement) {
      return rect(Array.from(el.parentElement.children).indexOf(el) * 60);
    }
    return rect(0);
  });
}

afterEach(() => {
  vi.restoreAllMocks();
});

describe('SortableList', () => {
  it('每项渲染一个拖动手柄，禁用时手柄不可用', () => {
    const { rerender } = render(<Harness onReorder={() => undefined} />);
    const handles = screen.getAllByRole('button', { name: '拖动排序' }) as HTMLButtonElement[];
    expect(handles).toHaveLength(3);
    expect(handles[0].disabled).toBe(false);

    rerender(<Harness onReorder={() => undefined} disabled />);
    for (const handle of screen.getAllByRole('button', { name: '拖动排序' }) as HTMLButtonElement[]) {
      expect(handle.disabled).toBe(true);
    }
  });

  it('键盘拖拽：空格拿起、方向键下移、空格放下后回调重排结果', async () => {
    mockItemRects();
    const onReorder = vi.fn();
    render(<Harness onReorder={onReorder} />);
    const handle = screen.getAllByRole('button', { name: '拖动排序' })[0];
    handle.focus();
    fireEvent.keyDown(handle, { code: 'Space' });
    // KeyboardSensor 在 setTimeout 里才挂上 document 键盘监听，等一拍再发方向键
    await act(async () => {
      await new Promise((resolve) => setTimeout(resolve, 0));
    });
    fireEvent.keyDown(handle, { code: 'ArrowDown' });
    await act(async () => {
      await new Promise((resolve) => setTimeout(resolve, 0));
    });
    fireEvent.keyDown(handle, { code: 'Space' });

    await waitFor(() => expect(onReorder).toHaveBeenCalledTimes(1));
    expect(onReorder.mock.calls[0][0].map((row: Row) => row.id)).toEqual(['b', 'a', 'c']);
  });
});
