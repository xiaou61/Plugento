import { useEffect, useState } from 'react';
import { useCapabilities } from '@plugento/app-kit';
import { App as AntApp, Button, Flex, InputNumber, Space, Spin, Switch, Tag, Typography } from '@plugento/ui';
import { errorText } from '../../shared/format';
import { useAdminRefreshToken } from '../../shared/hooks';
import { ListPanel } from '../../shared/ui';
import { settingsApi } from './api';
import {
  draftFromSettings,
  formatSettingDefault,
  isGroupDirty,
  type SettingGroupView,
  type SettingsView,
} from './types';

type SavingState = { groupKey: string; action: 'save' | 'reset' } | null;

export default function SettingsPage() {
  const { message } = AntApp.useApp();
  const { refresh: refreshCapabilities } = useCapabilities();
  const refreshToken = useAdminRefreshToken();
  const [settingsView, setSettingsView] = useState<SettingsView | null>(null);
  const [settingsDraft, setSettingsDraft] = useState<Record<string, boolean | number>>({});
  const [saving, setSaving] = useState<SavingState>(null);

  useEffect(() => {
    let active = true;
    settingsApi
      .get()
      .then((view) => {
        if (!active) return;
        setSettingsView(view);
        setSettingsDraft(draftFromSettings(view));
      })
      .catch((e) => {
        if (active) message.error(errorText(e, '加载系统设置失败'));
      });
    return () => {
      active = false;
    };
  }, [refreshToken, message]);

  async function saveSettingsGroup(group: SettingGroupView) {
    setSaving({ groupKey: group.key, action: 'save' });
    try {
      const values: Record<string, boolean | number> = {};
      group.items.forEach((item) => {
        values[item.key] = settingsDraft[item.key] ?? item.value;
      });
      const view = await settingsApi.update(values);
      setSettingsView(view);
      setSettingsDraft(draftFromSettings(view));
      message.success(`「${group.title}」已保存`);
      await refreshCapabilities();
    } catch (e) {
      message.error(errorText(e, '保存系统设置失败'));
    } finally {
      setSaving(null);
    }
  }

  async function resetSettingsGroup(group: SettingGroupView) {
    setSaving({ groupKey: group.key, action: 'reset' });
    try {
      const view = await settingsApi.reset(group.items.map((item) => item.key));
      setSettingsView(view);
      setSettingsDraft(draftFromSettings(view));
      message.success(`「${group.title}」已恢复默认`);
      await refreshCapabilities();
    } catch (e) {
      message.error(errorText(e, '恢复默认失败'));
    } finally {
      setSaving(null);
    }
  }

  return (
    <Flex vertical gap={16}>
      {!settingsView && (
        <ListPanel title="平台设置" hint="加载中…">
          <Flex align="center" justify="center" style={{ padding: 32 }}>
            <Spin />
          </Flex>
        </ListPanel>
      )}
      {settingsView?.groups.map((group) => {
        const busy = saving?.groupKey === group.key;
        const dirty = isGroupDirty(group, settingsDraft);
        const hasOverride = group.items.some((item) => item.overridden);
        return (
          <ListPanel
            key={group.key}
            title={group.title}
            hint={group.description}
            extra={
              <Space size={8}>
                {dirty && <Tag color="orange">有未保存修改</Tag>}
                <Button
                  loading={busy && saving?.action === 'reset'}
                  disabled={busy || !hasOverride}
                  onClick={() => void resetSettingsGroup(group)}
                >
                  恢复默认
                </Button>
                <Button
                  type="primary"
                  loading={busy && saving?.action === 'save'}
                  disabled={busy || !dirty}
                  onClick={() => void saveSettingsGroup(group)}
                >
                  保存本组
                </Button>
              </Space>
            }
          >
            <div className="plugento-settings-list">
              {group.items.map((item, index) => (
                <div
                  key={item.key}
                  className={`plugento-settings-row${index === group.items.length - 1 ? ' is-last' : ''}`}
                >
                  <div className="plugento-settings-main">
                    <div className="plugento-settings-titleline">
                      <span className="plugento-settings-label">{item.label}</span>
                      <Tag color={item.overridden ? 'blue' : 'default'}>
                        {item.overridden ? '管理端覆盖' : '默认值'}
                      </Tag>
                      {item.overridden && (
                        <span className="plugento-settings-default">
                          默认 {formatSettingDefault(item.defaultValue)}
                        </span>
                      )}
                      <Typography.Text code className="plugento-settings-key">
                        {item.key}
                      </Typography.Text>
                    </div>
                    <div className="plugento-settings-desc">{item.description}</div>
                  </div>
                  <div className="plugento-settings-control">
                    {item.type === 'bool' ? (
                      <Switch
                        checked={Boolean(settingsDraft[item.key])}
                        onChange={(checked) => setSettingsDraft((prev) => ({ ...prev, [item.key]: checked }))}
                      />
                    ) : (
                      <InputNumber
                        min={item.min ?? undefined}
                        max={item.max ?? undefined}
                        value={
                          typeof settingsDraft[item.key] === 'number'
                            ? (settingsDraft[item.key] as number)
                            : Number(settingsDraft[item.key])
                        }
                        onChange={(value) => {
                          if (typeof value === 'number') {
                            setSettingsDraft((prev) => ({ ...prev, [item.key]: value }));
                          }
                        }}
                        style={{ width: '100%' }}
                      />
                    )}
                  </div>
                </div>
              ))}
            </div>
          </ListPanel>
        );
      })}
    </Flex>
  );
}
