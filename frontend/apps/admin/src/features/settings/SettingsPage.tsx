import { useEffect, useMemo, useState, type ReactNode } from 'react';
import { useCapabilities } from '@plugento/app-kit';
import { api } from '@plugento/core';
import {
  Select,
  App as AntApp,
  Button,
  DeploymentUnitOutlined,
  Empty,
  FileTextOutlined,
  KeyOutlined,
  LockOutlined,
  Flex,
  Input,
  InputNumber,
  SearchOutlined,
  SettingOutlined,
  Space,
  Spin,
  Switch,
  Tag,
  ThunderboltOutlined,
} from '@plugento/ui';
import { errorText } from '../../shared/format';
import { useAdminRefreshToken } from '../../shared/hooks';
import { ListPanel } from '../../shared/ui';
import { settingsApi } from './api';
import {
  draftFromSettings,
  formatSettingDefault,
  isGroupDirty,
  isItemDirty,
  type SettingGroupView,
  type SettingItemView,
  type SettingsView,
} from './types';
import './settings.css';

type SavingState = 'save' | `group:${string}` | `item:${string}` | null;

const GROUP_ICONS: Record<string, ReactNode> = {
  features: <DeploymentUnitOutlined />,
  knowledge: <FileTextOutlined />,
  triggers: <ThunderboltOutlined />,
  disclosure: <SettingOutlined />,
  guardrails: <LockOutlined />,
  agenticSecurity: <LockOutlined />,
  agentIdentity: <KeyOutlined />,
  capacity: <DeploymentUnitOutlined />,
};

function groupIcon(key: string) {
  return GROUP_ICONS[key] ?? <SettingOutlined />;
}

export default function SettingsPage() {
  const { message } = AntApp.useApp();
  const { refresh: refreshCapabilities } = useCapabilities();
  const refreshToken = useAdminRefreshToken();
  const [settingsView, setSettingsView] = useState<SettingsView | null>(null);
  const [llmProfiles, setLlmProfiles] = useState<Array<{ id: number; name: string; model: string }>>([]);
  const [draft, setDraft] = useState<Record<string, boolean | number>>({});
  const [activeGroupKey, setActiveGroupKey] = useState<string>('');
  const [query, setQuery] = useState('');
  const [saving, setSaving] = useState<SavingState>(null);

  useEffect(() => {
    let active = true;
    api
      .get<{ items: Array<{ id: number; name: string; model: string }> }>('/api/v1/llm-profiles?page=1&size=100')
      .then((page) => {
        if (active) setLlmProfiles(Array.isArray(page?.items) ? page.items : []);
      })
      .catch(() => {
        if (active) setLlmProfiles([]);
      });
    settingsApi
      .get()
      .then((view) => {
        if (!active) return;
        setSettingsView(view);
        setDraft(draftFromSettings(view));
        setActiveGroupKey((current) =>
          view.groups.some((group) => group.key === current) ? current : (view.groups[0]?.key ?? ''),
        );
      })
      .catch((e) => {
        if (active) message.error(errorText(e, '加载系统设置失败'));
      });
    return () => {
      active = false;
    };
  }, [refreshToken, message]);

  const allEntries = useMemo(
    () => (settingsView ? settingsView.groups.flatMap((group) => group.items.map((item) => ({ group, item }))) : []),
    [settingsView],
  );
  const dirtyItems = allEntries.filter(({ item }) => isItemDirty(item, draft));
  const dirtyCount = dirtyItems.length;
  const overriddenCount = allEntries.filter(({ item }) => item.overridden).length;
  const busy = saving !== null;

  const keyword = query.trim().toLowerCase();
  const searching = keyword.length > 0;
  const searchGroups = searching
    ? (settingsView?.groups ?? [])
        .map((group) => ({
          group,
          items: group.items.filter((item) =>
            [item.label, item.key, item.description, group.title].some((text) => text.toLowerCase().includes(keyword)),
          ),
        }))
        .filter((entry) => entry.items.length > 0)
    : [];
  const searchCount = searchGroups.reduce((sum, entry) => sum + entry.items.length, 0);
  const activeGroup =
    settingsView?.groups.find((group) => group.key === activeGroupKey) ?? settingsView?.groups[0] ?? null;

  function setItemDraft(key: string, value: boolean | number) {
    setDraft((prev) => ({ ...prev, [key]: value }));
  }

  /** 应用服务端返回的最新设置视图，同时保留未参与本次重置的其他草稿改动。 */
  function applyServerView(view: SettingsView, keepDraftFor?: (key: string) => boolean) {
    setSettingsView(view);
    setDraft((prev) => {
      const next = draftFromSettings(view);
      if (keepDraftFor) {
        for (const key of Object.keys(next)) {
          if (keepDraftFor(key) && key in prev) {
            next[key] = prev[key];
          }
        }
      }
      return next;
    });
  }

  async function saveAll() {
    if (!settingsView || dirtyCount === 0) return;
    const values: Record<string, boolean | number> = {};
    dirtyItems.forEach(({ item }) => {
      values[item.key] = draft[item.key] ?? item.value;
    });
    setSaving('save');
    try {
      const view = await settingsApi.update(values);
      setSettingsView(view);
      setDraft(draftFromSettings(view));
      message.success(`已保存 ${dirtyCount} 项设置`);
      await refreshCapabilities();
    } catch (e) {
      message.error(errorText(e, '保存系统设置失败'));
    } finally {
      setSaving(null);
    }
  }

  function discardAll() {
    if (!settingsView) return;
    setDraft(draftFromSettings(settingsView));
  }

  async function resetGroup(group: SettingGroupView) {
    const keys = group.items.filter((item) => item.overridden).map((item) => item.key);
    if (keys.length === 0) return;
    setSaving(`group:${group.key}`);
    try {
      const view = await settingsApi.reset(keys);
      const resetKeys = new Set(keys);
      applyServerView(view, (key) => !resetKeys.has(key));
      message.success(`「${group.title}」已恢复默认`);
      await refreshCapabilities();
    } catch (e) {
      message.error(errorText(e, '恢复默认失败'));
    } finally {
      setSaving(null);
    }
  }

  async function resetItem(item: SettingItemView) {
    if (!item.overridden) return;
    setSaving(`item:${item.key}`);
    try {
      const view = await settingsApi.reset([item.key]);
      applyServerView(view, (key) => key !== item.key);
      message.success(`「${item.label}」已恢复默认`);
      await refreshCapabilities();
    } catch (e) {
      message.error(errorText(e, '恢复默认失败'));
    } finally {
      setSaving(null);
    }
  }

  function renderControl(item: SettingItemView) {
    if (item.key === 'knowledge.judgeProfileId') {
      return (
        <Select
          style={{ width: 240 }}
          disabled={busy}
          aria-label={item.label}
          value={typeof draft[item.key] === 'number' ? (draft[item.key] as number) : Number(draft[item.key])}
          onChange={(value) => setItemDraft(item.key, Number(value))}
          options={[
            { value: 0, label: '默认模型' },
            ...llmProfiles.map((profile) => ({ value: profile.id, label: `${profile.name} · ${profile.model}` })),
          ]}
        />
      );
    }
    if (item.type === 'bool') {
      return (
        <Switch
          checked={Boolean(draft[item.key])}
          disabled={busy}
          aria-label={item.label}
          onChange={(checked) => setItemDraft(item.key, checked)}
        />
      );
    }
    return (
      <InputNumber
        min={item.min ?? undefined}
        max={item.max ?? undefined}
        value={typeof draft[item.key] === 'number' ? (draft[item.key] as number) : Number(draft[item.key])}
        disabled={busy}
        aria-label={item.label}
        onChange={(value) => {
          if (typeof value === 'number') setItemDraft(item.key, value);
        }}
        style={{ width: '100%' }}
      />
    );
  }

  function renderRowActions(item: SettingItemView) {
    const dirty = isItemDirty(item, draft);
    if (!dirty && !item.overridden) return null;
    return (
      <div className="plugento-setting-row-actions">
        {dirty && (
          <button
            type="button"
            className="plugento-setting-link"
            disabled={busy}
            onClick={() => setItemDraft(item.key, item.value)}
          >
            撤销修改
          </button>
        )}
        {item.overridden && (
          <button type="button" className="plugento-setting-link" disabled={busy} onClick={() => void resetItem(item)}>
            {saving === `item:${item.key}` ? '恢复中…' : '恢复默认'}
          </button>
        )}
      </div>
    );
  }

  function renderRow(item: SettingItemView) {
    const dirty = isItemDirty(item, draft);
    return (
      <div key={item.key} className={`plugento-setting-row${dirty ? ' is-dirty' : ''}`}>
        <div className="plugento-setting-main">
          <div className="plugento-setting-titleline">
            <span className="plugento-setting-label">{item.label}</span>
            {item.overridden && <Tag color="blue">管理端覆盖</Tag>}
            {dirty && <span className="plugento-setting-unsaved">未保存</span>}
          </div>
          <div className="plugento-setting-desc">{item.description}</div>
          <div className="plugento-setting-meta">
            <code>{item.key}</code>
            <span>默认 {formatSettingDefault(item.defaultValue)}</span>
          </div>
        </div>
        <div className="plugento-setting-side">
          {renderControl(item)}
          {renderRowActions(item)}
        </div>
      </div>
    );
  }

  function renderFeatureTile(item: SettingItemView) {
    const dirty = isItemDirty(item, draft);
    return (
      <div key={item.key} className={`plugento-feature-tile${dirty ? ' is-dirty' : ''}`}>
        <div className="plugento-feature-tile-head">
          <div className="plugento-feature-tile-titleline">
            <span className="plugento-feature-tile-title">{item.label}</span>
            {item.overridden && <Tag color="blue">管理端覆盖</Tag>}
            {dirty && <span className="plugento-setting-unsaved">未保存</span>}
          </div>
          {renderControl(item)}
        </div>
        <div className="plugento-feature-tile-desc">{item.description}</div>
        <div className="plugento-feature-tile-foot">
          <div className="plugento-setting-meta">
            <code>{item.key}</code>
            <span>默认 {formatSettingDefault(item.defaultValue)}</span>
          </div>
          {renderRowActions(item)}
        </div>
      </div>
    );
  }

  if (!settingsView) {
    return (
      <ListPanel title="平台设置" hint="加载中…">
        <Flex align="center" justify="center" style={{ padding: 'var(--pl-space-32)' }}>
          <Spin />
        </Flex>
      </ListPanel>
    );
  }

  return (
    <div className="plugento-settings-layout">
      <aside className="plugento-settings-nav">
        <Input
          allowClear
          value={query}
          prefix={<SearchOutlined />}
          placeholder="搜索设置项"
          aria-label="搜索设置项"
          onChange={(event) => setQuery(event.target.value)}
        />
        <div className="plugento-settings-nav-list">
          {settingsView.groups.map((group) => {
            const hasOverride = group.items.some((item) => item.overridden);
            const active = !searching && activeGroup?.key === group.key;
            return (
              <button
                key={group.key}
                type="button"
                className={`plugento-settings-nav-item${active ? ' is-active' : ''}`}
                aria-current={active ? 'page' : undefined}
                onClick={() => {
                  setQuery('');
                  setActiveGroupKey(group.key);
                }}
              >
                <span className="plugento-settings-nav-label">
                  {groupIcon(group.key)}
                  <span>{group.title}</span>
                </span>
                <span className="plugento-settings-nav-meta">
                  {hasOverride && <span className="plugento-settings-nav-dot" aria-label="有管理端覆盖" />}
                  {group.items.length}
                </span>
              </button>
            );
          })}
        </div>
        <div className="plugento-settings-nav-foot">
          <span>已覆盖</span>
          <span>{overriddenCount} 项</span>
        </div>
      </aside>

      <div className="plugento-settings-main-panel">
        {searching ? (
          <ListPanel
            title="搜索结果"
            hint={
              searchCount > 0 ? `找到 ${searchCount} 项匹配“${query.trim()}”的设置` : `没有匹配“${query.trim()}”的设置`
            }
          >
            {searchCount === 0 ? (
              <Flex align="center" justify="center" style={{ padding: 'var(--pl-space-40) var(--pl-space-20)' }}>
                <Empty
                  image={Empty.PRESENTED_IMAGE_SIMPLE}
                  description="换个关键词试试，支持搜索名称、说明或配置 key"
                />
              </Flex>
            ) : (
              <div className="plugento-settings-body">
                {searchGroups.map(({ group, items }) => (
                  <div key={group.key} className="plugento-settings-search-group">
                    <div className="plugento-settings-search-title">{group.title}</div>
                    {items.map(renderRow)}
                  </div>
                ))}
              </div>
            )}
          </ListPanel>
        ) : (
          activeGroup && (
            <ListPanel
              title={activeGroup.title}
              hint={activeGroup.description}
              extra={
                <Button
                  loading={saving === `group:${activeGroup.key}`}
                  disabled={busy || !activeGroup.items.some((item) => item.overridden)}
                  onClick={() => void resetGroup(activeGroup)}
                >
                  本组恢复默认
                </Button>
              }
            >
              {activeGroup.key === 'features' ? (
                <div className="plugento-feature-grid">{activeGroup.items.map(renderFeatureTile)}</div>
              ) : (
                <div className="plugento-settings-body">{activeGroup.items.map(renderRow)}</div>
              )}
            </ListPanel>
          )
        )}
      </div>

      {dirtyCount > 0 && (
        <div className="plugento-settings-savebar" role="status" aria-live="polite">
          <div className="plugento-settings-savebar-info">
            <span className="plugento-settings-savebar-dot" />
            <span>
              <strong>{dirtyCount}</strong> 项未保存修改
            </span>
            <span className="plugento-settings-savebar-hint">（跨分组统一保存）</span>
          </div>
          <Space size={8}>
            <Button disabled={saving === 'save'} onClick={discardAll}>
              放弃
            </Button>
            <Button
              type="primary"
              loading={saving === 'save'}
              disabled={busy && saving !== 'save'}
              onClick={() => void saveAll()}
            >
              保存更改
            </Button>
          </Space>
        </div>
      )}
    </div>
  );
}
