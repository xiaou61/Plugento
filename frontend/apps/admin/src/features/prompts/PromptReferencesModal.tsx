import { useEffect, useState } from 'react';
import { Button, Empty, Modal, Spin, Tag, Typography } from '@plugento/ui';
import { errorText } from '../../shared/format';
import { promptsApi } from './api';
import { PROMPT_REFERENCE_TYPE_LABEL, type PromptReference, type PromptTemplateView } from './types';
import './prompts.css';

const TYPE_COLOR: Record<string, string> = {
  AGENT: 'blue',
  SCHEDULED_TASK: 'cyan',
  WEBHOOK: 'purple',
  WORKFLOW: 'geekblue',
  PROMPT_TEMPLATE: 'gold',
};

export function PromptReferencesModal({
  open,
  template,
  onClose,
}: {
  open: boolean;
  template: PromptTemplateView | null;
  onClose: () => void;
}) {
  const [refs, setRefs] = useState<PromptReference[]>([]);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    if (!open || !template) return;
    let active = true;
    setLoading(true);
    setError(null);
    promptsApi
      .references(template.id)
      .then((items) => {
        if (active) setRefs(items);
      })
      .catch((e) => {
        if (active) {
          setRefs([]);
          setError(errorText(e, '加载引用关系失败'));
        }
      })
      .finally(() => {
        if (active) setLoading(false);
      });
    return () => {
      active = false;
    };
  }, [open, template]);

  return (
    <Modal
      open={open}
      title={template ? `引用关系：${template.name}（{{> ${template.key}}}）` : '引用关系'}
      width={640}
      onCancel={onClose}
      footer={
        <Button type="primary" onClick={onClose}>
          知道了
        </Button>
      }
    >
      {loading ? (
        <div className="plugento-prompt-ref-loading">
          <Spin />
        </div>
      ) : error ? (
        <Typography.Text type="danger">{error}</Typography.Text>
      ) : refs.length === 0 ? (
        <Empty description="暂未被任何 Agent、触发任务、工作流或其他提示词引用，可以放心删除" />
      ) : (
        <>
          <div className="plugento-prompt-ref-list">
            {refs.map((ref) => (
              <div key={`${ref.type}-${ref.id}`} className="plugento-prompt-ref-row">
                <Tag color={TYPE_COLOR[ref.type] ?? 'default'}>
                  {PROMPT_REFERENCE_TYPE_LABEL[ref.type] ?? ref.type}
                </Tag>
                <span className="plugento-prompt-ref-name">{ref.name}</span>
                <Typography.Text type="secondary" className="plugento-prompt-ref-detail">
                  {ref.detail}
                  {ref.versionNo != null ? ` · 固定 v${ref.versionNo}` : ' · 跟随线上版本'}
                </Typography.Text>
              </div>
            ))}
          </div>
          <Typography.Paragraph type="secondary" className="plugento-prompt-hint" style={{ marginTop: 12 }}>
            仍被引用的模板不能删除；如需删除，请先到对应位置解除引用或改回自定义提示词。
          </Typography.Paragraph>
        </>
      )}
    </Modal>
  );
}
