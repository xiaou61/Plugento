import { useEffect, useRef, useState } from 'react';
import { useNavigate, useSearchParams } from 'react-router-dom';
import type { AgentTemplate } from '@plugento/core';
import { useCapabilities } from '@plugento/app-kit';
import {
  App as AntApp,
  Button,
  Card,
  Col,
  EditOutlined,
  Empty,
  Flex,
  HistoryOutlined,
  Popconfirm,
  Row,
  Space,
  StarOutlined,
  Tag,
  PlusOutlined,
  TeamOutlined,
} from '@plugento/ui';
import { AnimatedAgentAvatar } from '@plugento/ui/avatar';
import { promptsApi } from '../prompts/api';
import type { PromptTemplateSummary } from '../prompts/types';
import { errorText } from '../../shared/format';
import { useAdminRefreshToken } from '../../shared/hooks';
import type { ExternalAgentView, ExtensionView, KnowledgeBaseView, SkillAdminView } from '../../shared/types';
import { SectionHead } from '../../shared/ui';
import { AgentUserQuotaModal } from './AgentUserQuotaModal';
import { AgentVersionDrawer } from './AgentVersionDrawer';
import { AgentWizardDrawer } from './AgentWizardDrawer';
import { agentsApi } from './api';
import type { AgentForm, AgentProfileView } from './types';

const NO_PLUGINS: ExtensionView[] = [];

function quotaValueLabel(value?: number | null) {
  return value != null && Number(value) > 0 ? `${Number(value)} M` : null;
}

function quotaTags(quota: AgentProfileView['quota'], scope: 'shared' | 'user') {
  const q = quota ?? {};
  const items: Array<[string, number | null | undefined]> =
    scope === 'shared'
      ? [
          ['5 小时', q.sharedFiveHourM],
          ['周', q.sharedWeeklyM],
          ['月', q.sharedMonthlyM],
        ]
      : [
          ['5 小时', q.userFiveHourM],
          ['周', q.userWeeklyM],
          ['月', q.userMonthlyM],
        ];
  const configured = items.filter(([, value]) => quotaValueLabel(value) != null);
  if (configured.length === 0) return <span className="plugento-muted">不限</span>;
  return (
    <Space wrap size={4}>
      {configured.map(([label, value]) => (
        <Tag key={String(label)} color="gold">
          {label} {quotaValueLabel(value)}
        </Tag>
      ))}
    </Space>
  );
}

export default function AgentsPage() {
  const { message } = AntApp.useApp();
  const navigate = useNavigate();
  const [searchParams] = useSearchParams();
  const deepLinkHandled = useRef(false);
  const { capabilities, refresh: refreshCapabilities } = useCapabilities();
  const knowledgeEnabled = capabilities.has('knowledge');
  const externalEnabled = capabilities.has('external-agents');
  const refreshToken = useAdminRefreshToken();
  const [reloadKey, setReloadKey] = useState(0);
  const [agents, setAgents] = useState<AgentProfileView[]>([]);
  const [agentTemplates, setAgentTemplates] = useState<AgentTemplate[]>([]);
  const [agentSkills, setAgentSkills] = useState<SkillAdminView[]>([]);
  const [pluginExtensions, setPluginExtensions] = useState<ExtensionView[] | null>(null);
  const [knowledgeBases, setKnowledgeBases] = useState<KnowledgeBaseView[]>([]);
  const [externalRuntimes, setExternalRuntimes] = useState<ExternalAgentView[]>([]);
  const [promptTemplates, setPromptTemplates] = useState<PromptTemplateSummary[]>([]);
  const [agentWizardOpen, setAgentWizardOpen] = useState(false);
  const [versionAgent, setVersionAgent] = useState<AgentProfileView | null>(null);
  const [editingAgent, setEditingAgent] = useState<AgentProfileView | null>(null);
  const [quotaAgent, setQuotaAgent] = useState<AgentProfileView | null>(null);

  const reload = () => {
    setReloadKey((key) => key + 1);
    void refreshCapabilities();
  };

  // 治理中心检查项一键跳转（ADR-0105）：/agents?agentId=&focus=edit|quota|version 自动打开对应抽屉/弹窗
  useEffect(() => {
    if (deepLinkHandled.current || agents.length === 0) return;
    const agentId = Number(searchParams.get('agentId') ?? 0);
    if (!agentId) return;
    const target = agents.find((agent) => agent.id === agentId);
    if (!target) return;
    deepLinkHandled.current = true;
    const focus = searchParams.get('focus');
    if (focus === 'quota') {
      setQuotaAgent(target);
    } else if (focus === 'version') {
      setVersionAgent(target);
    } else {
      setEditingAgent(target);
      setAgentWizardOpen(true);
    }
    navigate('/agents', { replace: true });
  }, [agents, searchParams, navigate]);

  useEffect(() => {
    let active = true;
    Promise.all([agentsApi.list(), agentsApi.templates(), agentsApi.skills(), promptsApi.options()])
      .then(([agentList, templates, skills, promptSummaries]) => {
        if (!active) return;
        setAgents(agentList);
        setAgentTemplates(templates);
        setAgentSkills(skills);
        setPromptTemplates(promptSummaries);
      })
      .catch((e) => {
        if (active) message.error(errorText(e, '加载 Agent 市场失败'));
      });
    return () => {
      active = false;
    };
  }, [reloadKey, refreshToken, message]);

  useEffect(() => {
    let active = true;
    agentsApi
      .toolPlugins()
      .then((items) => {
        if (active) setPluginExtensions(items);
      })
      .catch((e) => {
        if (!active) return;
        setPluginExtensions([]);
        message.error(errorText(e, '加载插件失败'));
      });
    return () => {
      active = false;
    };
  }, [reloadKey, refreshToken, message]);

  useEffect(() => {
    if (!knowledgeEnabled) {
      setKnowledgeBases([]);
      return;
    }
    let active = true;
    agentsApi
      .knowledgeBases()
      .then((items) => {
        if (active) setKnowledgeBases(items);
      })
      .catch(() => {
        if (active) setKnowledgeBases([]);
      });
    return () => {
      active = false;
    };
  }, [reloadKey, refreshToken, knowledgeEnabled]);

  useEffect(() => {
    if (!externalEnabled) {
      setExternalRuntimes([]);
      return;
    }
    let active = true;
    agentsApi
      .externalRuntimes()
      .then((items) => {
        if (active) setExternalRuntimes(items);
      })
      .catch(() => {
        if (active) setExternalRuntimes([]);
      });
    return () => {
      active = false;
    };
  }, [reloadKey, refreshToken, externalEnabled]);

  async function installAgentTemplate(template: AgentTemplate) {
    try {
      await agentsApi.installTemplate(template.key);
      message.success(`已安装「${template.name}」`);
      reload();
    } catch (e) {
      message.error(errorText(e, '安装失败'));
    }
  }

  async function setDefaultAgent(agent: AgentProfileView) {
    try {
      await agentsApi.setDefault(agent.id);
      message.success(`已将「${agent.name}」设为默认 Agent`);
      reload();
    } catch (e) {
      message.error(errorText(e, '设置失败'));
    }
  }

  async function saveAgent(values: AgentForm) {
    if (editingAgent) {
      await agentsApi.update(editingAgent.id, values);
    } else {
      await agentsApi.create(values);
    }
    reload();
  }

  async function deleteAgent(id: number) {
    try {
      await agentsApi.remove(id);
      message.success('Agent 已删除');
      reload();
    } catch (e) {
      message.error(errorText(e, '删除失败'));
    }
  }

  const skillName = (key: string) => agentSkills.find((skill) => skill.key === key)?.name ?? key;

  return (
    <Flex vertical gap="var(--pl-space-24)">
      <section>
        <SectionHead
          title={
            <>
              工作区 Agent <span className="plugento-count-pill">{agents.length}</span>
            </>
          }
          hint="会话创建时绑定所选 Agent，运行时合并其技能组合"
          extra={
            <Button
              type="primary"
              icon={<PlusOutlined />}
              onClick={() => {
                setEditingAgent(null);
                setAgentWizardOpen(true);
              }}
            >
              新建 Agent
            </Button>
          }
        />
        {agents.length === 0 ? (
          <Card className="plugento-empty-card">
            <Empty description="工作区还没有 Agent，可从下方模板市场安装一个" />
          </Card>
        ) : (
          <Row gutter={[16, 16]} align="stretch">
            {agents.map((agent) => (
              <Col key={agent.id} xs={24} md={12} xl={8}>
                <Card
                  size="small"
                  className="plugento-market-card"
                  title={
                    <Space size={10} className="plugento-market-title">
                      <AnimatedAgentAvatar icon={agent.icon} avatar={agent.avatar} size={36} />
                      <span className="plugento-market-name" title={agent.name}>
                        {agent.name}
                      </span>
                    </Space>
                  }
                  extra={
                    <Space size={4}>
                      {agent.isDefault && <Tag color="blue">默认</Tag>}
                      <Tag>{agent.category}</Tag>
                      {agent.runtimeKind && agent.runtimeKind !== 'NATIVE' && (
                        <Tag color="purple">外部 · {agent.runtimeKind}</Tag>
                      )}
                    </Space>
                  }
                >
                  <div className="plugento-market-body">
                    <div className="plugento-market-desc">{agent.description || '暂无简介'}</div>
                    <div className="plugento-market-meta">
                      <span className="plugento-market-label">共享额度</span>
                      {quotaTags(agent.quota, 'shared')}
                    </div>
                    <div className="plugento-market-meta">
                      <span className="plugento-market-label">用户默认额度</span>
                      {quotaTags(agent.quota, 'user')}
                    </div>
                    <div className="plugento-market-meta">
                      <span className="plugento-market-label">技能组合</span>
                      {agent.skillKeys.length > 0 ? (
                        <Space wrap size={4}>
                          {agent.skillKeys.map((key) => (
                            <Tag key={key} color="cyan">
                              {skillName(key)}
                            </Tag>
                          ))}
                        </Space>
                      ) : (
                        <span className="plugento-muted">未绑定技能</span>
                      )}
                    </div>
                    <div className="plugento-market-meta">
                      <span className="plugento-market-label">可用插件</span>
                      {agent.pluginKeys == null ? (
                        <span className="plugento-muted">全部已启用插件</span>
                      ) : agent.pluginKeys.length > 0 ? (
                        <Space wrap size={4}>
                          {agent.pluginKeys.map((key) => (
                            <Tag key={key} color="purple">
                              {pluginExtensions?.find((plugin) => plugin.id === key)?.name ?? key}
                            </Tag>
                          ))}
                        </Space>
                      ) : (
                        <span className="plugento-muted">未绑定插件</span>
                      )}
                    </div>
                    {knowledgeEnabled && (!agent.runtimeKind || agent.runtimeKind === 'NATIVE') && (
                      <div className="plugento-market-meta">
                        <span className="plugento-market-label">可用知识库</span>
                        {agent.knowledgeBaseKeys == null ? (
                          <span className="plugento-muted">全部已启用知识库</span>
                        ) : agent.knowledgeBaseKeys.length > 0 ? (
                          <Space wrap size={4}>
                            {agent.knowledgeBaseKeys.map((key) => (
                              <Tag key={key} color="geekblue">
                                {knowledgeBases.find((base) => base.key === key)?.name ?? key}
                              </Tag>
                            ))}
                          </Space>
                        ) : (
                          <span className="plugento-muted">不使用知识库</span>
                        )}
                      </div>
                    )}
                    <div
                      className="plugento-market-prompt"
                      title={
                        agent.runtimeKind && agent.runtimeKind !== 'NATIVE'
                          ? `运行底座：${agent.runtimeKind}`
                          : agent.promptTemplateId
                            ? `提示词模板：${promptTemplates.find((item) => item.id === agent.promptTemplateId)?.name ?? `#${agent.promptTemplateId}`}`
                            : agent.systemPrompt
                      }
                    >
                      {agent.runtimeKind && agent.runtimeKind !== 'NATIVE'
                        ? `运行底座：${agent.runtimeKind}（Docker 云端沙箱）`
                        : agent.promptTemplateId
                          ? `提示词模板：${promptTemplates.find((item) => item.id === agent.promptTemplateId)?.name ?? `#${agent.promptTemplateId}`}${
                              agent.promptVersionNo ? `（固定 v${agent.promptVersionNo}）` : '（跟随线上版本）'
                            }`
                          : `提示词：${agent.systemPrompt}`}
                    </div>
                    <div className="plugento-market-footer">
                      <Space wrap size={6}>
                        <Button
                          size="small"
                          icon={<EditOutlined />}
                          onClick={() => {
                            setEditingAgent(agent);
                            setAgentWizardOpen(true);
                          }}
                        >
                          编辑
                        </Button>
                        <Button size="small" icon={<TeamOutlined />} onClick={() => setQuotaAgent(agent)}>
                          用户额度
                        </Button>
                        <Button size="small" icon={<HistoryOutlined />} onClick={() => setVersionAgent(agent)}>
                          版本
                        </Button>
                        {!agent.isDefault && (
                          <Button size="small" icon={<StarOutlined />} onClick={() => void setDefaultAgent(agent)}>
                            设为默认
                          </Button>
                        )}
                      </Space>
                      <Popconfirm title="确认删除这个 Agent？" onConfirm={() => void deleteAgent(agent.id)}>
                        <Button size="small" danger type="link">
                          删除
                        </Button>
                      </Popconfirm>
                    </div>
                  </div>
                </Card>
              </Col>
            ))}
          </Row>
        )}
      </section>

      <section>
        <SectionHead title="Agent 模板市场" hint={`${agentTemplates.length} 个官方模板，一键安装到工作区`} />
        <Row gutter={[16, 16]} align="stretch">
          {agentTemplates.map((template) => {
            const installed = agents.some((agent) => agent.name === template.name);
            return (
              <Col key={template.key} xs={24} md={12} xl={8}>
                <Card
                  size="small"
                  className="plugento-market-card"
                  title={
                    <Space size={10} className="plugento-market-title">
                      <AnimatedAgentAvatar icon={template.icon} size={36} />
                      <span className="plugento-market-name" title={template.name}>
                        {template.name}
                      </span>
                    </Space>
                  }
                  extra={<Tag>{template.category}</Tag>}
                >
                  <div className="plugento-market-body">
                    <div className="plugento-market-desc">{template.description}</div>
                    <div className="plugento-market-meta">
                      <span className="plugento-market-label">技能组合</span>
                      {template.skillKeys.length > 0 ? (
                        <Space wrap size={4}>
                          {template.skillKeys.map((key) => (
                            <Tag key={key} color="cyan">
                              {skillName(key)}
                            </Tag>
                          ))}
                        </Space>
                      ) : (
                        <span className="plugento-muted">无需额外技能</span>
                      )}
                    </div>
                    <div className="plugento-market-footer plugento-market-footer-single">
                      <Button
                        type={installed ? 'default' : 'primary'}
                        block
                        disabled={installed}
                        onClick={() => void installAgentTemplate(template)}
                      >
                        {installed ? '已安装到工作区' : '安装到工作区'}
                      </Button>
                    </div>
                  </div>
                </Card>
              </Col>
            );
          })}
        </Row>
      </section>

      <AgentUserQuotaModal open={quotaAgent != null} agent={quotaAgent} onClose={() => setQuotaAgent(null)} />

      <AgentWizardDrawer
        key={editingAgent?.id ?? 'new-agent'}
        open={agentWizardOpen}
        editingAgent={editingAgent}
        externalRuntimes={externalRuntimes}
        agentSkills={agentSkills}
        toolPlugins={pluginExtensions ?? NO_PLUGINS}
        knowledgeBases={knowledgeBases}
        knowledgeEnabled={knowledgeEnabled}
        promptTemplates={promptTemplates}
        skillName={skillName}
        onClose={() => {
          setAgentWizardOpen(false);
          setEditingAgent(null);
        }}
        onSave={saveAgent}
      />
      <AgentVersionDrawer
        agentId={versionAgent?.id ?? null}
        agentName={versionAgent?.name ?? ''}
        open={versionAgent != null}
        onClose={() => setVersionAgent(null)}
        onChanged={() => setReloadKey((key) => key + 1)}
      />
    </Flex>
  );
}
