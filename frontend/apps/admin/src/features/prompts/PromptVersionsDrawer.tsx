import { useEffect, useState } from 'react';
import {
  App as AntApp,
  Button,
  Drawer,
  Empty,
  Flex,
  Popconfirm,
  Space,
  Tag,
  Typography,
} from '@plugento/ui';
import { errorText, formatTime } from '../../shared/format';
import { promptsApi } from './api';
import { lineDiff } from './diff';
import type { PromptTemplateView, PromptVersionView } from './types';
import './prompts.css';

export function PromptVersionsDrawer({
  open,
  template,
  onClose,
  onChanged,
}: {
  open: boolean;
  template: PromptTemplateView | null;
  onClose: () => void;
  onChanged: () => void;
}) {
  const { message } = AntApp.useApp();
  const [current, setCurrent] = useState<PromptTemplateView | null>(template);
  const [versions, setVersions] = useState<PromptVersionView[]>([]);
  const [loading, setLoading] = useState(false);
  const [selected, setSelected] = useState<PromptVersionView | null>(null);
  const [viewMode, setViewMode] = useState<'content' | 'diff'>('content');
  const [busyVersion, setBusyVersion] = useState<number | null>(null);

  useEffect(() => {
    setCurrent(template);
    setSelected(null);
  }, [template]);

  async function loadVersions(target: PromptTemplateView | null) {
    if (!target) return;
    setLoading(true);
    try {
      const page = await promptsApi.versions(target.id, 1, 50);
      setVersions(page.items);
    } catch (e) {
      message.error(errorText(e, '加载版本历史失败'));
      setVersions([]);
    } finally {
      setLoading(false);
    }
  }

  useEffect(() => {
    if (open && template) {
      setViewMode('content');
      void loadVersions(template);
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open, template?.id, template?.currentVersion, template?.publishedVersion]);

  async function publish(versionNo: number) {
    if (!current) return;
    setBusyVersion(versionNo);
    try {
      const updated = await promptsApi.publish(current.id, versionNo);
      setCurrent(updated);
      message.success(`已将 v${versionNo} 设为线上版本`);
      await loadVersions(updated);
      onChanged();
    } catch (e) {
      message.error(errorText(e, '发布失败'));
    } finally {
      setBusyVersion(null);
    }
  }

  async function restore(versionNo: number) {
    if (!current) return;
    setBusyVersion(versionNo);
    try {
      const updated = await promptsApi.restore(current.id, versionNo);
      setCurrent(updated);
      message.success(`已将 v${versionNo} 恢复为新的草稿版本 v${updated.currentVersion}`);
      await loadVersions(updated);
      onChanged();
    } catch (e) {
      message.error(errorText(e, '恢复失败'));
    } finally {
      setBusyVersion(null);
    }
  }

  const diffLines = selected && current ? lineDiff(selected.content, current.content) : [];
  const diffAdded = diffLines.filter((line) => line.type === 'add').length;
  const diffRemoved = diffLines.filter((line) => line.type === 'del').length;

  return (
    <Drawer
      open={open}
      title={current ? `版本历史：${current.name}` : '版本历史'}
      width={860}
      onClose={onClose}
      destroyOnHidden
    >
      {current && (
        <>
          <Flex gap="var(--pl-space-8)" align="center" wrap className="plugento-prompt-version-summary">
            <Tag color="blue">线上版本 v{current.publishedVersion ?? '-'}</Tag>
            <Tag color={current.currentVersion === current.publishedVersion ? 'default' : 'orange'}>
              最新草稿 v{current.currentVersion}
            </Tag>
            <Typography.Text type="secondary">
              运行时使用线上版本；编辑只产生新草稿，发布后才切换线上。
            </Typography.Text>
          </Flex>

          {loading && versions.length === 0 ? (
            <Empty description="加载中…" />
          ) : versions.length === 0 ? (
            <Empty description="暂无版本记录" />
          ) : (
            <div className="plugento-prompt-version-list">
              {versions.map((version) => (
                <div key={version.versionNo} className="plugento-prompt-version-row">
                  <div>
                    <Space size={6} wrap>
                      <Typography.Text strong>v{version.versionNo}</Typography.Text>
                      {version.published && <Tag color="green">线上</Tag>}
                      {current.currentVersion === version.versionNo && <Tag color="orange">最新草稿</Tag>}
                      <Typography.Text type="secondary">{formatTime(version.createdAt)}</Typography.Text>
                    </Space>
                    <div className="plugento-prompt-version-note">{version.changeNote || '（无变更说明）'}</div>
                  </div>
                  <Space size={4} wrap>
                    <Button
                      size="small"
                      onClick={() => {
                        setSelected(version);
                        setViewMode('content');
                      }}
                    >
                      查看
                    </Button>
                    <Button
                      size="small"
                      onClick={() => {
                        setSelected(version);
                        setViewMode('diff');
                      }}
                    >
                      对比草稿
                    </Button>
                    {!version.published && (
                      <Popconfirm
                        title={`发布 v${version.versionNo} 为线上版本？`}
                        description="发布后引用该模板的运行时立即使用此版本内容。"
                        onConfirm={() => void publish(version.versionNo)}
                      >
                        <Button size="small" type="primary" loading={busyVersion === version.versionNo}>
                          发布
                        </Button>
                      </Popconfirm>
                    )}
                    {current.currentVersion !== version.versionNo && (
                      <Popconfirm
                        title={`把 v${version.versionNo} 恢复为新的草稿版本？`}
                        description="不会改变线上版本，需再次发布后才生效。"
                        onConfirm={() => void restore(version.versionNo)}
                      >
                        <Button size="small" loading={busyVersion === version.versionNo}>
                          恢复为草稿
                        </Button>
                      </Popconfirm>
                    )}
                  </Space>
                </div>
              ))}
            </div>
          )}

          {selected && (
            <div className="plugento-prompt-version-compare">
              <Flex gap="var(--pl-space-8)" align="center" wrap style={{ marginBottom: 'var(--pl-space-8)' }}>
                <Typography.Text strong>
                  {viewMode === 'diff'
                    ? `对比：v${selected.versionNo} → 当前草稿 v${current.currentVersion}`
                    : `v${selected.versionNo} 内容`}
                </Typography.Text>
                {viewMode === 'diff' && (
                  <>
                    <Tag color="green">+{diffAdded}</Tag>
                    <Tag color="red">-{diffRemoved}</Tag>
                  </>
                )}
                <Button size="small" type="link" onClick={() => setSelected(null)}>
                  收起
                </Button>
              </Flex>
              {viewMode === 'content' ? (
                <pre className="plugento-prompt-preview">{selected.content}</pre>
              ) : (
                <pre className="plugento-prompt-diff">
                  {diffLines.map((line, index) => (
                    <div
                      key={index}
                      className={
                        line.type === 'add'
                          ? 'plugento-diff-add'
                          : line.type === 'del'
                            ? 'plugento-diff-del'
                            : 'plugento-diff-same'
                      }
                    >
                      {line.type === 'add' ? '+ ' : line.type === 'del' ? '- ' : '  '}
                      {line.text}
                    </div>
                  ))}
                </pre>
              )}
              {selected.variables.length > 0 && (
                <Typography.Text type="secondary" className="plugento-prompt-hint">
                  该版本声明的变量：
                  {selected.variables.map((variable) => `{{${variable.name}}}${variable.required ? '（必填）' : ''}`).join('、')}
                </Typography.Text>
              )}
            </div>
          )}
        </>
      )}
    </Drawer>
  );
}
