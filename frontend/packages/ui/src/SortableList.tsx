import type { CSSProperties, ReactNode } from 'react';
import { HolderOutlined } from '@ant-design/icons';
import {
  DndContext,
  KeyboardSensor,
  PointerSensor,
  closestCenter,
  useSensor,
  useSensors,
  type Active,
  type Announcements,
  type DragEndEvent,
} from '@dnd-kit/core';
import { restrictToVerticalAxis } from '@dnd-kit/modifiers';
import {
  SortableContext,
  arrayMove,
  sortableKeyboardCoordinates,
  useSortable,
  verticalListSortingStrategy,
} from '@dnd-kit/sortable';
import { CSS } from '@dnd-kit/utilities';

export type SortableListProps<T> = {
  items: T[];
  /** 每项的稳定唯一 ID（同时用于拖拽定位） */
  getId: (item: T) => string;
  /** 拖放完成后回调，参数为重排后的新数组 */
  onReorder: (next: T[]) => void;
  /** 渲染每一项内容；handle 是接好拖拽与键盘事件的拖动手柄节点，放到需要的位置 */
  renderItem: (item: T, index: number, handle: ReactNode) => ReactNode;
  /** 禁用拖拽 */
  disabled?: boolean;
  className?: string;
};

const itemLabel = (node: Active | { data: Active['data'] }) => {
  const index = node.data.current?.sortable?.index;
  return typeof index === 'number' ? `第 ${index + 1} 项` : '项目';
};

const announcements: Announcements = {
  onDragStart: ({ active }) => `已拿起${itemLabel(active)}，方向键移动，空格键放下，Esc 取消`,
  onDragOver: ({ active, over }) => (over ? `${itemLabel(active)}移到${itemLabel(over)}的位置` : undefined),
  onDragEnd: ({ active, over }) => (over ? `已放下${itemLabel(active)}` : undefined),
  onDragCancel: ({ active }) => `已取消拖动${itemLabel(active)}`,
};

function SortableItem<T>({
  id,
  item,
  index,
  renderItem,
  disabled,
}: {
  id: string;
  item: T;
  index: number;
  renderItem: SortableListProps<T>['renderItem'];
  disabled?: boolean;
}) {
  const { attributes, listeners, setNodeRef, setActivatorNodeRef, transform, transition, isDragging } = useSortable({
    id,
    disabled,
  });
  const style: CSSProperties = { transform: CSS.Transform.toString(transform), transition };
  const handle = (
    <button
      type="button"
      ref={setActivatorNodeRef}
      className="plugento-sortable-handle"
      aria-label="拖动排序"
      disabled={disabled}
      {...attributes}
      {...listeners}
    >
      <HolderOutlined aria-hidden />
    </button>
  );
  return (
    <div
      ref={setNodeRef}
      style={style}
      className={isDragging ? 'plugento-sortable-item plugento-sortable-item--dragging' : 'plugento-sortable-item'}
    >
      {renderItem(item, index, handle)}
    </div>
  );
}

/** 可拖拽排序的垂直列表（dnd-kit）：拖动手柄 + 键盘（空格拿起、方向键移动、空格放下、Esc 取消），仅垂直轴移动。 */
export function SortableList<T>({
  items,
  getId,
  onReorder,
  renderItem,
  disabled = false,
  className,
}: SortableListProps<T>) {
  const sensors = useSensors(
    useSensor(PointerSensor, { activationConstraint: { distance: 4 } }),
    useSensor(KeyboardSensor, { coordinateGetter: sortableKeyboardCoordinates }),
  );

  const handleDragEnd = (event: DragEndEvent) => {
    const { active, over } = event;
    if (!over || active.id === over.id) return;
    const from = items.findIndex((item) => getId(item) === active.id);
    const to = items.findIndex((item) => getId(item) === over.id);
    if (from < 0 || to < 0) return;
    onReorder(arrayMove(items, from, to));
  };

  return (
    <DndContext
      sensors={sensors}
      collisionDetection={closestCenter}
      modifiers={[restrictToVerticalAxis]}
      onDragEnd={handleDragEnd}
      accessibility={{
        announcements,
        screenReaderInstructions: { draggable: '按空格键拿起，方向键移动，空格键放下，Esc 取消。' },
      }}
    >
      <SortableContext items={items.map(getId)} strategy={verticalListSortingStrategy}>
        <div className={className ? `plugento-sortable-list ${className}` : 'plugento-sortable-list'}>
          {items.map((item, index) => (
            <SortableItem
              key={getId(item)}
              id={getId(item)}
              item={item}
              index={index}
              renderItem={renderItem}
              disabled={disabled}
            />
          ))}
        </div>
      </SortableContext>
    </DndContext>
  );
}
