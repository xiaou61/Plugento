import { useEffect, useState } from 'react';
import {
  App as AntApp,
  Badge,
  Button,
  ModalForm,
  PagedTable,
  PlusOutlined,
  Popconfirm,
  ProFormSelect,
  ProFormSwitch,
  ProFormText,
  ProFormTextArea,
  Space,
  Tag,
  Typography,
  type ProColumns,
} from '@plugento/ui';
import { AnimatedAgentAvatar } from '@plugento/ui/avatar';
import { fetchPaged } from '../../shared/api';
import { errorText } from '../../shared/format';
import { useAdminRefreshToken } from '../../shared/hooks';
import { ListPanel } from '../../shared/ui';
import { externalApi } from './api';
import { EXTERNAL_PERMISSION_OPTIONS, formatEnvLines, permissionLabel, sandboxModeOptions } from './constants';
import type { ExternalAgentForm, ExternalAgentStatus, ExternalAgentView } from './types';

export default function ExternalPage() {
  const { message } = AntApp.useApp();
  const refreshToken = useAdminRefreshToken();
  const [externalStatus, setExternalStatus] = useState<ExternalAgentStatus | null>(null);
  const [externalModalOpen, setExternalModalOpen] = useState(false);
  const [editingRuntime, setEditingRuntime] = useState<ExternalAgentView | null>(null);
  const [reloadKey, setReloadKey] = useState(0);
  const reload = () => setReloadKey((key) => key + 1);

  useEffect(() => {
    let active = true;
    externalApi
      .status()
      .then((status) => {
        if (active) setExternalStatus(status);
      })
      .catch(() => {
        if (active) setExternalStatus(null);
      });
    return () => {
      active = false;
    };
  }, [refreshToken]);

  async function saveExternalRuntime(values: ExternalAgentForm) {
    if (editingRuntime) {
      await externalApi.update(editingRuntime.id, values);
    } else {
      await externalApi.create(values);
    }
    reload();
  }

  async function deleteExternalRuntime(item: ExternalAgentView) {
    try {
      await externalApi.remove(item.id);
      message.success('运行底座已删除');
      reload();
    } catch (e) {
      message.error(errorText(e, '删除失败'));
    }
  }

  const externalColumns: ProColumns<ExternalAgentView>[] = [
    {
      title: '运行底座',
      dataIndex: 'name',
      width: 230,
      render: (_, record) => (
        <Space size={8}>
          <AnimatedAgentAvatar icon={record.icon} size={30} />
          <div style={{ minWidth: 0 }}>
            <Typography.Text strong>{record.name}</Typography.Text>
            <div>
              <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
                {record.runtimeKey}
              </Typography.Text>
            </div>
          </div>
        </Space>
      ),
    },
    {
      title: '运行方式',
      dataIndex: 'protocol',
      width: 170,
      render: (_, record) => (
        <Space size={4} wrap>
          <Tag color="blue">{record.protocol}</Tag>
          <Tag
            color={
              record.sandboxMode === 'DOCKER' ? 'purple' : record.sandboxMode === 'OPENSANDBOX' ? 'geekblue' : 'default'
            }
          >
            {record.sandboxMode}
          </Tag>
        </Space>
      ),
    },
    {
      title: '权限档',
      dataIndex: 'permissionMode',
      width: 150,
      render: (_, record) => <Tag>{permissionLabel(record.permissionMode)}</Tag>,
    },
    {
      title: '命令 / 镜像',
      dataIndex: 'command',
      ellipsis: true,
      render: (_, record) => {
        const text = `${record.command.join(' ')}${record.sandboxMode !== 'LOCAL' && record.sandboxImage ? ` · ${record.sandboxImage}` : ''}`;
        return (
          <Typography.Text
            code
            ellipsis={{ tooltip: text }}
            style={{ display: 'inline-block', verticalAlign: 'bottom', maxWidth: 300, fontSize: 'var(--pl-font-sm)' }}
          >
            {text}
          </Typography.Text>
        );
      },
    },
    {
      title: '状态',
      dataIndex: 'enabled',
      width: 100,
      render: (_, record) => (
        <Badge status={record.enabled ? 'success' : 'default'} text={record.enabled ? '已启用' : '未启用'} />
      ),
    },
    {
      title: '操作',
      valueType: 'option',
      width: 130,
      render: (_, record) => (
        <Space size={4}>
          <Button
            size="small"
            type="link"
            onClick={() => {
              setEditingRuntime(record);
              setExternalModalOpen(true);
            }}
          >
            编辑
          </Button>
          <Popconfirm title="确认删除这个外部 Agent 连接器？" onConfirm={() => void deleteExternalRuntime(record)}>
            <Button size="small" danger type="link">
              删除
            </Button>
          </Popconfirm>
        </Space>
      ),
    },
  ];

  return (
    <>
      <ListPanel
        title="运行底座"
        hint={`新建 Agent 时可选的运行底座（Docker 云端沙箱；配置 OpenSandbox 地址后可选 OPENSANDBOX 远程沙箱）；默认沙箱 ${externalStatus?.defaultSandboxMode ?? 'DOCKER'}，Docker 网络 ${externalStatus?.dockerNetwork ?? 'bridge'}`}
        extra={
          <Button
            type="primary"
            icon={<PlusOutlined />}
            onClick={() => {
              setEditingRuntime(null);
              setExternalModalOpen(true);
            }}
          >
            新增底座
          </Button>
        }
      >
        <PagedTable<ExternalAgentView>
          rowKey="id"
          columns={externalColumns}
          search={false}
          options={false}
          params={{ refreshToken, reload: reloadKey }}
          request={(params) =>
            fetchPaged<ExternalAgentView>('/api/v1/admin/external-agents', params, [], (msg) => message.error(msg))
          }
          scroll={{ x: 980 }}
        />
      </ListPanel>

      <ModalForm<ExternalAgentForm>
        key={editingRuntime?.id ?? 'new-external-runtime'}
        title={editingRuntime ? '编辑运行底座' : '新增运行底座'}
        width={640}
        open={externalModalOpen}
        onOpenChange={(open) => {
          setExternalModalOpen(open);
          if (!open) setEditingRuntime(null);
        }}
        initialValues={
          editingRuntime
            ? {
                runtimeKey: editingRuntime.runtimeKey,
                name: editingRuntime.name,
                icon: editingRuntime.icon,
                category: editingRuntime.category,
                description: editingRuntime.description,
                command: editingRuntime.command.join(' '),
                sandboxMode: editingRuntime.sandboxMode,
                sandboxImage: editingRuntime.sandboxImage ?? '',
                permissionMode: editingRuntime.permissionMode,
                env: formatEnvLines(editingRuntime.env),
                secretEnv: '',
                enabled: editingRuntime.enabled,
              }
            : {
                icon: '🤖',
                category: '编程',
                sandboxMode: externalStatus?.defaultSandboxMode ?? 'DOCKER',
                permissionMode: 'WORKSPACE_WRITE',
                enabled: false,
              }
        }
        onFinish={async (values) => {
          try {
            await saveExternalRuntime(values);
            message.success(editingRuntime ? '运行底座已更新' : '运行底座已创建');
            setExternalModalOpen(false);
            setEditingRuntime(null);
            return true;
          } catch (e) {
            message.error(errorText(e, '保存失败'));
            return false;
          }
        }}
      >
        <ProFormText
          name="runtimeKey"
          label="底座 Key"
          disabled={Boolean(editingRuntime)}
          placeholder="例如 claude-code / codex / pi，小写字母、数字与连字符"
          rules={[{ required: true, message: '请输入连接器 Key' }]}
        />
        <ProFormText name="name" label="名称" rules={[{ required: true, message: '请输入名称' }]} />
        <ProFormText name="icon" label="图标（emoji 或图片 URL）" />
        <ProFormText name="category" label="分类" />
        <ProFormText name="description" label="简介" />
        <ProFormTextArea
          name="command"
          label="Docker 容器内启动命令（ACP stdio，空格分隔）"
          fieldProps={{ rows: 2 }}
          placeholder="npx -y @zed-industries/claude-code-acp"
          rules={[{ required: true, message: '请输入启动命令' }]}
        />
        <ProFormSelect
          name="sandboxMode"
          label="沙箱模式"
          options={sandboxModeOptions(externalStatus?.sandboxModes)}
          rules={[{ required: true, message: '请选择沙箱模式' }]}
        />
        <ProFormText
          name="sandboxImage"
          label="沙箱镜像"
          placeholder="包含对应 Agent CLI（及 OpenSandbox 桥脚本）的镜像，例如 plugento-agent-runtime:latest"
        />
        <ProFormSelect
          name="permissionMode"
          label="权限档（自动答复 ACP 权限请求，沙箱兜底）"
          options={EXTERNAL_PERMISSION_OPTIONS}
          rules={[{ required: true, message: '请选择权限档' }]}
        />
        <ProFormTextArea
          name="env"
          label="环境变量（每行 KEY=VALUE，非密钥）"
          fieldProps={{ rows: 2 }}
          placeholder="例如 LANG=C.UTF-8"
        />
        <ProFormTextArea
          name="secretEnv"
          label="密钥环境变量（每行 KEY=VALUE，只写不回显；留空保持已配置密钥）"
          fieldProps={{ rows: 2 }}
          placeholder={
            editingRuntime && editingRuntime.secretKeys.length > 0
              ? `已配置：${editingRuntime.secretKeys.join('、')}`
              : '例如 ANTHROPIC_API_KEY=...'
          }
        />
        <ProFormSwitch name="enabled" label="启用（启用后可在新建 Agent 时选择该运行底座）" />
      </ModalForm>
    </>
  );
}
