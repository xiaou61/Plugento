import { useCallback, useEffect, useMemo, useState } from 'react';
import {
  App as AntApp,
  Alert,
  Button,
  Drawer,
  Flex,
  InputNumber,
  JsonView,
  Modal,
  Popconfirm,
  Select,
  Space,
  Spin,
  Table,
  Tag,
  Typography,
} from '@plugento/ui';
import type { TableProps } from '@plugento/ui';
import { errorText, formatTime } from '../../shared/format';
import { agentsApi } from './api';
import type {
  AgentReleaseView,
  AgentVersionDetail,
  AgentVersionDiff,
  AgentVersionView,
  EvalDatasetOption,
} from './types';

const FIELD_LABELS: Record<string, string> = {
  name: '名称',
  icon: '图标',
  avatarStyleJson: '头像样式',
  description: '简介',
  category: '分类',
  runtimeKind: '运行底座',
  systemPrompt: '系统提示词',
  promptTemplateId: '提示词模板',
  promptVersionNo: '模板版本',
  promptVariablesJson: '模板变量',
  modelProfileId: '模型配置',
  skillKeysJson: '技能组合',
  pluginKeysJson: '可用插件',
  knowledgeBaseKeysJson: '可用知识库',
  isDefault: '默认 Agent',
  enabled: '启用状态',
};

function shortValue(value: string | null) {
  if (value == null || value === '') return '（空）';
  return value.length > 120 ? `${value.slice(0, 120)}…` : value;
}

export function AgentVersionDrawer({
  agentId,
  agentName,
  open,
  onClose,
  onChanged,
}: {
  agentId: number | null;
  agentName: string;
  open: boolean;
  onClose: () => void;
  onChanged: () => void;
}) {
  const { message } = AntApp.useApp();
  const [loading, setLoading] = useState(false);
  const [busy, setBusy] = useState(false);
  const [versions, setVersions] = useState<AgentVersionView[]>([]);
  const [total, setTotal] = useState(0);
  const [page, setPage] = useState(1);
  const [size, setSize] = useState(10);
  const [release, setRelease] = useState<AgentReleaseView | null>(null);
  const [diffFrom, setDiffFrom] = useState<number | null>(null);
  const [diffTo, setDiffTo] = useState<number | null>(null);
  const [diff, setDiff] = useState<AgentVersionDiff | null>(null);
  const [detail, setDetail] = useState<AgentVersionDetail | null>(null);

  const [publishOpen, setPublishOpen] = useState(false);
  const [publishVersion, setPublishVersion] = useState<number | null>(null);
  const [gateDatasetId, setGateDatasetId] = useState<number | null>(null);
  const [minToolAccuracy, setMinToolAccuracy] = useState<number | null>(null);
  const [maxInvalidToolRate, setMaxInvalidToolRate] = useState<number | null>(null);
  const [maxAvgSteps, setMaxAvgSteps] = useState<number | null>(null);
  const [datasets, setDatasets] = useState<EvalDatasetOption[]>([]);

  const [canaryOpen, setCanaryOpen] = useState(false);
  const [canaryVersion, setCanaryVersion] = useState<number | null>(null);
  const [canaryPercent, setCanaryPercent] = useState(10);

  const load = useCallback(async () => {
    if (agentId == null) return;
    setLoading(true);
    try {
      const [versionPage, releaseView] = await Promise.all([
        agentsApi.listVersions(agentId, page, size),
        agentsApi.release(agentId),
      ]);
      setVersions(versionPage.items);
      setTotal(versionPage.total);
      setRelease(releaseView);
    } catch (err) {
      message.error(errorText(err, '加载版本失败'));
    } finally {
      setLoading(false);
    }
  }, [agentId, page, size, message]);

  useEffect(() => {
    if (open && agentId != null) {
      setDiff(null);
      setDetail(null);
      setDiffFrom(null);
      setDiffTo(null);
      void load();
      void agentsApi.evalDatasets().then(setDatasets);
    }
  }, [open, agentId, load]);

  useEffect(() => {
    if (!open || agentId == null) return;
    if (diffFrom == null || diffTo == null || diffFrom === diffTo) {
      setDiff(null);
      return;
    }
    agentsApi
      .diffVersions(agentId, diffFrom, diffTo)
      .then(setDiff)
      .catch(() => setDiff(null));
  }, [open, agentId, diffFrom, diffTo]);

  const agentDatasets = useMemo(
    () => datasets.filter((dataset) => dataset.agentProfileId === agentId),
    [datasets, agentId],
  );

  const versionOptions = useMemo(
    () => versions.map((item) => ({ value: item.versionNo, label: `v${item.versionNo}` })),
    [versions],
  );

  const refreshAll = async () => {
    await load();
    onChanged();
  };

  const openPublish = (versionNo: number) => {
    setPublishVersion(versionNo);
    setGateDatasetId(null);
    setMinToolAccuracy(null);
    setMaxInvalidToolRate(null);
    setMaxAvgSteps(null);
    setPublishOpen(true);
  };

  const confirmPublish = async () => {
    if (agentId == null || publishVersion == null) return;
    setBusy(true);
    try {
      await agentsApi.publish(agentId, {
        versionNo: publishVersion,
        gateDatasetId: gateDatasetId ?? undefined,
        minToolAccuracy: minToolAccuracy ?? undefined,
        maxInvalidToolRate: maxInvalidToolRate ?? undefined,
        maxAvgSteps: maxAvgSteps ?? undefined,
      });
      message.success(`已发布 v${publishVersion}`);
      setPublishOpen(false);
      await refreshAll();
    } catch (err) {
      message.error(errorText(err, '发布失败'));
    } finally {
      setBusy(false);
    }
  };

  const openCanary = (versionNo?: number) => {
    setCanaryVersion(versionNo ?? versions[0]?.versionNo ?? null);
    setCanaryPercent(release?.canaryPercent && release.canaryPercent > 0 ? release.canaryPercent : 10);
    setCanaryOpen(true);
  };

  const confirmCanary = async () => {
    if (agentId == null || canaryVersion == null) return;
    setBusy(true);
    try {
      await agentsApi.setCanary(agentId, { versionNo: canaryVersion, percent: canaryPercent });
      message.success(canaryPercent > 0 ? `已为 v${canaryVersion} 开启 ${canaryPercent}% 灰度` : '已关闭灰度');
      setCanaryOpen(false);
      await refreshAll();
    } catch (err) {
      message.error(errorText(err, '设置灰度失败'));
    } finally {
      setBusy(false);
    }
  };

  const closeCanary = async () => {
    if (agentId == null) return;
    setBusy(true);
    try {
      await agentsApi.setCanary(agentId, { percent: 0 });
      message.success('已关闭灰度');
      await refreshAll();
    } catch (err) {
      message.error(errorText(err, '关闭灰度失败'));
    } finally {
      setBusy(false);
    }
  };

  const rollback = async (versionNo: number) => {
    if (agentId == null) return;
    setBusy(true);
    try {
      await agentsApi.rollback(agentId, versionNo);
      message.success(`已回滚到 v${versionNo} 的配置，并生成新版本`);
      await refreshAll();
    } catch (err) {
      message.error(errorText(err, '回滚失败'));
    } finally {
      setBusy(false);
    }
  };

  const viewSnapshot = async (versionNo: number) => {
    if (agentId == null) return;
    try {
      setDetail(await agentsApi.getVersion(agentId, versionNo));
    } catch (err) {
      message.error(errorText(err, '读取版本快照失败'));
    }
  };

  const columns: TableProps<AgentVersionView>['columns'] = [
    {
      title: '版本',
      dataIndex: 'versionNo',
      width: 90,
      render: (value: number, record) => (
        <Space size={4} wrap>
          <Typography.Text strong>v{value}</Typography.Text>
          {record.published && <Tag color="green">已发布</Tag>}
          {record.canary && <Tag color="orange">灰度</Tag>}
        </Space>
      ),
    },
    {
      title: '变更说明',
      dataIndex: 'changeNote',
      render: (value?: string | null) => value || <span className="plugento-muted">—</span>,
    },
    {
      title: '创建时间',
      dataIndex: 'createdAt',
      width: 170,
      render: (value: string) => formatTime(value),
    },
    {
      title: '操作',
      width: 330,
      render: (_: unknown, record) => (
        <Space size={4} wrap>
          {!record.published && (
            <Button size="small" type="link" disabled={busy} onClick={() => openPublish(record.versionNo)}>
              发布
            </Button>
          )}
          <Button size="small" type="link" disabled={busy} onClick={() => openCanary(record.versionNo)}>
            灰度
          </Button>
          <Button size="small" type="link" onClick={() => void viewSnapshot(record.versionNo)}>
            快照
          </Button>
          <Popconfirm
            title={`确认回滚到 v${record.versionNo}？`}
            description="将用该版本快照覆盖当前配置，并生成一条新版本记录"
            onConfirm={() => void rollback(record.versionNo)}
          >
            <Button size="small" type="link" disabled={busy}>
              回滚
            </Button>
          </Popconfirm>
          {!record.published && (
            <Button
              size="small"
              type="link"
              disabled={versions.length < 2}
              onClick={() => {
                setDiffFrom(record.versionNo);
                setDiffTo(versions.find((item) => item.versionNo !== record.versionNo)?.versionNo ?? null);
              }}
            >
              对比最新
            </Button>
          )}
        </Space>
      ),
    },
  ];

  const latestVersion = versions.find((item) => item.versionNo === versions[0]?.versionNo)?.versionNo;
  const publishedVersion = versions.find((item) => item.published)?.versionNo;

  return (
    <Drawer
      title={`版本与发布 · ${agentName}`}
      width={900}
      open={open}
      onClose={onClose}
      destroyOnHidden
      extra={
        <Space>
          <Button size="small" onClick={() => diffFrom != null && setDiffFrom(null)} disabled={diffFrom == null}>
            清除对比
          </Button>
        </Space>
      }
    >
      <Spin spinning={loading}>
        <Flex vertical gap={16}>
          <Alert
            type="info"
            showIcon
            message={
              <Space wrap size={16}>
                <span>已发布：{release?.publishedVersionNo ? `v${release.publishedVersionNo}` : '—'}</span>
                <span>最新版本：{release?.latestVersionNo ? `v${release.latestVersionNo}` : '—'}</span>
                <span>
                  灰度：
                  {release?.canaryVersionNo && release.canaryPercent > 0
                    ? `v${release.canaryVersionNo} · ${release.canaryPercent}% 会话`
                    : '未开启'}
                </span>
                {release?.canaryVersionNo && release.canaryPercent > 0 && (
                  <Button size="small" type="link" disabled={busy} onClick={() => void closeCanary()}>
                    关闭灰度
                  </Button>
                )}
              </Space>
            }
          />

          <Flex justify="space-between" align="center" wrap gap={8}>
            <Typography.Text strong>版本历史</Typography.Text>
            <Space size={8}>
              <Select
                size="small"
                style={{ width: 110 }}
                placeholder="基准版本"
                value={diffFrom ?? undefined}
                options={versionOptions}
                onChange={(value) => setDiffFrom(value)}
              />
              <span className="plugento-muted">→</span>
              <Select
                size="small"
                style={{ width: 110 }}
                placeholder="目标版本"
                value={diffTo ?? undefined}
                options={versionOptions}
                onChange={(value) => setDiffTo(value)}
              />
            </Space>
          </Flex>

          <Table<AgentVersionView>
            size="small"
            rowKey="versionNo"
            loading={loading}
            dataSource={versions}
            columns={columns}
            pagination={{
              current: page,
              pageSize: size,
              total,
              showSizeChanger: true,
              onChange: (nextPage, nextSize) => {
                setPage(nextPage);
                setSize(nextSize);
              },
            }}
          />

          {diff && (
            <div className="plugento-agent-version-panel">
              <Typography.Text strong>
                版本对比 v{diff.fromVersionNo} → v{diff.toVersionNo}
              </Typography.Text>
              {diff.changes.length === 0 ? (
                <div className="plugento-muted" style={{ marginTop: 8 }}>
                  两个版本配置一致
                </div>
              ) : (
                <Table
                  style={{ marginTop: 8 }}
                  size="small"
                  rowKey="field"
                  pagination={false}
                  dataSource={diff.changes}
                  columns={[
                    {
                      title: '字段',
                      dataIndex: 'field',
                      width: 140,
                      render: (field: string) => FIELD_LABELS[field] ?? field,
                    },
                    {
                      title: `v${diff.fromVersionNo}`,
                      dataIndex: 'fromValue',
                      render: (value: string | null) => (
                        <Typography.Text type="danger" className="plugento-agent-version-diff-value">
                          {shortValue(value)}
                        </Typography.Text>
                      ),
                    },
                    {
                      title: `v${diff.toVersionNo}`,
                      dataIndex: 'toValue',
                      render: (value: string | null) => (
                        <Typography.Text type="success" className="plugento-agent-version-diff-value">
                          {shortValue(value)}
                        </Typography.Text>
                      ),
                    },
                  ]}
                />
              )}
            </div>
          )}

          {detail && (
            <div className="plugento-agent-version-panel">
              <Flex justify="space-between" align="center">
                <Typography.Text strong>
                  v{detail.versionNo} 快照 · {detail.changeNote || '无变更说明'} · {formatTime(detail.createdAt)}
                </Typography.Text>
                <Button size="small" type="link" onClick={() => setDetail(null)}>
                  收起
                </Button>
              </Flex>
              <JsonView value={detail.snapshotJson} />
            </div>
          )}
        </Flex>
      </Spin>

      <Modal
        title={`发布 v${publishVersion ?? ''}`}
        open={publishOpen}
        onCancel={() => setPublishOpen(false)}
        onOk={() => void confirmPublish()}
        confirmLoading={busy}
        okText="发布"
      >
        <Flex vertical gap={12}>
          <Typography.Text>
            将该版本设为线上版本。可选择绑定了当前 Agent 的评测集作为发布门禁：最近一次评测必须全部通过。
          </Typography.Text>
          <Select
            allowClear
            placeholder="不使用评测门禁（直接发布）"
            value={gateDatasetId ?? undefined}
            onChange={(value) => setGateDatasetId(value ?? null)}
            options={agentDatasets.map((dataset) => ({ value: dataset.id, label: dataset.name }))}
            notFoundContent="暂无绑定当前 Agent 的评测集"
          />
          <Flex gap={8} wrap>
            <Space>
              <span>最低工具准确率</span>
              <InputNumber
                min={0}
                max={1}
                step={0.05}
                value={minToolAccuracy ?? undefined}
                onChange={(value) => setMinToolAccuracy(value == null ? null : Number(value))}
                placeholder="0~1，可选"
              />
            </Space>
            <Space>
              <span>最大无效工具率</span>
              <InputNumber
                min={0}
                max={1}
                step={0.05}
                value={maxInvalidToolRate ?? undefined}
                onChange={(value) => setMaxInvalidToolRate(value == null ? null : Number(value))}
                placeholder="0~1，可选"
              />
            </Space>
            <Space>
              <span>最大平均步骤</span>
              <InputNumber
                min={0}
                value={maxAvgSteps ?? undefined}
                onChange={(value) => setMaxAvgSteps(value == null ? null : Number(value))}
                placeholder="可选"
              />
            </Space>
          </Flex>
          <Typography.Text type="secondary" style={{ fontSize: 12 }}>
            轨迹门禁阈值（可选，需同时选择评测集）：最近一次评测运行的工具选择准确率 / 无效工具错误率 /
            平均步骤需达标（ADR-0106）。
          </Typography.Text>
          <Typography.Text type="secondary" style={{ fontSize: 12 }}>
            最新版本 {publishedVersion ? `v${publishedVersion} 已发布` : '尚未发布'}，
            {latestVersion ? `v${latestVersion} 为最新` : ''}
          </Typography.Text>
        </Flex>
      </Modal>

      <Modal
        title="灰度发布"
        open={canaryOpen}
        onCancel={() => setCanaryOpen(false)}
        onOk={() => void confirmCanary()}
        confirmLoading={busy}
        okText="保存"
      >
        <Flex vertical gap={12}>
          <Space>
            <span>灰度版本</span>
            <Select
              style={{ width: 120 }}
              value={canaryVersion ?? undefined}
              options={versionOptions}
              onChange={(value) => setCanaryVersion(value)}
            />
          </Space>
          <Space>
            <span>灰度比例</span>
            <InputNumber
              min={0}
              max={100}
              precision={0}
              value={canaryPercent}
              onChange={(value) => setCanaryPercent(Number(value ?? 0))}
              addonAfter="%"
            />
          </Space>
          <Typography.Text type="secondary" style={{ fontSize: 12 }}>
            按会话 ID 稳定分桶，命中比例的会话使用该版本配置；设为 0% 即关闭灰度。
          </Typography.Text>
        </Flex>
      </Modal>
    </Drawer>
  );
}
