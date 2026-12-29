import { useEffect, useState } from 'react';
import type { PageResult } from '@plugento/core';
import {
  App as AntApp,
  Button,
  Card,
  Col,
  DEFAULT_PAGE_SIZE,
  EditOutlined,
  Empty,
  Flex,
  HistoryOutlined,
  Input,
  PAGE_SIZE_OPTIONS,
  Pagination,
  PlusOutlined,
  Popconfirm,
  Row,
  Select,
  ShareAltOutlined,
  Space,
  Tag,
  Typography,
} from '@plugento/ui';
import { errorText } from '../../shared/format';
import { useAdminRefreshToken } from '../../shared/hooks';
import { SectionHead } from '../../shared/ui';
import { promptsApi } from './api';
import { PromptEditorDrawer } from './PromptEditorDrawer';
import { PromptReferencesModal } from './PromptReferencesModal';
import { PromptVersionsDrawer } from './PromptVersionsDrawer';
import {
  PROMPT_CATEGORIES,
  type PromptBuiltin,
  type PromptTemplateSummary,
  type PromptTemplateView,
} from './types';
import './prompts.css';

export default function PromptsPage() {
  const { message } = AntApp.useApp();
  const refreshToken = useAdminRefreshToken();
  const [reloadKey, setReloadKey] = useState(0);
  const [keywordInput, setKeywordInput] = useState('');
  const [keyword, setKeyword] = useState('');
  const [category, setCategory] = useState<string | undefined>(undefined);
  const [page, setPage] = useState(1);
  const [pageSize, setPageSize] = useState(DEFAULT_PAGE_SIZE);
  const [pageData, setPageData] = useState<PageResult<PromptTemplateView> | null>(null);
  const [builtinList, setBuiltinList] = useState<PromptBuiltin[]>([]);
  const [options, setOptions] = useState<PromptTemplateSummary[]>([]);
  const [editorOpen, setEditorOpen] = useState(false);
  const [editingTemplate, setEditingTemplate] = useState<PromptTemplateView | null>(null);
  const [versionsTemplate, setVersionsTemplate] = useState<PromptTemplateView | null>(null);
  const [refsTemplate, setRefsTemplate] = useState<PromptTemplateView | null>(null);

  const reload = () => setReloadKey((key) => key + 1);

  useEffect(() => {
    let active = true;
    Promise.all([promptsApi.listPage(page, pageSize, keyword, category), promptsApi.builtin(), promptsApi.options()])
      .then(([pageResult, builtins, summaries]) => {
        if (!active) return;
        setPageData(pageResult);
        setBuiltinList(builtins);
        setOptions(summaries);
      })
      .catch((e) => {
        if (active) message.error(errorText(e, '加载提示词库失败'));
      });
    return () => {
      active = false;
    };
  }, [reloadKey, refreshToken, page, pageSize, keyword, category, message]);

  function applySearch() {
    setPage(1);
    setKeyword(keywordInput.trim());
  }

  async function installBuiltin(template: PromptBuiltin) {
    try {
      await promptsApi.installBuiltin(template.key);
      message.success(`已导入提示词「${template.name}」`);
      reload();
    } catch (e) {
      message.error(errorText(e, '导入失败'));
    }
  }

  async function deleteTemplate(template: PromptTemplateView) {
    try {
      await promptsApi.remove(template.id);
      message.success('提示词模板已删除');
      reload();
    } catch (e) {
      message.error(errorText(e, '删除失败'));
    }
  }

  const total = pageData?.total ?? 0;

  return (
    <Flex vertical gap="var(--pl-space-24)">
      <section>
        <SectionHead
          title={
            <>
              提示词模板 <span className="plugento-count-pill">{total}</span>
            </>
          }
          hint="版本化管理系统提示词：编辑生成草稿版本，发布后运行时生效；被引用的模板不可删除"
          extra={
            <Button
              type="primary"
              icon={<PlusOutlined />}
              onClick={() => {
                setEditingTemplate(null);
                setEditorOpen(true);
              }}
            >
              新建提示词
            </Button>
          }
        />
        <div className="plugento-prompt-filter">
          <Input
            style={{ width: 260 }}
            allowClear
            placeholder="按名称 / Key / 内容 / 标签搜索"
            value={keywordInput}
            onChange={(e) => setKeywordInput(e.target.value)}
            onPressEnter={applySearch}
            onClear={() => {
              setPage(1);
              setKeyword('');
            }}
          />
          <Button onClick={applySearch}>搜索</Button>
          <Select
            style={{ width: 150 }}
            allowClear
            placeholder="全部分类"
            value={category}
            options={PROMPT_CATEGORIES.map((item) => ({ value: item, label: item }))}
            onChange={(value: string | undefined) => {
              setPage(1);
              setCategory(value);
            }}
          />
          <Typography.Text type="secondary">
            支持 {'{{变量}}'} 取值、{'{{> 模板key}}'} 片段引用，以及 {'{{date}}'} 等内置变量
          </Typography.Text>
        </div>
        {pageData && pageData.items.length > 0 ? (
          <>
            <Row gutter={[16, 16]} align="stretch">
              {pageData.items.map((template) => {
                const hasDraft = template.currentVersion !== template.publishedVersion;
                return (
                  <Col key={template.id} xs={24} md={12} xl={8}>
                    <Card
                      size="small"
                      className="plugento-market-card"
                      title={
                        <span className="plugento-market-name" title={template.name}>
                          {template.name}
                        </span>
                      }
                      extra={
                        <Space size={4}>
                          <Tag>{template.category}</Tag>
                          <Tag color={template.publishedVersion != null ? 'green' : 'default'}>
                            线上 v{template.publishedVersion ?? '-'}
                          </Tag>
                          {hasDraft && <Tag color="orange">草稿 v{template.currentVersion}</Tag>}
                        </Space>
                      }
                    >
                      <div className="plugento-market-body">
                        <div className="plugento-market-desc">{template.description || '暂无说明'}</div>
                        <div className="plugento-market-meta">
                          <span className="plugento-market-label">Key</span>
                          <Typography.Text code className="plugento-code-chip" title={template.key}>
                            {template.key}
                          </Typography.Text>
                          {template.tags.map((tag) => (
                            <Tag key={tag}>{tag}</Tag>
                          ))}
                        </div>
                        <div className="plugento-market-prompt plugento-prompt-card-prompt">
                          {template.content}
                        </div>
                        <div className="plugento-market-meta">
                          <span className="plugento-market-label">变量</span>
                          {template.variables.length > 0 ? (
                            template.variables.map((variable) => (
                              <Typography.Text
                                key={variable.name}
                                code
                                className="plugento-code-chip"
                                title={variable.description || variable.label}
                              >
                                {`{{${variable.name}}}`}
                                {variable.required ? '*' : ''}
                              </Typography.Text>
                            ))
                          ) : (
                            <span className="plugento-muted">无变量</span>
                          )}
                        </div>
                        <div className="plugento-market-footer">
                          <Button
                            size="small"
                            icon={<EditOutlined />}
                            onClick={() => {
                              setEditingTemplate(template);
                              setEditorOpen(true);
                            }}
                          >
                            编辑
                          </Button>
                          <Button
                            size="small"
                            icon={<HistoryOutlined />}
                            onClick={() => setVersionsTemplate(template)}
                          >
                            版本 v{template.currentVersion}
                          </Button>
                          <Button
                            size="small"
                            icon={<ShareAltOutlined />}
                            onClick={() => setRefsTemplate(template)}
                          >
                            引用
                          </Button>
                          <Popconfirm
                            title="确认删除这个提示词模板？"
                            description="被引用的模板无法删除；删除后版本历史一并清除。"
                            onConfirm={() => void deleteTemplate(template)}
                          >
                            <Button size="small" danger type="link">
                              删除
                            </Button>
                          </Popconfirm>
                        </div>
                      </div>
                    </Card>
                  </Col>
                );
              })}
            </Row>
            {total > 0 && (
              <div className="plugento-card-pagination">
                <Typography.Text type="secondary">共 {total} 个提示词模板</Typography.Text>
                <Space size={10} wrap>
                  <Select
                    size="small"
                    value={pageSize}
                    style={{ width: 100 }}
                    options={PAGE_SIZE_OPTIONS.map((option) => ({ value: option, label: `${option} 条/页` }))}
                    onChange={(size) => {
                      setPage(1);
                      setPageSize(size);
                    }}
                  />
                  <Pagination
                    size="small"
                    current={page}
                    pageSize={pageSize}
                    total={total}
                    showSizeChanger={false}
                    onChange={(nextPage) => setPage(nextPage)}
                  />
                </Space>
              </div>
            )}
          </>
        ) : (
          <Card className="plugento-empty-card">
            <Empty description={keyword || category ? '没有匹配的提示词模板' : '暂无提示词模板'}>
              <Button
                type="primary"
                icon={<PlusOutlined />}
                onClick={() => {
                  setEditingTemplate(null);
                  setEditorOpen(true);
                }}
              >
                新建提示词
              </Button>
            </Empty>
          </Card>
        )}
      </section>

      <section>
        <SectionHead title="内置模板" hint={`${builtinList.length} 个常用提示词模板，一键导入到工作区`} />
        <Row gutter={[16, 16]} align="stretch">
          {builtinList.map((template) => (
            <Col key={template.key} xs={24} md={12} xl={8}>
              <Card
                size="small"
                className="plugento-market-card"
                title={<span className="plugento-market-name">{template.name}</span>}
                extra={
                  <Space size={4}>
                    <Tag>{template.category}</Tag>
                    <Tag color={template.installed ? 'green' : 'default'}>{template.installed ? '已导入' : '可导入'}</Tag>
                  </Space>
                }
              >
                <div className="plugento-market-body">
                  <div className="plugento-market-desc">{template.description}</div>
                  <div className="plugento-market-meta">
                    <span className="plugento-market-label">Key</span>
                    <Typography.Text code className="plugento-code-chip" title={template.key}>
                      {template.key}
                    </Typography.Text>
                    {template.variables.map((variable) => (
                      <Tag key={variable.name}>{`{{${variable.name}}}`}</Tag>
                    ))}
                  </div>
                  <div className="plugento-market-prompt plugento-prompt-card-prompt">{template.content}</div>
                  <div className="plugento-market-footer plugento-market-footer-single">
                    <Button
                      type={template.installed ? 'default' : 'primary'}
                      block
                      disabled={template.installed}
                      onClick={() => void installBuiltin(template)}
                    >
                      {template.installed ? '已导入到工作区' : '导入到工作区'}
                    </Button>
                  </div>
                </div>
              </Card>
            </Col>
          ))}
        </Row>
      </section>

      <PromptEditorDrawer
        open={editorOpen}
        template={editingTemplate}
        siblingOptions={options}
        onClose={() => setEditorOpen(false)}
        onSaved={() => {
          setEditorOpen(false);
          setEditingTemplate(null);
          reload();
        }}
      />
      <PromptVersionsDrawer
        open={versionsTemplate != null}
        template={versionsTemplate}
        onClose={() => setVersionsTemplate(null)}
        onChanged={reload}
      />
      <PromptReferencesModal
        open={refsTemplate != null}
        template={refsTemplate}
        onClose={() => setRefsTemplate(null)}
      />
    </Flex>
  );
}
