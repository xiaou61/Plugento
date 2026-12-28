import { useEffect, useState } from 'react';
import {
  Alert,
  App as AntApp,
  Button,
  Flex,
  Modal,
  ModalForm,
  PlusOutlined,
  Popconfirm,
  ProFormDigit,
  ProFormSelect,
  ProFormText,
  ProFormTextArea,
  Space,
  Table,
  Tag,
  Typography,
} from '@plugento/ui';
import { errorText, formatTime } from '../../shared/format';
import { useAdminRefreshToken } from '../../shared/hooks';
import { ListPanel } from '../../shared/ui';
import { orgApi } from './api';
import type { OrgUnitForm, OrgUnitView, PolicyTemplateForm, PolicyTemplateView, ScimTokenView } from './types';

export default function OrgPage() {
  const { message } = AntApp.useApp();
  const refreshToken = useAdminRefreshToken();
  const [units, setUnits] = useState<OrgUnitView[]>([]);
  const [tokens, setTokens] = useState<ScimTokenView[]>([]);
  const [templates, setTemplates] = useState<PolicyTemplateView[]>([]);
  const [reloadKey, setReloadKey] = useState(0);
  const [createdToken, setCreatedToken] = useState<string | null>(null);
  const [memberUnit, setMemberUnit] = useState<OrgUnitView | null>(null);
  const reload = () => setReloadKey((key) => key + 1);

  useEffect(() => {
    Promise.all([
      orgApi.listUnits().catch(() => [] as OrgUnitView[]),
      orgApi.listScimTokens().catch(() => [] as ScimTokenView[]),
      orgApi.listPolicyTemplates().catch(() => [] as PolicyTemplateView[]),
    ]).then(([u, t, p]) => {
      setUnits(u);
      setTokens(t);
      setTemplates(p);
    });
  }, [refreshToken, reloadKey]);

  async function removeUnit(id: number) {
    try {
      await orgApi.removeUnit(id);
      message.success('组织单元已删除');
      reload();
    } catch (e) {
      message.error(errorText(e, '删除失败'));
    }
  }

  async function removeToken(id: number) {
    try {
      await orgApi.removeScimToken(id);
      message.success('SCIM 令牌已删除');
      reload();
    } catch (e) {
      message.error(errorText(e, '删除失败'));
    }
  }

  async function removeTemplate(id: number) {
    try {
      await orgApi.removePolicyTemplate(id);
      message.success('策略模板已删除');
      reload();
    } catch (e) {
      message.error(errorText(e, '删除失败'));
    }
  }

  async function applyTemplate(template: PolicyTemplateView) {
    try {
      const result = await orgApi.applyPolicyTemplate(template.id);
      message.success(`已应用 ${result.applied} 项设置到当前工作区`);
    } catch (e) {
      message.error(errorText(e, '应用失败'));
    }
  }

  return (
    <Flex vertical gap="var(--pl-space-16)">
      <ListPanel
        title="组织单元"
        hint="SCIM Groups 同步映射为组织单元；也可手工维护层级结构与成员"
        extra={
          <ModalForm<OrgUnitForm>
            title="新建组织单元"
            width={480}
            trigger={
              <Button type="primary" icon={<PlusOutlined />}>
                新建组织单元
              </Button>
            }
            onFinish={async (values) => {
              try {
                await orgApi.createUnit({ ...values, externalId: values.externalId || undefined });
                message.success('组织单元已创建');
                reload();
                return true;
              } catch (e) {
                message.error(errorText(e, '创建失败'));
                return false;
              }
            }}
          >
            <ProFormText name="name" label="名称" rules={[{ required: true, message: '请输入名称' }]} />
            <ProFormText name="externalId" label="外部 ID（可选，SCIM externalId）" />
            <ProFormSelect
              name="parentId"
              label="上级单元（可选）"
              allowClear
              options={units.map((unit) => ({ value: unit.id, label: `${unit.name} #${unit.id}` }))}
            />
          </ModalForm>
        }
      >
        <Table<OrgUnitView>
          rowKey="id"
          dataSource={units}
          pagination={false}
          columns={[
            { title: 'ID', dataIndex: 'id', width: 70 },
            { title: '名称', dataIndex: 'name', ellipsis: true },
            { title: '外部 ID', dataIndex: 'externalId', width: 160, render: (_, r) => r.externalId || '—' },
            {
              title: '上级单元',
              width: 140,
              render: (_, r) => (r.parentId ? (units.find((u) => u.id === r.parentId)?.name ?? `#${r.parentId}`) : '—'),
            },
            { title: '成员数', dataIndex: 'memberCount', width: 90 },
            {
              title: '操作',
              width: 200,
              render: (_, record) => (
                <Space size={4}>
                  <Button size="small" type="link" onClick={() => setMemberUnit(record)}>
                    添加成员
                  </Button>
                  <Popconfirm title="确认删除这个组织单元？" onConfirm={() => void removeUnit(record.id)}>
                    <Button size="small" danger type="link">
                      删除
                    </Button>
                  </Popconfirm>
                </Space>
              ),
            },
          ]}
        />
      </ListPanel>

      <ListPanel
        title="SCIM 令牌"
        hint="外部 IdP 以 Bearer 令牌调用 /api/v1/scim/v2/Users 与 /Groups 同步目录；令牌只创建时展示一次"
        extra={
          <ModalForm<{ name: string }>
            title="创建 SCIM 令牌"
            width={420}
            trigger={
              <Button type="primary" icon={<PlusOutlined />}>
                创建令牌
              </Button>
            }
            onFinish={async (values) => {
              try {
                const created = await orgApi.createScimToken(values.name);
                setCreatedToken(created.rawToken);
                message.success('SCIM 令牌已创建');
                reload();
                return true;
              } catch (e) {
                message.error(errorText(e, '创建失败'));
                return false;
              }
            }}
          >
            <ProFormText name="name" label="用途名称" rules={[{ required: true, message: '请输入名称' }]} />
          </ModalForm>
        }
      >
        <Table<ScimTokenView>
          rowKey="id"
          dataSource={tokens}
          pagination={false}
          columns={[
            { title: '名称', dataIndex: 'name', width: 180, ellipsis: true },
            {
              title: '令牌前缀',
              dataIndex: 'tokenPrefix',
              width: 180,
              render: (_, r) => <Typography.Text code>{r.tokenPrefix}…</Typography.Text>,
            },
            {
              title: '状态',
              dataIndex: 'enabled',
              width: 90,
              render: (_, r) => <Tag color={r.enabled ? 'green' : 'default'}>{r.enabled ? '启用' : '停用'}</Tag>,
            },
            { title: '最近使用', width: 170, render: (_, r) => (r.lastUsedAt ? formatTime(r.lastUsedAt) : '—') },
            { title: '创建时间', width: 170, render: (_, r) => formatTime(r.createdAt) },
            {
              title: '操作',
              width: 90,
              render: (_, record) => (
                <Popconfirm title="确认删除这个 SCIM 令牌？" onConfirm={() => void removeToken(record.id)}>
                  <Button size="small" danger type="link">
                    删除
                  </Button>
                </Popconfirm>
              ),
            },
          ]}
        />
      </ListPanel>

      <ListPanel
        title="组织级策略模板"
        hint="保存一组平台设置项（键值与「系统设置」一致），按需应用到当前工作区"
        extra={
          <ModalForm<PolicyTemplateForm>
            title="新建策略模板"
            width={560}
            initialValues={{ settingsJson: '{\n  "tools.progressive": true\n}' }}
            trigger={
              <Button type="primary" icon={<PlusOutlined />}>
                新建策略模板
              </Button>
            }
            onFinish={async (values) => {
              try {
                await orgApi.createPolicyTemplate(values);
                message.success('策略模板已创建');
                reload();
                return true;
              } catch (e) {
                message.error(errorText(e, '创建失败'));
                return false;
              }
            }}
          >
            <ProFormText name="name" label="模板名称" rules={[{ required: true, message: '请输入名称' }]} />
            <ProFormText name="description" label="说明（可选）" />
            <ProFormTextArea
              name="settingsJson"
              label="设置项 JSON"
              fieldProps={{ rows: 6 }}
              rules={[{ required: true, message: '请输入设置项 JSON' }]}
            />
          </ModalForm>
        }
      >
        <Table<PolicyTemplateView>
          rowKey="id"
          dataSource={templates}
          pagination={false}
          columns={[
            { title: '名称', dataIndex: 'name', width: 180, ellipsis: true },
            { title: '说明', dataIndex: 'description', ellipsis: true, render: (_, r) => r.description || '—' },
            {
              title: '设置项',
              ellipsis: true,
              render: (_, r) => (
                <Typography.Text code style={{ fontSize: 'var(--pl-font-sm)' }}>
                  {r.settingsJson.replace(/\s+/g, ' ').slice(0, 140)}
                </Typography.Text>
              ),
            },
            {
              title: '操作',
              width: 190,
              render: (_, record) => (
                <Space size={4}>
                  <Popconfirm title="将模板设置项应用到当前工作区？" onConfirm={() => void applyTemplate(record)}>
                    <Button size="small" type="link">
                      应用到工作区
                    </Button>
                  </Popconfirm>
                  <Popconfirm title="确认删除这个策略模板？" onConfirm={() => void removeTemplate(record.id)}>
                    <Button size="small" danger type="link">
                      删除
                    </Button>
                  </Popconfirm>
                </Space>
              ),
            },
          ]}
        />
      </ListPanel>

      <Modal
        open={!!createdToken}
        title="SCIM 令牌已创建（仅展示一次）"
        footer={null}
        onCancel={() => setCreatedToken(null)}
      >
        <Alert
          type="warning"
          showIcon
          message="请立即复制保存，此令牌不会再次显示"
          description={
            <Typography.Paragraph copyable code style={{ marginTop: 'var(--pl-space-8)', wordBreak: 'break-all' }}>
              {createdToken ?? ''}
            </Typography.Paragraph>
          }
        />
      </Modal>

      {memberUnit && (
        <ModalForm<{ userId: number }>
          open={!!memberUnit}
          title={`添加成员到「${memberUnit.name}」`}
          width={400}
          onOpenChange={(open) => {
            if (!open) setMemberUnit(null);
          }}
          onFinish={async (values) => {
            try {
              await orgApi.addUnitMember(memberUnit.id, Number(values.userId));
              message.success('成员已添加');
              setMemberUnit(null);
              reload();
              return true;
            } catch (e) {
              message.error(errorText(e, '添加失败'));
              return false;
            }
          }}
        >
          <ProFormDigit name="userId" label="用户 ID" min={1} rules={[{ required: true, message: '请输入用户 ID' }]} />
        </ModalForm>
      )}
    </Flex>
  );
}
