import { useEffect, useRef, useState } from 'react';
import { useNavigate, useSearchParams } from 'react-router-dom';
import {
  App as AntApp,
  Button,
  Flex,
  Form,
  Input,
  InputNumber,
  Modal,
  PagedTable,
  PlusOutlined,
  Popconfirm,
  ReloadOutlined,
  Select,
  Space,
  Switch,
  Table,
  Tag,
  Typography,
  type ProColumns,
  type TableProps,
} from '@plugento/ui';
import { errorText, formatNumber, formatTime } from '../../shared/format';
import { useAdminRefreshToken } from '../../shared/hooks';
import { ListPanel } from '../../shared/ui';
import { costApi } from './api';
import type {
  BudgetStatusView,
  CostBreakdownRow,
  CostBudgetForm,
  CostBudgetView,
  CostReportView,
  ModelCostStat,
  ModelPriceForm,
  ModelPriceView,
} from './types';
import './cost.css';

const DAYS_OPTIONS = [
  { value: 7, label: '最近 7 天' },
  { value: 30, label: '最近 30 天' },
  { value: 90, label: '最近 90 天' },
];

const SCOPE_LABEL: Record<string, string> = { WORKSPACE: '工作区', AGENT: 'Agent', USER: '用户' };
const PERIOD_LABEL: Record<string, string> = { DAILY: '每日', MONTHLY: '每月' };

function money(value: number | null | undefined, currency?: string | null): string {
  const amount = Number(value ?? 0).toFixed(4);
  return currency ? `${amount} ${currency}` : amount;
}

export default function CostPage() {
  const { message } = AntApp.useApp();
  const navigate = useNavigate();
  const [searchParams] = useSearchParams();
  const deepLinkHandled = useRef(false);
  const refreshToken = useAdminRefreshToken();
  const [days, setDays] = useState(30);
  const [reloadKey, setReloadKey] = useState(0);
  const [report, setReport] = useState<CostReportView | null>(null);
  const [statuses, setStatuses] = useState<BudgetStatusView[]>([]);
  const [prices, setPrices] = useState<ModelPriceView[]>([]);
  const [budgets, setBudgets] = useState<CostBudgetView[]>([]);
  const [loading, setLoading] = useState(false);

  const [priceOpen, setPriceOpen] = useState(false);
  const [editingPrice, setEditingPrice] = useState<ModelPriceView | null>(null);
  const [priceSaving, setPriceSaving] = useState(false);
  const [priceForm] = Form.useForm<ModelPriceForm>();

  const [budgetOpen, setBudgetOpen] = useState(false);
  const [editingBudget, setEditingBudget] = useState<CostBudgetView | null>(null);
  const [budgetSaving, setBudgetSaving] = useState(false);
  const [budgetScope, setBudgetScope] = useState('WORKSPACE');
  const [budgetForm] = Form.useForm<CostBudgetForm>();

  // 治理中心「未设成本预算」一键修复（ADR-0105）：/cost?scope=AGENT&targetId= 预填并打开新建预算弹窗
  useEffect(() => {
    if (deepLinkHandled.current) return;
    const scope = searchParams.get('scope');
    const targetId = Number(searchParams.get('targetId') ?? 0);
    if (scope !== 'AGENT' || !targetId) return;
    deepLinkHandled.current = true;
    setEditingBudget(null);
    setBudgetScope('AGENT');
    budgetForm.setFieldsValue({
      scope: 'AGENT',
      targetId,
      period: 'MONTHLY',
      limitAmount: 100,
      enabled: true,
    });
    setBudgetOpen(true);
    navigate('/cost', { replace: true });
  }, [searchParams, navigate, budgetForm]);

  async function load(silent = false) {
    if (!silent) setLoading(true);
    try {
      const [r, s, p, b] = await Promise.all([
        costApi.report(days),
        costApi.budgetStatuses().catch(() => []),
        costApi.listPrices(),
        costApi.listBudgets(),
      ]);
      setReport(r);
      setStatuses(s);
      setPrices(p.items ?? []);
      setBudgets(b.items ?? []);
    } catch (e) {
      if (!silent) message.error(errorText(e, '加载成本数据失败'));
    } finally {
      if (!silent) setLoading(false);
    }
  }

  useEffect(() => {
    void load();
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [refreshToken, days, reloadKey]);

  function reload() {
    setReloadKey((key) => key + 1);
  }

  function openPriceCreate() {
    setEditingPrice(null);
    priceForm.setFieldsValue({
      modelPattern: '',
      inputPricePerM: 0,
      outputPricePerM: 0,
      cachedInputPricePerM: 0,
      currency: 'CNY',
      enabled: true,
    });
    setPriceOpen(true);
  }

  function openPriceEdit(record: ModelPriceView) {
    setEditingPrice(record);
    priceForm.setFieldsValue({
      modelPattern: record.modelPattern,
      inputPricePerM: record.inputPricePerM,
      outputPricePerM: record.outputPricePerM,
      cachedInputPricePerM: record.cachedInputPricePerM,
      currency: record.currency,
      enabled: record.enabled,
    });
    setPriceOpen(true);
  }

  async function submitPrice() {
    try {
      const values = await priceForm.validateFields();
      setPriceSaving(true);
      const payload = {
        ...values,
        inputPricePerM: Number(values.inputPricePerM ?? 0),
        outputPricePerM: Number(values.outputPricePerM ?? 0),
        cachedInputPricePerM: Number(values.cachedInputPricePerM ?? 0),
      };
      if (editingPrice) {
        await costApi.updatePrice(editingPrice.id, payload);
        message.success('模型单价已更新');
      } else {
        await costApi.createPrice(payload);
        message.success('模型单价已创建');
      }
      setPriceOpen(false);
      reload();
    } catch (e) {
      if (e && typeof e === 'object' && 'errorFields' in e) return;
      message.error(errorText(e, '保存模型单价失败'));
    } finally {
      setPriceSaving(false);
    }
  }

  async function removePrice(record: ModelPriceView) {
    try {
      await costApi.removePrice(record.id);
      message.success('模型单价已删除');
      reload();
    } catch (e) {
      message.error(errorText(e, '删除模型单价失败'));
    }
  }

  function openBudgetCreate() {
    setEditingBudget(null);
    setBudgetScope('WORKSPACE');
    budgetForm.setFieldsValue({
      scope: 'WORKSPACE',
      targetId: null,
      period: 'MONTHLY',
      limitAmount: 100,
      enabled: true,
    });
    setBudgetOpen(true);
  }

  function openBudgetEdit(record: CostBudgetView) {
    setEditingBudget(record);
    setBudgetScope(record.scope);
    budgetForm.setFieldsValue({
      scope: record.scope,
      targetId: record.scope === 'WORKSPACE' ? null : record.targetId,
      period: record.period,
      limitAmount: record.limitAmount,
      enabled: record.enabled,
    });
    setBudgetOpen(true);
  }

  async function submitBudget() {
    try {
      const values = await budgetForm.validateFields();
      setBudgetSaving(true);
      const payload = {
        ...values,
        targetId: values.scope === 'WORKSPACE' ? 0 : Number(values.targetId ?? 0),
        limitAmount: Number(values.limitAmount ?? 0),
      };
      if (editingBudget) {
        await costApi.updateBudget(editingBudget.id, payload);
        message.success('成本预算已更新');
      } else {
        await costApi.createBudget(payload);
        message.success('成本预算已创建');
      }
      setBudgetOpen(false);
      reload();
    } catch (e) {
      if (e && typeof e === 'object' && 'errorFields' in e) return;
      message.error(errorText(e, '保存成本预算失败'));
    } finally {
      setBudgetSaving(false);
    }
  }

  async function removeBudget(record: CostBudgetView) {
    try {
      await costApi.removeBudget(record.id);
      message.success('成本预算已删除');
      reload();
    } catch (e) {
      message.error(errorText(e, '删除成本预算失败'));
    }
  }

  const priceColumns: ProColumns<ModelPriceView>[] = [
    { title: '模型模式', dataIndex: 'modelPattern', width: 190, ellipsis: true },
    {
      title: '输入 / 百万 tokens',
      dataIndex: 'inputPricePerM',
      width: 140,
      align: 'right',
      render: (_, record) => Number(record.inputPricePerM).toFixed(4),
    },
    {
      title: '输出 / 百万 tokens',
      dataIndex: 'outputPricePerM',
      width: 140,
      align: 'right',
      render: (_, record) => Number(record.outputPricePerM).toFixed(4),
    },
    {
      title: '缓存输入 / 百万',
      dataIndex: 'cachedInputPricePerM',
      width: 140,
      align: 'right',
      render: (_, record) => Number(record.cachedInputPricePerM).toFixed(4),
    },
    { title: '币种', dataIndex: 'currency', width: 80 },
    {
      title: '启用',
      dataIndex: 'enabled',
      width: 80,
      render: (_, record) => <Tag color={record.enabled ? 'green' : 'default'}>{record.enabled ? '启用' : '停用'}</Tag>,
    },
    { title: '更新时间', dataIndex: 'updatedAt', width: 180, render: (_, record) => formatTime(record.updatedAt) },
    {
      title: '操作',
      valueType: 'option',
      width: 120,
      render: (_, record) => (
        <Space size={4}>
          <Button size="small" type="link" onClick={() => openPriceEdit(record)}>
            编辑
          </Button>
          <Popconfirm title="确认删除这条模型单价？" onConfirm={() => void removePrice(record)}>
            <Button size="small" danger type="link">
              删除
            </Button>
          </Popconfirm>
        </Space>
      ),
    },
  ];

  const breakdownColumns: TableProps<CostBreakdownRow>['columns'] = [
    { title: '对象', dataIndex: 'name', ellipsis: true },
    { title: '请求数', dataIndex: 'requests', width: 90, align: 'right', render: (_, r) => formatNumber(r.requests) },
    {
      title: 'Prompt',
      dataIndex: 'promptTokens',
      width: 110,
      align: 'right',
      render: (_, r) => formatNumber(r.promptTokens),
    },
    {
      title: 'Completion',
      dataIndex: 'completionTokens',
      width: 110,
      align: 'right',
      render: (_, r) => formatNumber(r.completionTokens),
    },
    {
      title: 'Cached',
      dataIndex: 'cachedTokens',
      width: 100,
      align: 'right',
      render: (_, r) => formatNumber(r.cachedTokens),
    },
    {
      title: '估算费用',
      dataIndex: 'costAmount',
      width: 120,
      align: 'right',
      render: (_, r) => money(r.costAmount, report?.currency),
    },
  ];

  const summary = report;

  return (
    <Flex vertical gap="var(--pl-space-16)">
      <div className="plugento-cost-summary">
        <div className="plugento-cost-stat">
          <span className="plugento-cost-stat-label">估算总费用（最近 {days} 天）</span>
          <span className="plugento-cost-stat-value">{money(summary?.totalCost, summary?.currency)}</span>
          <span className="plugento-cost-stat-hint">按模型单价表逐次调用计算，未配置单价不计费</span>
        </div>
        <div className="plugento-cost-stat">
          <span className="plugento-cost-stat-label">模型调用次数</span>
          <span className="plugento-cost-stat-value">{formatNumber(summary?.requests ?? 0)}</span>
        </div>
        <div className="plugento-cost-stat">
          <span className="plugento-cost-stat-label">Prompt Tokens</span>
          <span className="plugento-cost-stat-value">{formatNumber(summary?.promptTokens ?? 0)}</span>
        </div>
        <div className="plugento-cost-stat">
          <span className="plugento-cost-stat-label">Completion Tokens</span>
          <span className="plugento-cost-stat-value">{formatNumber(summary?.completionTokens ?? 0)}</span>
        </div>
        <div className="plugento-cost-stat">
          <span className="plugento-cost-stat-label">Cached Tokens</span>
          <span className="plugento-cost-stat-value">{formatNumber(summary?.cachedTokens ?? 0)}</span>
          <span className="plugento-cost-stat-hint">命中供应商前缀缓存的输入 token</span>
        </div>
      </div>

      <ListPanel
        title="成本报表"
        hint="按模型 / Agent / 用户归因；时间窗口内仅统计已配置单价并完成计价的调用"
        filters={
          <div className="plugento-cost-filters">
            <Select
              style={{ width: 140 }}
              value={days}
              options={DAYS_OPTIONS}
              onChange={(value) => setDays(Number(value))}
              aria-label="统计窗口"
            />
            <Button size="small" icon={<ReloadOutlined />} loading={loading} onClick={reload}>
              刷新
            </Button>
            <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
              运行前预算硬停：工作区 / Agent / 用户 × 每日 / 每月；超限拒绝新 Run（429）
            </Typography.Text>
          </div>
        }
      >
        <Flex vertical gap="var(--pl-space-16)">
          <Table<ModelCostStat>
            rowKey="model"
            size="small"
            pagination={false}
            dataSource={report?.byModel ?? []}
            columns={[
              { title: '模型', dataIndex: 'model' },
              { title: '请求数', dataIndex: 'requests', align: 'right', render: (_, r) => formatNumber(r.requests) },
              {
                title: 'Prompt',
                dataIndex: 'promptTokens',
                align: 'right',
                render: (_, r) => formatNumber(r.promptTokens),
              },
              {
                title: 'Completion',
                dataIndex: 'completionTokens',
                align: 'right',
                render: (_, r) => formatNumber(r.completionTokens),
              },
              {
                title: 'Cached',
                dataIndex: 'cachedTokens',
                align: 'right',
                render: (_, r) => formatNumber(r.cachedTokens),
              },
              {
                title: '估算费用',
                dataIndex: 'costAmount',
                align: 'right',
                render: (_, r) => money(r.costAmount, r.currency),
              },
            ]}
          />
          <Flex gap="var(--pl-space-16)" wrap>
            <div style={{ flex: '1 1 420px', minWidth: 320 }}>
              <Typography.Text strong>按 Agent</Typography.Text>
              <Table<CostBreakdownRow>
                rowKey={(r) => `agent-${r.id ?? 'none'}`}
                size="small"
                pagination={false}
                dataSource={report?.byAgent ?? []}
                columns={breakdownColumns}
              />
            </div>
            <div style={{ flex: '1 1 420px', minWidth: 320 }}>
              <Typography.Text strong>按用户</Typography.Text>
              <Table<CostBreakdownRow>
                rowKey={(r) => `user-${r.id ?? 'none'}`}
                size="small"
                pagination={false}
                dataSource={report?.byUser ?? []}
                columns={breakdownColumns}
              />
            </div>
          </Flex>
        </Flex>
      </ListPanel>

      <ListPanel
        title="成本预算"
        hint="超限时拒绝新 Run（HTTP 429）并在模型调用前再次兜底拦截；预算只影响后续新 Run"
        extra={
          <Button type="primary" icon={<PlusOutlined />} onClick={openBudgetCreate}>
            新建预算
          </Button>
        }
      >
        <Flex vertical gap="var(--pl-space-16)">
          <Table<BudgetStatusView>
            rowKey="id"
            size="small"
            pagination={false}
            dataSource={statuses}
            columns={[
              {
                title: '范围',
                dataIndex: 'scope',
                width: 90,
                render: (_, r) => <Tag>{SCOPE_LABEL[r.scope] ?? r.scope}</Tag>,
              },
              { title: '对象', dataIndex: 'targetName' },
              { title: '周期', dataIndex: 'period', width: 80, render: (_, r) => PERIOD_LABEL[r.period] ?? r.period },
              {
                title: '已用 / 限额',
                width: 200,
                render: (_, r) => `${Number(r.usedAmount).toFixed(4)} / ${Number(r.limitAmount).toFixed(4)}`,
              },
              {
                title: '使用率',
                width: 110,
                render: (_, r) => (
                  <Tag color={r.exceeded ? 'red' : r.usedPercent >= 80 ? 'orange' : 'green'}>{r.usedPercent}%</Tag>
                ),
              },
              {
                title: '状态',
                width: 90,
                render: (_, r) => (r.exceeded ? <Tag color="red">已超限</Tag> : <Tag color="green">正常</Tag>),
              },
              {
                title: '统计周期',
                render: (_, r) => `${formatTime(r.periodStart)} ~ ${formatTime(r.periodEnd)}`,
              },
            ]}
          />
          <Table<CostBudgetView>
            rowKey="id"
            size="small"
            pagination={false}
            dataSource={budgets}
            columns={[
              {
                title: '范围',
                dataIndex: 'scope',
                width: 90,
                render: (_, r) => SCOPE_LABEL[r.scope] ?? r.scope,
              },
              {
                title: '对象 ID',
                dataIndex: 'targetId',
                width: 90,
                render: (_, r) => (r.scope === 'WORKSPACE' ? '—' : r.targetId),
              },
              { title: '周期', dataIndex: 'period', width: 80, render: (_, r) => PERIOD_LABEL[r.period] ?? r.period },
              {
                title: '限额',
                dataIndex: 'limitAmount',
                width: 120,
                render: (_, r) => Number(r.limitAmount).toFixed(4),
              },
              {
                title: '启用',
                dataIndex: 'enabled',
                width: 80,
                render: (_, r) => <Tag color={r.enabled ? 'green' : 'default'}>{r.enabled ? '启用' : '停用'}</Tag>,
              },
              {
                title: '操作',
                width: 120,
                render: (_, r) => (
                  <Space size={4}>
                    <Button size="small" type="link" onClick={() => openBudgetEdit(r)}>
                      编辑
                    </Button>
                    <Popconfirm title="确认删除这条成本预算？" onConfirm={() => void removeBudget(r)}>
                      <Button size="small" danger type="link">
                        删除
                      </Button>
                    </Popconfirm>
                  </Space>
                ),
              },
            ]}
          />
        </Flex>
      </ListPanel>

      <ListPanel
        title="模型单价"
        hint="模式支持精确模型名或末尾通配符（如 gpt-4o*）；价格单位：每百万 tokens，币种默认 CNY"
        extra={
          <Button type="primary" icon={<PlusOutlined />} onClick={openPriceCreate}>
            新建单价
          </Button>
        }
      >
        <PagedTable<ModelPriceView>
          rowKey="id"
          columns={priceColumns}
          search={false}
          options={false}
          pagination={false}
          dataSource={prices}
          scroll={{ x: 1080 }}
        />
      </ListPanel>

      <Modal
        open={priceOpen}
        title={editingPrice ? `编辑模型单价：${editingPrice.modelPattern}` : '新建模型单价'}
        okText="保存"
        cancelText="取消"
        confirmLoading={priceSaving}
        onOk={() => void submitPrice()}
        onCancel={() => setPriceOpen(false)}
        destroyOnHidden
        width={560}
      >
        <Form<ModelPriceForm> form={priceForm} layout="vertical">
          <Form.Item
            name="modelPattern"
            label="模型模式"
            rules={[{ required: true, message: '请输入模型名或通配符模式' }]}
            extra="支持精确模型名，或末尾单个通配符 *（如 gpt-4o*、qwen-*）"
          >
            <Input maxLength={128} placeholder="例如 gpt-4o-mini 或 qwen-*" />
          </Form.Item>
          <Form.Item name="inputPricePerM" label="输入价格（每百万 tokens）" rules={[{ required: true }]}>
            <InputNumber min={0} precision={4} style={{ width: '100%' }} />
          </Form.Item>
          <Form.Item name="outputPricePerM" label="输出价格（每百万 tokens）" rules={[{ required: true }]}>
            <InputNumber min={0} precision={4} style={{ width: '100%' }} />
          </Form.Item>
          <Form.Item name="cachedInputPricePerM" label="缓存输入价格（每百万 tokens，可选）">
            <InputNumber min={0} precision={4} style={{ width: '100%' }} />
          </Form.Item>
          <Form.Item name="currency" label="币种" rules={[{ required: true }]}>
            <Input maxLength={8} placeholder="CNY / USD" />
          </Form.Item>
          <Form.Item name="enabled" label="启用" valuePropName="checked">
            <Switch />
          </Form.Item>
        </Form>
      </Modal>

      <Modal
        open={budgetOpen}
        title={editingBudget ? '编辑成本预算' : '新建成本预算'}
        okText="保存"
        cancelText="取消"
        confirmLoading={budgetSaving}
        onOk={() => void submitBudget()}
        onCancel={() => setBudgetOpen(false)}
        destroyOnHidden
        width={540}
      >
        <Form<CostBudgetForm> form={budgetForm} layout="vertical">
          <Form.Item name="scope" label="范围" rules={[{ required: true }]}>
            <Select
              options={[
                { value: 'WORKSPACE', label: '工作区（整个工作区合计）' },
                { value: 'AGENT', label: 'Agent（指定 Agent）' },
                { value: 'USER', label: '用户（指定用户）' },
              ]}
              onChange={(value) => setBudgetScope(String(value))}
            />
          </Form.Item>
          {budgetScope !== 'WORKSPACE' && (
            <Form.Item
              name="targetId"
              label={budgetScope === 'AGENT' ? 'Agent ID' : '用户 ID'}
              rules={[{ required: true, message: '请输入目标 ID' }]}
            >
              <InputNumber min={1} style={{ width: '100%' }} />
            </Form.Item>
          )}
          <Form.Item name="period" label="周期" rules={[{ required: true }]}>
            <Select
              options={[
                { value: 'DAILY', label: '每日（服务器默认时区自然日）' },
                { value: 'MONTHLY', label: '每月（自然月）' },
              ]}
            />
          </Form.Item>
          <Form.Item
            name="limitAmount"
            label="限额（与模型单价同币种）"
            rules={[{ required: true, message: '请输入限额' }]}
            extra="预算只影响后续新 Run；已达限额时拒绝新 Run（429），进行中的 Run 允许完成"
          >
            <InputNumber min={0.0001} precision={4} style={{ width: '100%' }} />
          </Form.Item>
          <Form.Item name="enabled" label="启用" valuePropName="checked">
            <Switch />
          </Form.Item>
        </Form>
      </Modal>
    </Flex>
  );
}
