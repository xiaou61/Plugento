import { useMemo, useRef, type ReactNode } from 'react';
import { Modal } from 'antd';
import { SearchOutlined } from '@ant-design/icons';
import { Command } from 'cmdk';

export type CommandPaletteItem = {
  /** 唯一标识；label、description 与 keywords 一起参与搜索匹配 */
  id: string;
  label: string;
  /** 分组标题；未设置的分到无标题分组 */
  group?: string;
  description?: string;
  /** 额外搜索关键词（label 与 description 已自动参与匹配） */
  keywords?: string[];
  icon?: ReactNode;
  /** 右侧快捷键提示，如 ⌘K */
  shortcut?: string;
  disabled?: boolean;
  onSelect: () => void;
};

export type CommandPaletteProps = {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  items: CommandPaletteItem[];
  placeholder?: string;
  emptyText?: string;
  /** 无障碍名称，默认「命令面板」 */
  label?: string;
};

/** 命令面板（cmdk + AntD Modal）：⌘K 搜索跳转/执行命令，白蓝企业风，键盘上下选择、回车执行、Esc 关闭。 */
export function CommandPalette({
  open,
  onOpenChange,
  items,
  placeholder = '输入命令或搜索…',
  emptyText = '没有匹配的结果',
  label = '命令面板',
}: CommandPaletteProps) {
  const inputRef = useRef<HTMLInputElement>(null);

  const groups = useMemo(() => {
    const map = new Map<string, CommandPaletteItem[]>();
    for (const item of items) {
      const key = item.group ?? '';
      const list = map.get(key);
      if (list) list.push(item);
      else map.set(key, [item]);
    }
    return Array.from(map.entries());
  }, [items]);

  const renderItem = (item: CommandPaletteItem) => (
    <Command.Item
      key={item.id}
      value={item.id}
      keywords={[item.label, item.description ?? '', ...(item.keywords ?? [])].filter(Boolean)}
      disabled={item.disabled}
      className="plugento-command-item"
      onSelect={() => {
        item.onSelect();
        onOpenChange(false);
      }}
    >
      {item.icon ? (
        <span className="plugento-command-item-icon" aria-hidden>
          {item.icon}
        </span>
      ) : null}
      <span className="plugento-command-item-main">
        <span className="plugento-command-item-label">{item.label}</span>
        {item.description ? <span className="plugento-command-item-desc">{item.description}</span> : null}
      </span>
      {item.shortcut ? <kbd className="plugento-command-kbd">{item.shortcut}</kbd> : null}
    </Command.Item>
  );

  return (
    <Modal
      open={open}
      onCancel={() => onOpenChange(false)}
      footer={null}
      closable={false}
      width={560}
      style={{ top: 88 }}
      destroyOnHidden
      className="plugento-command-modal"
      styles={{ container: { padding: 0, overflow: 'hidden' }, body: { padding: 0 } }}
      afterOpenChange={(visible) => {
        if (visible) inputRef.current?.focus();
      }}
    >
      <Command label={label} loop className="plugento-command">
        <div className="plugento-command-input-row">
          <SearchOutlined className="plugento-command-search-icon" aria-hidden />
          <Command.Input ref={inputRef} placeholder={placeholder} className="plugento-command-input" />
          <kbd className="plugento-command-kbd">Esc</kbd>
        </div>
        <Command.List className="plugento-command-list">
          <Command.Empty className="plugento-command-empty">{emptyText}</Command.Empty>
          {groups.map(([group, groupItems]) =>
            group ? (
              <Command.Group key={group} heading={group} className="plugento-command-group">
                {groupItems.map(renderItem)}
              </Command.Group>
            ) : (
              groupItems.map(renderItem)
            ),
          )}
        </Command.List>
      </Command>
    </Modal>
  );
}
