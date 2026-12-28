import type { ReactNode } from 'react';
import { Button, Descriptions, Drawer, Flex, Space, Tag, Typography } from '@plugento/ui';
import { formatTime, prettyJson } from './format';
import type { AuditLogView } from './types';
import './ui.css';

/** 列表页统一白底面板：标题/说明 + 右侧主操作 + 可选筛选行 + 表格。 */
export function ListPanel({
  title,
  hint,
  extra,
  filters,
  children,
}: {
  title: string;
  hint?: string;
  extra?: ReactNode;
  filters?: ReactNode;
  children: ReactNode;
}) {
  return (
    <section className="plugento-list-panel">
      <div className="plugento-list-panel-head">
        <div className="plugento-list-panel-heading">
          <span className="plugento-list-panel-title">{title}</span>
          {hint && <span className="plugento-list-panel-hint">{hint}</span>}
        </div>
        {extra && <div className="plugento-list-panel-actions">{extra}</div>}
      </div>
      {filters && <div className="plugento-list-filters">{filters}</div>}
      {children}
    </section>
  );
}

/** 表格批量操作条（Carbon DataTable 模式，ADR-0059）：选中行后出现在表格上方，未选中不渲染。 */
export function BulkActionBar({
  count,
  onClear,
  children,
}: {
  count: number;
  onClear: () => void;
  children: ReactNode;
}) {
  if (count <= 0) return null;
  return (
    <div className="plugento-bulk-bar" role="region" aria-label="批量操作">
      <span className="plugento-bulk-bar-count">已选 {count} 项</span>
      <div className="plugento-bulk-bar-actions">
        {children}
        <Button size="small" type="text" onClick={onClear}>
          取消选择
        </Button>
      </div>
    </div>
  );
}

/** 卡片区块标题行：标题 + 说明 + 右侧操作。 */
export function SectionHead({ title, hint, extra }: { title: ReactNode; hint?: ReactNode; extra?: ReactNode }) {
  return (
    <div className="plugento-section-head">
      <div className="plugento-section-heading">
        <span className="plugento-section-title">{title}</span>
        {hint && <span className="plugento-section-hint">{hint}</span>}
      </div>
      {extra && <div className="plugento-section-extra">{extra}</div>}
    </div>
  );
}

/** 操作审计详情抽屉（操作日志与运行详情页共用）。 */
export function AuditLogDetailDrawer({
  log,
  onClose,
  onViewRun,
}: {
  log: AuditLogView | null;
  onClose: () => void;
  onViewRun?: (runId: number) => void;
}) {
  return (
    <Drawer open={log != null} title={`操作详情：${log?.description ?? ''}`} width={720} onClose={onClose}>
      {log && (
        <Flex vertical gap="var(--pl-space-16)">
          <Descriptions column={2} size="small" bordered>
            <Descriptions.Item label="操作人">{log.actorDisplayName || log.actorUsername || '—'}</Descriptions.Item>
            <Descriptions.Item label="角色">{log.actorRole ?? '—'}</Descriptions.Item>
            <Descriptions.Item label="动作">
              <Space direction="vertical" size={2}>
                <Typography.Text>{log.description}</Typography.Text>
                <Tag style={{ width: 'fit-content' }}>{log.action}</Tag>
              </Space>
            </Descriptions.Item>
            <Descriptions.Item label="结果">
              <Tag color={log.success ? 'green' : 'red'}>
                {log.success ? '成功' : '失败'}
                {log.statusCode ? ` ${log.statusCode}` : ''}
              </Tag>
            </Descriptions.Item>
            <Descriptions.Item label="目标">
              {log.targetType ? `${log.targetType}${log.targetId ? ` #${log.targetId}` : ''}` : '—'}
            </Descriptions.Item>
            <Descriptions.Item label="请求">
              {log.httpMethod} {log.path}
            </Descriptions.Item>
            <Descriptions.Item label="IP">{log.ip ?? '—'}</Descriptions.Item>
            <Descriptions.Item label="时间">{formatTime(log.createdAt)}</Descriptions.Item>
            {log.errorMessage && (
              <Descriptions.Item label="错误" span={2}>
                <Typography.Text type="danger">{log.errorMessage}</Typography.Text>
              </Descriptions.Item>
            )}
            {log.userAgent && (
              <Descriptions.Item label="User-Agent" span={2}>
                <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
                  {log.userAgent}
                </Typography.Text>
              </Descriptions.Item>
            )}
          </Descriptions>
          <div>
            <Typography.Title level={5}>请求参数（已脱敏）</Typography.Title>
            {log.requestJson ? (
              <pre className="plugento-log-view">{prettyJson(log.requestJson)}</pre>
            ) : (
              <Typography.Text type="secondary">无请求参数</Typography.Text>
            )}
          </div>
          <div>
            <Typography.Title level={5}>变更前后差异</Typography.Title>
            {log.changesJson ? (
              <pre className="plugento-log-view">{prettyJson(log.changesJson)}</pre>
            ) : (
              <Typography.Text type="secondary">该操作未记录字段级变更</Typography.Text>
            )}
          </div>
          {onViewRun && log.targetType === 'run' && log.targetId && /^\d+$/.test(log.targetId) && (
            <Flex justify="flex-end">
              <Button type="primary" onClick={() => onViewRun(Number(log.targetId))}>
                查看运行追踪
              </Button>
            </Flex>
          )}
        </Flex>
      )}
    </Drawer>
  );
}
