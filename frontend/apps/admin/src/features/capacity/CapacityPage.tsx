import { useEffect, useState } from 'react';
import { App as AntApp, Button, Flex, ReloadOutlined, Tag, Typography } from '@plugento/ui';
import { errorText, formatTime } from '../../shared/format';
import { useAdminRefreshToken } from '../../shared/hooks';
import { ListPanel } from '../../shared/ui';
import { capacityApi } from './api';
import type { WorkspaceCapacityView } from './types';
import './capacity.css';

function percent(value: number, max: number) {
  if (max <= 0) return 0;
  return Math.min(100, Math.round((value * 100) / max));
}

export default function CapacityPage() {
  const { message } = AntApp.useApp();
  const refreshToken = useAdminRefreshToken();
  const [data, setData] = useState<WorkspaceCapacityView | null>(null);
  const [loading, setLoading] = useState(false);
  const [reloadKey, setReloadKey] = useState(0);

  async function load(silent = false) {
    if (!silent) setLoading(true);
    try {
      setData(await capacityApi.status());
    } catch (e) {
      if (!silent) message.error(errorText(e, '加载容量状态失败'));
    } finally {
      if (!silent) setLoading(false);
    }
  }

  useEffect(() => {
    void load();
    const timer = window.setInterval(() => {
      if (document.visibilityState === 'visible') void load(true);
    }, 10_000);
    return () => window.clearInterval(timer);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [refreshToken, reloadKey]);

  const enabled = data?.backpressureEnabled ?? false;
  const activeRatio = percent(data?.activeRuns ?? 0, data?.maxActiveRunsPerWorkspace ?? 0);
  const queuedRatio =
    data && data.maxQueuedRunsPerWorkspace > 0 ? percent(data.queuedRuns, data.maxQueuedRunsPerWorkspace) : 0;

  return (
    <Flex vertical gap="var(--pl-space-16)">
      <div className="plugento-cap-filters">
        <Tag color={enabled ? 'green' : 'default'}>{enabled ? '背压已开启' : '背压未开启（不限流）'}</Tag>
        {data?.saturated && <Tag color="red">活跃已饱和</Tag>}
        {data?.queueSaturated && <Tag color="orange">排队已饱和</Tag>}
        <Tag color={data?.clusterLockEnabled ? 'blue' : 'default'}>
          {data?.clusterLockEnabled ? '多实例分布式锁已启用' : '单实例模式（未配置 Redis）'}
        </Tag>
        <Button size="small" icon={<ReloadOutlined />} loading={loading} onClick={() => setReloadKey((k) => k + 1)}>
          刷新
        </Button>
        <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
          每 10 秒自动刷新 · 上限与开关在「系统设置 → 容量与背压」调整
        </Typography.Text>
      </div>

      <div className="plugento-cap-summary">
        <div className={`plugento-cap-card${data?.saturated ? ' is-saturated' : ''}`}>
          <span className="plugento-cap-label">活跃 Run（PENDING / RUNNING / WAITING_CONFIRMATION）</span>
          <span className="plugento-cap-value">
            {data?.activeRuns ?? 0}
            <span className="plugento-cap-hint"> / {enabled ? data?.maxActiveRunsPerWorkspace : '不限'}</span>
          </span>
          <div className="plugento-cap-bar">
            <div
              className={`plugento-cap-bar-fill${data?.saturated ? ' is-saturated' : ''}`}
              style={{ width: `${enabled ? activeRatio : 0}%` }}
            />
          </div>
          <span className="plugento-cap-hint">
            排队中 {data?.pendingRuns ?? 0} · 运行中 {data?.runningRuns ?? 0} · 待确认{' '}
            {data?.waitingConfirmationRuns ?? 0}
          </span>
        </div>

        <div className={`plugento-cap-card${data?.queueSaturated ? ' is-saturated' : ''}`}>
          <span className="plugento-cap-label">排队 Run（QUEUED，同会话串行等待）</span>
          <span className="plugento-cap-value">
            {data?.queuedRuns ?? 0}
            <span className="plugento-cap-hint">
              {' '}
              /{' '}
              {enabled
                ? data && data.maxQueuedRunsPerWorkspace > 0
                  ? data.maxQueuedRunsPerWorkspace
                  : '不限'
                : '不限'}
            </span>
          </span>
          <div className="plugento-cap-bar">
            <div
              className={`plugento-cap-bar-fill${data?.queueSaturated ? ' is-saturated' : ''}`}
              style={{ width: `${enabled ? queuedRatio : 0}%` }}
            />
          </div>
          <span className="plugento-cap-hint">达到上限后新消息入队返回 429，提示稍后重试</span>
        </div>

        <div className="plugento-cap-card">
          <span className="plugento-cap-label">本实例背压拒绝计数（启动以来）</span>
          <span className="plugento-cap-value">{data?.rejectedActive ?? 0}</span>
          <span className="plugento-cap-hint">
            并发超限拒绝 {data?.rejectedActive ?? 0} 次 · 排队超限拒绝 {data?.rejectedQueued ?? 0} 次
          </span>
          <span className="plugento-cap-hint">统计时间：{data?.generatedAt ? formatTime(data.generatedAt) : '—'}</span>
        </div>
      </div>

      <ListPanel title="说明" hint="容量与多实例收口（ADR-0098）">
        <Typography.Paragraph style={{ marginBottom: 8 }}>
          背压开关默认关闭；开启后按工作区统计 runs 表实时活跃/排队数量（多实例共享同一业务库计数）。超限统一返回 HTTP
          429 并附中文原因，已在运行的 Run 不受影响；同会话排队的 Run 在当前 Run 终态后继续执行。
        </Typography.Paragraph>
        <Typography.Paragraph style={{ marginBottom: 0 }}>
          定时任务与后台任务调度均使用数据库原子 claim 防重复，配置 <code>PLUGENTO_CLUSTER_REDIS_URL</code>{' '}
          后调度轮询额外加 Redis 命名锁，多实例仅一个实例执行每轮扫描；缺省单实例退化为空操作。
        </Typography.Paragraph>
      </ListPanel>
    </Flex>
  );
}
