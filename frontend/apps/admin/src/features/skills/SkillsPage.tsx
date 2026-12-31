import { useEffect, useRef, useState } from 'react';
import type { PageResult, SkillTemplate } from '@plugento/core';
import {
  Alert,
  App as AntApp,
  Badge,
  Button,
  Card,
  Col,
  DEFAULT_PAGE_SIZE,
  DownloadOutlined,
  EditOutlined,
  Empty,
  Flex,
  Modal,
  ModalForm,
  PAGE_SIZE_OPTIONS,
  Pagination,
  PlusOutlined,
  Popconfirm,
  ProFormSwitch,
  ProFormText,
  ProFormTextArea,
  Row,
  Segmented,
  Select,
  Space,
  Tag,
  Typography,
  Upload,
  UploadOutlined,
} from '@plugento/ui';
import { errorText } from '../../shared/format';
import { useAdminRefreshToken } from '../../shared/hooks';
import type { SkillAdminView } from '../../shared/types';
import { SectionHead } from '../../shared/ui';
import { skillsApi } from './api';
import { skillSourceMeta, skillTrustMeta } from './display';
import { buildDirectoryImport, buildMarkdownImport, buildZipImport } from './import';
import type { SkillForm, SkillImportInput, SkillImportMode } from './types';

export default function SkillsPage() {
  const { message, modal } = AntApp.useApp();
  const refreshToken = useAdminRefreshToken();
  const [reloadKey, setReloadKey] = useState(0);
  const [skillTemplates, setSkillTemplates] = useState<SkillTemplate[]>([]);
  const [skillPageData, setSkillPageData] = useState<PageResult<SkillAdminView> | null>(null);
  const [skillPage, setSkillPage] = useState(1);
  const [skillPageSize, setSkillPageSize] = useState(DEFAULT_PAGE_SIZE);
  const [skillModalOpen, setSkillModalOpen] = useState(false);
  const [editingSkill, setEditingSkill] = useState<SkillAdminView | null>(null);
  const [importOpen, setImportOpen] = useState(false);
  const [importMode, setImportMode] = useState<SkillImportMode>('file');
  const [importing, setImporting] = useState(false);
  const [singlePayload, setSinglePayload] = useState<SkillImportInput | null>(null);
  const [singleLabel, setSingleLabel] = useState('');
  const [dirPayload, setDirPayload] = useState<SkillImportInput | null>(null);
  const [dirLabel, setDirLabel] = useState('');
  const [zipPayload, setZipPayload] = useState<SkillImportInput | null>(null);
  const [zipLabel, setZipLabel] = useState('');
  const dirInputRef = useRef<HTMLInputElement>(null);

  const reload = () => setReloadKey((key) => key + 1);

  useEffect(() => {
    let active = true;
    Promise.all([skillsApi.listPage(skillPage, skillPageSize), skillsApi.templates()])
      .then(([pageData, templates]) => {
        if (!active) return;
        setSkillPageData(pageData);
        setSkillTemplates(templates);
      })
      .catch((e) => {
        if (active) message.error(errorText(e, '加载技能市场失败'));
      });
    return () => {
      active = false;
    };
  }, [reloadKey, refreshToken, skillPage, skillPageSize, message]);

  async function saveSkill(values: SkillForm) {
    if (editingSkill?.id) {
      await skillsApi.update(editingSkill.id, values);
    } else {
      await skillsApi.create(values);
    }
    reload();
  }

  async function deleteSkill(id: number) {
    try {
      await skillsApi.remove(id);
      message.success('技能已删除');
      reload();
    } catch (e) {
      message.error(errorText(e, '删除失败'));
    }
  }

  async function exportSkill(skill: SkillAdminView) {
    if (skill.id == null) return;
    try {
      await skillsApi.exportSkill(skill.id, `${skill.key}.zip`);
      message.success(`已导出「${skill.name}」的 SKILL.md 包`);
    } catch (e) {
      message.error(errorText(e, '导出失败'));
    }
  }

  async function installSkillTemplate(template: SkillTemplate) {
    try {
      await skillsApi.installTemplate(template.key);
      message.success(`已安装技能「${template.name}」`);
      reload();
    } catch (e) {
      message.error(errorText(e, '安装失败'));
    }
  }

  function resetImport() {
    setImportMode('file');
    setSinglePayload(null);
    setSingleLabel('');
    setDirPayload(null);
    setDirLabel('');
    setZipPayload(null);
    setZipLabel('');
  }

  function openImport() {
    resetImport();
    setImportOpen(true);
  }

  async function pickSingleFile(file: File) {
    try {
      const payload = await buildMarkdownImport(file);
      setSinglePayload(payload);
      setSingleLabel(file.name);
    } catch (e) {
      setSinglePayload(null);
      setSingleLabel('');
      message.error(errorText(e, '读取 SKILL.md 失败'));
    }
  }

  async function pickZipFile(file: File) {
    try {
      const payload = await buildZipImport(file);
      setZipPayload(payload);
      setZipLabel(file.name);
    } catch (e) {
      setZipPayload(null);
      setZipLabel('');
      message.error(errorText(e, '读取 zip 包失败'));
    }
  }

  async function pickDirectory(fileList: FileList | null) {
    const files = Array.from(fileList ?? []);
    if (files.length === 0) return;
    try {
      const payload = await buildDirectoryImport(files);
      setDirPayload(payload);
      setDirLabel(files[0]?.webkitRelativePath?.split('/')[0] || files[0]?.name || '目录');
    } catch (e) {
      setDirPayload(null);
      setDirLabel('');
      message.error(errorText(e, '读取目录失败'));
    }
  }

  async function submitImport() {
    const payload = importMode === 'file' ? singlePayload : importMode === 'dir' ? dirPayload : zipPayload;
    if (!payload) {
      message.warning('请先选择要导入的文件或目录');
      return;
    }
    setImporting(true);
    try {
      const result = await skillsApi.importSkill(payload);
      setImportOpen(false);
      resetImport();
      message.success(`已导入技能「${result.skill.name}」`);
      if (result.warnings.length > 0 || result.ignoredFiles.length > 0) {
        modal.info({
          title: '导入完成（有提示）',
          width: 540,
          content: (
            <Flex vertical gap="var(--pl-space-8)">
              {result.warnings.map((warning) => (
                <span key={warning}>· {warning}</span>
              ))}
              {result.ignoredFiles.length > 0 && (
                <span>
                  · 已忽略 {result.ignoredFiles.length} 个非 SKILL.md 文件（首版仅支持纯文本技能）：
                  {result.ignoredFiles.slice(0, 8).join('、')}
                  {result.ignoredFiles.length > 8 ? ' 等' : ''}
                </span>
              )}
              <Typography.Text type="secondary">
                导入的技能标记为「社区导入 · 未验证」，启用前请审阅正文与元数据。
              </Typography.Text>
            </Flex>
          ),
        });
      }
      reload();
    } catch (e) {
      message.error(errorText(e, '导入失败'));
    } finally {
      setImporting(false);
    }
  }

  return (
    <Flex vertical gap="var(--pl-space-24)">
      <section>
        <SectionHead
          title={
            <>
              工作区技能 <span className="plugento-count-pill">{skillPageData?.total ?? 0}</span>
            </>
          }
          hint="插件技能随扩展加载；自定义技能支持编辑、停用，兼容 Agent Skills 标准（SKILL.md 导入 / 导出）"
          extra={
            <Space>
              <Button icon={<UploadOutlined />} onClick={openImport}>
                导入 SKILL.md
              </Button>
              <Button
                type="primary"
                icon={<PlusOutlined />}
                onClick={() => {
                  setEditingSkill(null);
                  setSkillModalOpen(true);
                }}
              >
                新增技能
              </Button>
            </Space>
          }
        />
        {skillPageData && skillPageData.items.length > 0 ? (
          <>
            <Row gutter={[16, 16]} align="stretch">
              {skillPageData.items.map((skill) => {
                const source = skillSourceMeta(skill.source, skill.builtin);
                const trust = skillTrustMeta(skill.trustLevel, skill.builtin);
                return (
                  <Col key={skill.id == null ? `plugin-${skill.key}` : skill.id} xs={24} md={12} xl={8}>
                    <Card
                      size="small"
                      className="plugento-market-card"
                      title={
                        <span className="plugento-market-name" title={skill.name}>
                          {skill.name}
                        </span>
                      }
                      extra={
                        <Space size={4} wrap>
                          <Tag color={source.color}>{source.label}</Tag>
                          <Tag color={trust.color}>{trust.label}</Tag>
                          <Badge
                            status={skill.enabled ? 'success' : 'default'}
                            text={skill.enabled ? '启用' : '停用'}
                          />
                        </Space>
                      }
                    >
                      <div className="plugento-market-body">
                        <div className="plugento-market-desc">{skill.description || '暂无说明'}</div>
                        <div className="plugento-market-meta">
                          <span className="plugento-market-label">Key</span>
                          <Typography.Text code className="plugento-code-chip" title={skill.key}>
                            {skill.key}
                          </Typography.Text>
                        </div>
                        {(skill.license || skill.compatibility) && (
                          <div className="plugento-market-meta">
                            {skill.license && (
                              <>
                                <span className="plugento-market-label">License</span>
                                <span>{skill.license}</span>
                              </>
                            )}
                            {skill.compatibility && (
                              <>
                                <span className="plugento-market-label">兼容性</span>
                                <span title={skill.compatibility}>{skill.compatibility}</span>
                              </>
                            )}
                          </div>
                        )}
                        {skill.allowedTools && skill.allowedTools.length > 0 && (
                          <div className="plugento-market-meta">
                            <span className="plugento-market-label">allowed-tools</span>
                            <Space size={4} wrap>
                              {skill.allowedTools.map((tool) => (
                                <Tag key={tool}>{tool}</Tag>
                              ))}
                            </Space>
                          </div>
                        )}
                        <div className="plugento-market-prompt" title={skill.promptMd}>
                          {skill.promptMd}
                        </div>
                        <div className="plugento-market-footer">
                          {skill.id != null ? (
                            <>
                              <Space size={4} wrap>
                                <Button
                                  size="small"
                                  icon={<EditOutlined />}
                                  onClick={() => {
                                    setEditingSkill(skill);
                                    setSkillModalOpen(true);
                                  }}
                                >
                                  编辑
                                </Button>
                                <Button
                                  size="small"
                                  icon={<DownloadOutlined />}
                                  onClick={() => void exportSkill(skill)}
                                >
                                  导出 SKILL.md 包
                                </Button>
                              </Space>
                              <Popconfirm
                                title="确认删除这个技能？"
                                onConfirm={() => void deleteSkill(skill.id as number)}
                              >
                                <Button size="small" danger type="link">
                                  删除
                                </Button>
                              </Popconfirm>
                            </>
                          ) : (
                            <span className="plugento-muted">由插件提供，只读</span>
                          )}
                        </div>
                      </div>
                    </Card>
                  </Col>
                );
              })}
            </Row>
            {(skillPageData?.total ?? 0) > 0 && (
              <div className="plugento-card-pagination">
                <Typography.Text type="secondary">共 {skillPageData?.total ?? 0} 个技能</Typography.Text>
                <Space size={10} wrap>
                  <Select
                    size="small"
                    value={skillPageSize}
                    style={{ width: 100 }}
                    options={PAGE_SIZE_OPTIONS.map((option) => ({ value: option, label: `${option} 条/页` }))}
                    onChange={(size) => {
                      setSkillPage(1);
                      setSkillPageSize(size);
                    }}
                  />
                  <Pagination
                    size="small"
                    current={skillPage}
                    pageSize={skillPageSize}
                    total={skillPageData?.total ?? 0}
                    showSizeChanger={false}
                    onChange={(page) => setSkillPage(page)}
                  />
                </Space>
              </div>
            )}
          </>
        ) : (
          <Card className="plugento-empty-card">
            <Empty description="暂无技能" />
          </Card>
        )}
      </section>

      <section>
        <SectionHead title="技能模板市场" hint={`${skillTemplates.length} 个常用模板，一键安装到工作区`} />
        <Row gutter={[16, 16]} align="stretch">
          {skillTemplates.map((template) => (
            <Col key={template.key} xs={24} md={12} xl={8}>
              <Card
                size="small"
                className="plugento-market-card"
                title={<span className="plugento-market-name">{template.name}</span>}
                extra={
                  <Tag color={template.installed ? 'green' : 'default'}>{template.installed ? '已安装' : '可安装'}</Tag>
                }
              >
                <div className="plugento-market-body">
                  <div className="plugento-market-desc">{template.description}</div>
                  <div className="plugento-market-meta">
                    <span className="plugento-market-label">Key</span>
                    <Typography.Text code className="plugento-code-chip" title={template.key}>
                      {template.key}
                    </Typography.Text>
                  </div>
                  <div className="plugento-market-footer plugento-market-footer-single">
                    <Button
                      type={template.installed ? 'default' : 'primary'}
                      block
                      disabled={template.installed}
                      onClick={() => void installSkillTemplate(template)}
                    >
                      {template.installed ? '已安装到工作区' : '安装到工作区'}
                    </Button>
                  </div>
                </div>
              </Card>
            </Col>
          ))}
        </Row>
      </section>

      <ModalForm<SkillForm>
        key={editingSkill?.id ?? 'new-skill'}
        title={editingSkill ? '编辑技能' : '新增技能'}
        width={560}
        open={skillModalOpen}
        onOpenChange={setSkillModalOpen}
        initialValues={editingSkill ?? { enabled: true }}
        onFinish={async (values) => {
          try {
            await saveSkill(values);
            message.success(editingSkill ? '技能已更新' : '技能已创建');
            setSkillModalOpen(false);
            setEditingSkill(null);
            return true;
          } catch (e) {
            message.error(errorText(e, '保存失败'));
            return false;
          }
        }}
      >
        <ProFormText name="key" label="Key" rules={[{ required: true, message: '请输入技能 Key' }]} />
        <ProFormText name="name" label="名称" rules={[{ required: true, message: '请输入技能名称' }]} />
        <ProFormText name="description" label="说明" />
        <ProFormTextArea
          name="promptMd"
          label="技能提示词（Markdown）"
          fieldProps={{ rows: 6 }}
          rules={[{ required: true, message: '请输入技能提示词' }]}
        />
        <ProFormSwitch name="enabled" label="启用" />
      </ModalForm>

      <Modal
        open={importOpen}
        title="导入 Agent Skills（SKILL.md）"
        width={620}
        okText="开始导入"
        cancelText="取消"
        confirmLoading={importing}
        onOk={() => void submitImport()}
        onCancel={() => {
          if (!importing) {
            setImportOpen(false);
            resetImport();
          }
        }}
        destroyOnHidden
      >
        <Flex vertical gap="var(--pl-space-12)">
          <Alert
            type="info"
            showIcon
            message="导入为标准 SKILL.md 技能"
            description="校验 frontmatter：name（小写字母数字连字符，≤64，与目录同名）、description（≤1024）、license、compatibility、metadata、allowed-tools。首版仅支持纯文本技能，scripts/references/assets 等文件不会保存（仅提示忽略）。导入后标记为「社区导入 · 未验证」，请审阅正文后再启用。"
          />
          <Segmented<SkillImportMode>
            value={importMode}
            onChange={(value) => setImportMode(value)}
            options={[
              { value: 'file', label: '单文件 SKILL.md' },
              { value: 'dir', label: '目录' },
              { value: 'zip', label: 'zip 包' },
            ]}
          />
          {importMode === 'file' && (
            <Flex vertical gap="var(--pl-space-8)">
              <Upload
                accept=".md,text/markdown"
                showUploadList={false}
                maxCount={1}
                beforeUpload={(file) => {
                  void pickSingleFile(file as File);
                  return false;
                }}
              >
                <Button icon={<UploadOutlined />}>选择 SKILL.md</Button>
              </Upload>
              {singleLabel && <Typography.Text type="secondary">已选择：{singleLabel}</Typography.Text>}
            </Flex>
          )}
          {importMode === 'dir' && (
            <Flex vertical gap="var(--pl-space-8)">
              <input
                ref={dirInputRef}
                type="file"
                multiple
                style={{ display: 'none' }}
                onChange={(event) => {
                  void pickDirectory(event.target.files);
                  event.target.value = '';
                }}
                {...({ webkitdirectory: '' } as Record<string, string>)}
              />
              <Button icon={<UploadOutlined />} onClick={() => dirInputRef.current?.click()}>
                选择技能目录（含 SKILL.md）
              </Button>
              {dirLabel && (
                <Typography.Text type="secondary">
                  已选择目录：{dirLabel}（{dirPayload?.files?.length ?? 0} 个文件，仅 SKILL.md 正文会保存）
                </Typography.Text>
              )}
            </Flex>
          )}
          {importMode === 'zip' && (
            <Flex vertical gap="var(--pl-space-8)">
              <Upload
                accept=".zip,application/zip"
                showUploadList={false}
                maxCount={1}
                beforeUpload={(file) => {
                  void pickZipFile(file as File);
                  return false;
                }}
              >
                <Button icon={<UploadOutlined />}>选择 zip 包（≤1MB）</Button>
              </Upload>
              {zipLabel && <Typography.Text type="secondary">已选择：{zipLabel}</Typography.Text>}
            </Flex>
          )}
          <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
            标准格式参考：<code>skill-name/SKILL.md</code>，以 <code>---</code> 包裹 YAML frontmatter，正文为技能说明
            Markdown。
          </Typography.Text>
        </Flex>
      </Modal>
    </Flex>
  );
}
