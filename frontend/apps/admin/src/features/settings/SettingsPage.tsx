import { useEffect, useState } from 'react';
import { useCapabilities } from '@plugento/app-kit';
import { App as AntApp, Button, Flex, InputNumber, Space, Spin, Switch, Tag, Typography } from '@plugento/ui';
import { errorText } from '../../shared/format';
import { useAdminRefreshToken } from '../../shared/hooks';
import { ListPanel } from '../../shared/ui';
import { settingsApi } from './api';
import { draftFromSettings, type SettingGroupView, type SettingsView } from './types';

export default function SettingsPage() {
  const { message } = AntApp.useApp();
  const { refresh: refreshCapabilities } = useCapabilities();
  const refreshToken = useAdminRefreshToken();
  const [settingsView, setSettingsView] = useState<SettingsView | null>(null);
  const [settingsDraft, setSettingsDraft] = useState<Record<string, boolean | number>>({});
  const [settingsSavingKey, setSettingsSavingKey] = useState<string | null>(null);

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
    setSettingsSavingKey(group.key);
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
      setSettingsSavingKey(null);
    }
  }

  async function resetSettingsGroup(group: SettingGroupView) {
    setSettingsSavingKey(group.key);
    try {
      const view = await settingsApi.reset(group.items.map((item) => item.key));
      setSettingsView(view);
      setSettingsDraft(draftFromSettings(view));
      message.success(`「${group.title}」已恢复默认`);
      await refreshCapabilities();
    } catch (e) {
      message.error(errorText(e, '恢复默认失败'));
    } finally {
      setSettingsSavingKey(null);
    }
  }

  return (
    <Flex vertical gap={16}>
      {!settingsView && (
        <ListPanel title="平台设置" hint="加载中…">
          <div style={{ padding: 24 }}>
            <Spin />
          </div>
        </ListPanel>
      )}
      {settingsView?.groups.map((group) => (
        <ListPanel
          key={group.key}
          title={group.title}
          hint={group.description}
          extra={
            <Space>
              <Button loading={settingsSavingKey === group.key} onClick={() => void resetSettingsGroup(group)}>
                恢复默认
              </Button>
              <Button
                type="primary"
                loading={settingsSavingKey === group.key}
                onClick={() => void saveSettingsGroup(group)}
              >
                保存本组
              </Button>
            </Space>
          }
        >
          <Flex vertical>
            {group.items.map((item) => (
              <div
                key={item.key}
                style={{
                  display: 'flex',
                  alignItems: 'center',
                  justifyContent: 'space-between',
                  gap: 24,
                  padding: '14px 0',
                  borderBottom: '1px solid #f0f0f0',
                }}
              >
                <div style={{ minWidth: 0 }}>
                  <Space size={8} wrap>
                    <Typography.Text strong>{item.label}</Typography.Text>
                    <Tag color={item.overridden ? 'blue' : 'default'}>{item.overridden ? '管理端覆盖' : '默认值'}</Tag>
                    <Typography.Text type="secondary" style={{ fontSize: 12 }}>
                      默认 {String(item.defaultValue)}
                    </Typography.Text>
                    <Typography.Text type="secondary" style={{ fontSize: 12 }} code>
                      {item.key}
                    </Typography.Text>
                  </Space>
                  <div>
                    <Typography.Text type="secondary" style={{ fontSize: 12 }}>
                      {item.description}
                    </Typography.Text>
                  </div>
                </div>
                <div style={{ flexShrink: 0 }}>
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
                      style={{ width: 140 }}
                    />
                  )}
                </div>
              </div>
            ))}
          </Flex>
        </ListPanel>
      ))}
    </Flex>
  );
}
