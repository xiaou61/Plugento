import { useCallback, useEffect, useMemo, useState } from 'react';
import { ApiError } from '@plugento/core';
import {
  Alert,
  App as AntApp,
  Button,
  Empty,
  Flex,
  Input,
  InputNumber,
  Modal,
  Pagination,
  Space,
  Spin,
  Table,
  Tag,
  Typography,
} from '@plugento/ui';
import type { TableProps } from '@plugento/ui';
import { approvalsApi } from './api';
import {
  approvalModeLabel,
  approvalTimeoutText,
  currentApprovalStep as currentStep,
  formatApprovalRecord as recordText,
  formatApprovalTime as formatTime,
} from './format';
import type { ApprovalRunView, ApprovalStepView } from './types';

const PAGE_SIZE = 10;

/** 成员端「我的待审批」页（ADR-0086）：分页展示待我审批的工作流运行，支持通过/拒绝与转交。 */
export function ApprovalsPage({ onBack }: { onBack: () => void }) {
  const { message } = AntApp.useApp();
  const [items, setItems] = useState<ApprovalRunView[]>([]);
  const [total, setTotal] = useState(0);
  const [page, setPage] = useState(1);
  const [loading, setLoading] = useState(true);
  const [disabled, setDisabled] = useState(false);
  const [error, setError] = useState('');
  const [reloadKey, setReloadKey] = useState(0);
  const [decision, setDecision] = useState<{
    run: ApprovalRunView;
    step: ApprovalStepView;
    approve: boolean;
  } | null>(null);
  const [comment, setComment] = useState('');
  const [transfer, setTransfer] = useState<{ run: ApprovalRunView; step: ApprovalStepView } | null>(null);
  const [toUserId, setToUserId] = useState<number | null>(null);
  const [transferComment, setTransferComment] = useState('');
  const [submitting, setSubmitting] = useState(false);

  const load = useCallback(async () => {
    setLoading(true);
    setError('');
    try {
      const result = await approvalsApi.pending(page, PAGE_SIZE);
      setItems(result.items ?? []);
      setTotal(result.total ?? 0);
      setDisabled(false);
    } catch (e) {
      if (e instanceof ApiError && e.status === 404) {
        setDisabled(true);
        setItems([]);
        setTotal(0);
      } else {
        setError(e instanceof Error ? e.message : '加载待审批列表失败');
      }
    } finally {
      setLoading(false);
    }
  }, [page]);

  useEffect(() => {
    void load();
  }, [load, reloadKey]);

  function openDecision(run: ApprovalRunView, step: ApprovalStepView, approve: boolean) {
    setComment('');
    setDecision({ run, step, approve });
  }

  function openTransfer(run: ApprovalRunView, step: ApprovalStepView) {
    setToUserId(null);
    setTransferComment('');
    setTransfer({ run, step });
  }

  async function submitDecision() {
    if (!decision) return;
    if (comment.length > 500) {
      message.warning('审批意见不能超过 500 字');
      return;
    }
    setSubmitting(true);
    try {
      await approvalsApi.decide(decision.run.id, decision.step.index, decision.approve, comment);
      message.success(decision.approve ? '已通过该审批' : '已拒绝该审批');
      setDecision(null);
      setReloadKey((key) => key + 1);
    } catch (e) {
      message.error(e instanceof Error ? e.message : '审批操作失败');
    } finally {
      setSubmitting(false);
    }
  }

  async function submitTransfer() {
    if (!transfer) return;
    if (!toUserId || toUserId <= 0) {
      message.warning('请填写目标用户 ID');
      return;
    }
    if (transferComment.length > 500) {
      message.warning('转交说明不能超过 500 字');
      return;
    }
    setSubmitting(true);
    try {
      await approvalsApi.transfer(transfer.run.id, transfer.step.index, Number(toUserId), transferComment);
      message.success('已转交该审批');
      setTransfer(null);
      setReloadKey((key) => key + 1);
    } catch (e) {
      message.error(e instanceof Error ? e.message : '转交失败');
    } finally {
      setSubmitting(false);
    }
  }

  const columns: TableProps<ApprovalRunView>['columns'] = useMemo(
    () => [
      {
        title: '工作流',
        key: 'workflow',
        width: 200,
        render: (_: unknown, run: ApprovalRunView) => (
          <Space direction="vertical" size={0}>
            <Typography.Text strong>{run.workflowName}</Typography.Text>
            <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
              运行 #{run.id} · 触发于 {formatTime(run.createdAt)}
            </Typography.Text>
            {run.input ? (
              <Typography.Paragraph style={{ margin: 0, fontSize: 'var(--pl-font-sm)' }} ellipsis={{ rows: 2 }}>
                {run.input}
              </Typography.Paragraph>
            ) : null}
          </Space>
        ),
      },
      {
        title: '审批步骤',
        key: 'step',
        width: 150,
        render: (_: unknown, run: ApprovalRunView) => {
          const step = currentStep(run);
          return step ? (
            <Space direction="vertical" size={0}>
              <Typography.Text>{step.name}</Typography.Text>
              <Tag>{step.status}</Tag>
            </Space>
          ) : (
            '—'
          );
        },
      },
      {
        title: '审批方式',
        key: 'mode',
        width: 100,
        render: (_: unknown, run: ApprovalRunView) => {
          const mode = currentStep(run)?.approval?.mode;
          return mode === 'ALL' ? (
            <Tag color="blue">{approvalModeLabel(mode)}</Tag>
          ) : (
            <Tag>{approvalModeLabel(mode)}</Tag>
          );
        },
      },
      {
        title: '超时时间',
        key: 'timeout',
        width: 190,
        render: (_: unknown, run: ApprovalRunView) => {
          return <Typography.Text>{approvalTimeoutText(currentStep(run))}</Typography.Text>;
        },
      },
      {
        title: '当前审批记录',
        key: 'records',
        render: (_: unknown, run: ApprovalRunView) => {
          const approval = currentStep(run)?.approval;
          if (!approval) return '—';
          const details = approval.approverUserIds.map((id) => {
            const state = approval.approvedUserIds.includes(id)
              ? '已通过'
              : approval.pendingApproverUserIds.includes(id)
                ? '待审批'
                : '—';
            return `#${id}（${state}）`;
          });
          return (
            <Space direction="vertical" size={2}>
              <Typography.Text style={{ fontSize: 'var(--pl-font-sm)' }}>
                审批人：{details.length > 0 ? details.join('、') : '任意管理员'}
              </Typography.Text>
              {approval.records.length > 0 ? (
                <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
                  {approval.records.map(recordText).join('；')}
                </Typography.Text>
              ) : (
                <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
                  暂无审批记录
                </Typography.Text>
              )}
            </Space>
          );
        },
      },
      {
        title: '操作',
        key: 'actions',
        width: 200,
        render: (_: unknown, run: ApprovalRunView) => {
          const step = currentStep(run);
          if (!step) return '—';
          return (
            <Space size={4} wrap>
              <Button size="small" type="primary" onClick={() => openDecision(run, step, true)}>
                通过
              </Button>
              <Button size="small" danger onClick={() => openDecision(run, step, false)}>
                拒绝
              </Button>
              <Button size="small" onClick={() => openTransfer(run, step)}>
                转交
              </Button>
            </Space>
          );
        },
      },
    ],
    [],
  );

  return (
    <div className="plugento-approvals-page">
      <Flex align="center" justify="space-between" style={{ marginBottom: 'var(--pl-space-12)' }}>
        <Space direction="vertical" size={2}>
          <Typography.Title level={4} style={{ margin: 0 }}>
            我的待审批
          </Typography.Title>
          <Typography.Text type="secondary">
            展示等待我处理的工作流审批步骤，可直接通过、拒绝或转交他人。
          </Typography.Text>
        </Space>
        <Space>
          <Button onClick={() => setReloadKey((key) => key + 1)}>刷新</Button>
          <Button onClick={onBack}>返回工作台</Button>
        </Space>
      </Flex>

      {disabled ? (
        <Alert
          type="info"
          showIcon
          message="工作流模块未启用"
          description="当前工作区未启用工作流编排（features.workflow），请联系管理员在系统设置中开启后再查看待审批。"
        />
      ) : error ? (
        <Alert type="error" showIcon message="加载待审批失败" description={error} />
      ) : (
        <>
          <Table<ApprovalRunView>
            rowKey="id"
            size="small"
            loading={loading}
            columns={columns}
            dataSource={items}
            pagination={false}
            locale={{
              emptyText: <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="暂无待审批事项" />,
            }}
            scroll={{ x: 1080 }}
          />
          <Flex align="center" justify="space-between" style={{ marginTop: 'var(--pl-space-12)' }}>
            <Typography.Text type="secondary">共 {total} 条待审批</Typography.Text>
            <Pagination
              current={page}
              pageSize={PAGE_SIZE}
              total={total}
              showSizeChanger={false}
              onChange={(next) => setPage(next)}
            />
          </Flex>
        </>
      )}

      <Modal
        open={decision != null}
        title={decision ? `${decision.approve ? '通过' : '拒绝'}审批：${decision.run.workflowName}` : ''}
        okText={decision?.approve ? '确认通过' : '确认拒绝'}
        cancelText="取消"
        confirmLoading={submitting}
        onOk={() => void submitDecision()}
        onCancel={() => setDecision(null)}
      >
        {decision ? (
          <Space direction="vertical" size="small" style={{ width: '100%' }}>
            <Typography.Text>
              运行 #{decision.run.id} · 步骤「{decision.step.name}」
            </Typography.Text>
            <Input.TextArea
              value={comment}
              onChange={(event) => setComment(event.target.value)}
              rows={4}
              maxLength={500}
              showCount
              placeholder="填写审批意见（可选，最多 500 字）"
            />
          </Space>
        ) : null}
      </Modal>

      <Modal
        open={transfer != null}
        title={transfer ? `转交审批：${transfer.run.workflowName}` : ''}
        okText="确认转交"
        cancelText="取消"
        confirmLoading={submitting}
        onOk={() => void submitTransfer()}
        onCancel={() => setTransfer(null)}
      >
        {transfer ? (
          <Space direction="vertical" size="small" style={{ width: '100%' }}>
            <Typography.Text>
              运行 #{transfer.run.id} · 步骤「{transfer.step.name}」
            </Typography.Text>
            <InputNumber
              style={{ width: '100%' }}
              min={1}
              precision={0}
              value={toUserId}
              onChange={(value) => setToUserId(typeof value === 'number' ? value : null)}
              placeholder="目标用户 ID"
            />
            <Input.TextArea
              value={transferComment}
              onChange={(event) => setTransferComment(event.target.value)}
              rows={3}
              maxLength={500}
              showCount
              placeholder="转交说明（可选，最多 500 字）"
            />
          </Space>
        ) : null}
      </Modal>

      {loading && items.length === 0 && !disabled && !error ? (
        <Flex align="center" justify="center" style={{ minHeight: 120 }}>
          <Spin />
        </Flex>
      ) : null}
    </div>
  );
}
