import { useEffect, useMemo, useState } from 'react';
import { api, type PageResult } from '@plugento/core';
import { App as AntApp, Form, Input, Modal, Select } from '@plugento/ui';
import { errorText } from '../../shared/format';
import type { RunAnomalyView } from './types';

type EvalDatasetOption = { id: number; name: string; agentProfileId: number };

type FormValues = {
  datasetId: number;
  name: string;
  input: string;
  expected: string;
  matchMode: string;
};

const FAILURE_REGEX = '失败|未能|未成功|无法|拒绝|权限不足|错误|抱歉';

function parseEvidence(evidenceJson: string | null): Record<string, unknown> {
  if (!evidenceJson) return {};
  try {
    const parsed = JSON.parse(evidenceJson);
    return parsed && typeof parsed === 'object' ? (parsed as Record<string, unknown>) : {};
  } catch {
    return {};
  }
}

function prefillFromAnomaly(anomaly: RunAnomalyView): Omit<FormValues, 'datasetId'> {
  const evidence = parseEvidence(anomaly.evidenceJson);
  const input = typeof evidence.userMessage === 'string' ? evidence.userMessage : '';
  const name = `异常回归 · ${anomaly.rule} · run #${anomaly.runId}`;
  if (anomaly.rule === 'MISSING_ENTITY_ARG') {
    const missing = Array.isArray(evidence.missing)
      ? (evidence.missing as unknown[]).filter((v): v is string => typeof v === 'string')
      : [];
    const expected = missing.map((v) => v.replace(/^#/, '').replace(/[.*+?^${}()|[\]\\]/g, '\\$&')).join('|');
    return { name, input, expected, matchMode: 'REGEX' };
  }
  return { name, input, expected: FAILURE_REGEX, matchMode: 'REGEX' };
}

/** 异常卡片「生成评测用例」（ADR-0089 P1）：复用现有评测中心新建用例接口，预填输入与断言。 */
export default function AnomalyEvalModal({
  anomaly,
  onClose,
}: {
  anomaly: RunAnomalyView | null;
  onClose: () => void;
}) {
  const { message } = AntApp.useApp();
  const [form] = Form.useForm<FormValues>();
  const [datasets, setDatasets] = useState<EvalDatasetOption[]>([]);
  const [loading, setLoading] = useState(false);
  const [saving, setSaving] = useState(false);

  const eligible = useMemo(() => {
    if (!anomaly) return [];
    if (anomaly.agentProfileId == null) return datasets;
    const matched = datasets.filter((d) => d.agentProfileId === anomaly.agentProfileId);
    return matched.length > 0 ? matched : datasets;
  }, [anomaly, datasets]);

  useEffect(() => {
    if (!anomaly || anomaly.rule === 'COST_DRIFT') return;
    let alive = true;
    setLoading(true);
    api
      .get<PageResult<EvalDatasetOption>>('/api/v1/admin/eval/datasets?page=1&size=100')
      .then((page) => {
        if (!alive) return;
        const items = page.items ?? [];
        setDatasets(items);
        const matched =
          anomaly.agentProfileId == null ? items : items.filter((d) => d.agentProfileId === anomaly.agentProfileId);
        const pool = matched.length > 0 ? matched : items;
        form.setFieldsValue({
          ...prefillFromAnomaly(anomaly),
          datasetId: pool[0]?.id,
        });
      })
      .catch((e) => {
        if (alive) message.error(errorText(e, '加载评测集失败（请确认已启用评测中心）'));
      })
      .finally(() => {
        if (alive) setLoading(false);
      });
    return () => {
      alive = false;
    };
  }, [anomaly, form, message]);

  async function submit() {
    if (!anomaly) return;
    try {
      const values = await form.validateFields();
      setSaving(true);
      await api.post(`/api/v1/admin/eval/datasets/${values.datasetId}/cases`, {
        name: values.name,
        input: values.input,
        expected: values.expected,
        matchMode: values.matchMode,
      });
      message.success('评测用例已创建，可在评测中心查看并回归');
      onClose();
    } catch (e) {
      if (e && typeof e === 'object' && 'errorFields' in e) return;
      message.error(errorText(e, '创建评测用例失败'));
    } finally {
      setSaving(false);
    }
  }

  const open = anomaly != null && anomaly.rule !== 'COST_DRIFT';

  return (
    <Modal
      open={open}
      title="生成评测用例"
      okText="保存用例"
      cancelText="取消"
      confirmLoading={saving}
      okButtonProps={{ disabled: loading || eligible.length === 0 }}
      onOk={() => void submit()}
      onCancel={onClose}
      destroyOnHidden
      width={640}
    >
      <Form<FormValues> form={form} layout="vertical">
        <Form.Item
          name="datasetId"
          label="评测集"
          rules={[{ required: true, message: '请选择评测集；没有时请先到评测中心创建' }]}
        >
          <Select
            placeholder={eligible.length === 0 ? '暂无评测集，请先到评测中心创建' : '选择评测集'}
            loading={loading}
            options={eligible.map((d) => ({ value: d.id, label: `${d.name}（Agent #${d.agentProfileId}）` }))}
          />
        </Form.Item>
        <Form.Item name="name" label="用例名称" rules={[{ required: true, message: '请输入用例名称' }]}>
          <Input maxLength={120} />
        </Form.Item>
        <Form.Item name="input" label="输入" rules={[{ required: true, message: '请输入用例输入' }]}>
          <Input.TextArea rows={4} maxLength={4000} showCount />
        </Form.Item>
        <Form.Item
          name="expected"
          label="预期（正则/包含文本）"
          rules={[{ required: true, message: '请输入断言文本' }]}
          extra="评测运行会真实发起 Run；原故障条件未必重现，保存前请按场景调整措辞。"
        >
          <Input.TextArea rows={2} maxLength={4000} />
        </Form.Item>
        <Form.Item name="matchMode" label="匹配方式" rules={[{ required: true }]}>
          <Select
            options={[
              { value: 'CONTAINS', label: 'CONTAINS（包含）' },
              { value: 'EXACT', label: 'EXACT（精确）' },
              { value: 'REGEX', label: 'REGEX（正则）' },
            ]}
          />
        </Form.Item>
      </Form>
    </Modal>
  );
}
