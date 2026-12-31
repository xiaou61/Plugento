import { useCallback, useEffect, useState } from 'react';
import {
  App as AntApp,
  Button,
  Flex,
  Input,
  InputNumber,
  Select,
  Space,
  Switch,
  Table,
  Tag,
  Typography,
} from '@plugento/ui';
import { errorText, formatTime } from '../../shared/format';
import { useAdminRefreshToken } from '../../shared/hooks';
import { ListPanel } from '../../shared/ui';
import { evalApi } from './api';
import type { EvalOnlineConfig, EvalOnlineSampleView } from './types';

function statusColor(status: string) {
  if (status === 'PASS') return 'green';
  if (status === 'FAIL') return 'red';
  if (status === 'ERROR') return 'orange';
  return 'default';
}

export function OnlineSamplingPanel({ onChanged }: { onChanged?: () => void }) {
  const { message } = AntApp.useApp();
  const refreshToken = useAdminRefreshToken();
  const [config, setConfig] = useState<EvalOnlineConfig | null>(null);
  const [samples, setSamples] = useState<EvalOnlineSampleView[]>([]);
  const [statusFilter, setStatusFilter] = useState<string>('');
  const [saving, setSaving] = useState(false);
  const [scanning, setScanning] = useState(false);
  const [reloadKey, setReloadKey] = useState(0);

  const reload = useCallback(() => setReloadKey((key) => key + 1), []);

  useEffect(() => {
    evalApi
      .getOnlineConfig()
      .then(setConfig)
      .catch(() => setConfig(null));
  }, [refreshToken]);

  useEffect(() => {
    evalApi
      .listOnlineSamples(statusFilter || undefined)
      .then((page) => setSamples(page.items ?? []))
      .catch(() => setSamples([]));
  }, [refreshToken, reloadKey, statusFilter]);

  useEffect(() => {
    const timer = window.setInterval(() => setReloadKey((key) => key + 1), 5000);
    return () => window.clearInterval(timer);
  }, []);

  async function saveConfig() {
    if (!config) return;
    setSaving(true);
    try {
      const saved = await evalApi.saveOnlineConfig({
        enabled: config.enabled,
        sampleRate: config.sampleRate,
        rubric: config.rubric,
      });
      setConfig(saved);
      message.success('在线抽样配置已保存');
    } catch (e) {
      message.error(errorText(e, '保存失败'));
    } finally {
      setSaving(false);
    }
  }

  async function scanNow() {
    setScanning(true);
    try {
      const result = await evalApi.scanOnline(60);
      message.success(`扫描完成：抽样 ${result.sampled}，判定 ${result.judged}，低分 ${result.flagged}`);
      reload();
      onChanged?.();
    } catch (e) {
      message.error(errorText(e, '扫描失败'));
    } finally {
      setScanning(false);
    }
  }

  return (
    <ListPanel
      title="在线抽样评测"
      hint="按比例从生产 Run 抽样，脱敏后用 LLM Judge 评分；低分自动进入坏例标注队列（ADR-0106）"
      extra={
        <Space>
          <Select
            style={{ width: 130 }}
            value={statusFilter}
            onChange={(value) => setStatusFilter(value ?? '')}
            options={[
              { value: '', label: '全部状态' },
              { value: 'PASS', label: 'PASS' },
              { value: 'FAIL', label: 'FAIL' },
              { value: 'ERROR', label: 'ERROR' },
              { value: 'PENDING', label: 'PENDING' },
            ]}
          />
          <Button onClick={() => void scanNow()} loading={scanning}>
            立即扫描（近 60 分钟）
          </Button>
        </Space>
      }
    >
      <Flex vertical gap="var(--pl-space-12)">
        {config && (
          <Flex gap="var(--pl-space-12)" align="flex-start" wrap>
            <Flex align="center" gap="var(--pl-space-8)">
              <span>启用抽样</span>
              <Switch checked={config.enabled} onChange={(checked) => setConfig({ ...config, enabled: checked })} />
            </Flex>
            <Flex align="center" gap="var(--pl-space-8)">
              <span>采样比例</span>
              <InputNumber
                min={0}
                max={100}
                precision={0}
                value={config.sampleRate}
                onChange={(value) => setConfig({ ...config, sampleRate: Number(value ?? 0) })}
                addonAfter="%"
              />
            </Flex>
            <Flex vertical gap={4} style={{ flex: 1, minWidth: 320 }}>
              <Typography.Text type="secondary">评分标准（Rubric）</Typography.Text>
              <Input.TextArea
                rows={2}
                value={config.rubric}
                onChange={(e) => setConfig({ ...config, rubric: e.target.value })}
              />
            </Flex>
            <Button type="primary" loading={saving} onClick={() => void saveConfig()}>
              保存配置
            </Button>
          </Flex>
        )}
        <Table<EvalOnlineSampleView>
          rowKey="id"
          size="small"
          dataSource={samples}
          pagination={false}
          columns={[
            { title: 'Run', dataIndex: 'runId', width: 80 },
            {
              title: '状态',
              dataIndex: 'status',
              width: 90,
              render: (_, r) => <Tag color={statusColor(r.status)}>{r.status}</Tag>,
            },
            { title: '裁判结论', dataIndex: 'reason', ellipsis: true, render: (_, r) => r.reason || '—' },
            { title: '输入（脱敏）', dataIndex: 'input', ellipsis: true, render: (_, r) => r.input || '—' },
            { title: '输出（脱敏）', dataIndex: 'output', ellipsis: true, render: (_, r) => r.output || '—' },
            {
              title: 'Tokens',
              width: 100,
              render: (_, r) => (r.promptTokens == null ? '—' : `${r.promptTokens} / ${r.completionTokens ?? 0}`),
            },
            {
              title: '标注',
              width: 80,
              render: (_, r) => (r.annotationId ? <Tag color="orange">#{r.annotationId}</Tag> : '—'),
            },
            { title: '抽样时间', width: 160, render: (_, r) => formatTime(r.sampledAt) },
          ]}
        />
      </Flex>
    </ListPanel>
  );
}
