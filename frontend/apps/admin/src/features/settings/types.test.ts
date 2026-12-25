import { describe, expect, it } from 'vitest';
import { formatSettingDefault, isGroupDirty, isItemDirty, type SettingGroupView } from './types';

const group: SettingGroupView = {
  key: 'disclosure',
  title: '渐进披露',
  description: '',
  items: [
    {
      key: 'tools.progressive',
      label: '工具渐进披露',
      description: '',
      type: 'bool',
      value: false,
      defaultValue: false,
      overridden: false,
      min: null,
      max: null,
    },
    {
      key: 'tools.catalogMaxTokens',
      label: '目录 token 上限',
      description: '',
      type: 'int',
      value: 1500,
      defaultValue: 1500,
      overridden: true,
      min: 200,
      max: 8000,
    },
  ],
};

describe('系统设置辅助函数', () => {
  it('默认值按布尔/数字格式化', () => {
    expect(formatSettingDefault(true)).toBe('开启');
    expect(formatSettingDefault(false)).toBe('关闭');
    expect(formatSettingDefault(1500)).toBe('1500');
  });

  it('仅当草稿与已保存值不同才视为有未保存修改', () => {
    expect(isGroupDirty(group, { 'tools.progressive': false, 'tools.catalogMaxTokens': 1500 })).toBe(false);
    expect(isGroupDirty(group, { 'tools.progressive': true, 'tools.catalogMaxTokens': 1500 })).toBe(true);
    expect(isGroupDirty(group, { 'tools.progressive': false, 'tools.catalogMaxTokens': 2000 })).toBe(true);
    expect(isItemDirty(group.items[0], { 'tools.progressive': true })).toBe(true);
    expect(isItemDirty(group.items[1], { 'tools.progressive': true })).toBe(false);
  });
});
