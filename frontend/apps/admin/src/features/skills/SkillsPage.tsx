import { useEffect, useState } from 'react';
import type { PageResult, SkillTemplate } from '@plugento/core';
import {
  App as AntApp,
  Badge,
  Button,
  Card,
  Col,
  DEFAULT_PAGE_SIZE,
  EditOutlined,
  Empty,
  Flex,
  ModalForm,
  PAGE_SIZE_OPTIONS,
  Pagination,
  PlusOutlined,
  Popconfirm,
  ProFormSwitch,
  ProFormText,
  ProFormTextArea,
  Row,
  Select,
  Space,
  Tag,
  Typography,
} from '@plugento/ui';
import { errorText } from '../../shared/format';
import { useAdminRefreshToken } from '../../shared/hooks';
import type { SkillAdminView } from '../../shared/types';
import { SectionHead } from '../../shared/ui';
import { skillsApi } from './api';
import type { SkillForm } from './types';

export default function SkillsPage() {
  const { message } = AntApp.useApp();
  const refreshToken = useAdminRefreshToken();
  const [reloadKey, setReloadKey] = useState(0);
  const [skillTemplates, setSkillTemplates] = useState<SkillTemplate[]>([]);
  const [skillPageData, setSkillPageData] = useState<PageResult<SkillAdminView> | null>(null);
  const [skillPage, setSkillPage] = useState(1);
  const [skillPageSize, setSkillPageSize] = useState(DEFAULT_PAGE_SIZE);
  const [skillModalOpen, setSkillModalOpen] = useState(false);
  const [editingSkill, setEditingSkill] = useState<SkillAdminView | null>(null);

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

  async function installSkillTemplate(template: SkillTemplate) {
    try {
      await skillsApi.installTemplate(template.key);
      message.success(`已安装技能「${template.name}」`);
      reload();
    } catch (e) {
      message.error(errorText(e, '安装失败'));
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
          hint="插件技能随扩展加载，自定义技能可编辑或停用"
          extra={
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
          }
        />
        {skillPageData && skillPageData.items.length > 0 ? (
          <>
            <Row gutter={[16, 16]} align="stretch">
              {skillPageData.items.map((skill) => (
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
                      <Space size={4}>
                        <Tag color={skill.builtin ? 'blue' : 'default'}>{skill.builtin ? '插件' : '自定义'}</Tag>
                        <Badge status={skill.enabled ? 'success' : 'default'} text={skill.enabled ? '启用' : '停用'} />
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
                      <div className="plugento-market-prompt" title={skill.promptMd}>
                        {skill.promptMd}
                      </div>
                      <div className="plugento-market-footer">
                        {skill.id != null ? (
                          <>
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
              ))}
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
    </Flex>
  );
}
