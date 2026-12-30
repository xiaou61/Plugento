import { useState } from 'react';
import {
  Alert,
  App as AntApp,
  Button,
  Input,
  ModalForm,
  PagedTable,
  PlusOutlined,
  Popconfirm,
  ProFormDigit,
  ProFormSelect,
  ProFormText,
  Select,
  Space,
  Tag,
  Typography,
  type ProColumns,
} from '@plugento/ui';
import { fetchPaged } from '../../shared/api';
import { errorText, formatTime } from '../../shared/format';
import { useAdminRefreshToken } from '../../shared/hooks';
import { ListPanel } from '../../shared/ui';
import { ACL_RESOURCE_TYPE_OPTIONS, ACL_SUBJECT_TYPE_OPTIONS, aclApi } from './api';
import type { AclCheckForm, AclCheckView, AclEntryForm, AclEntryView, AclFilters } from './types';

export default function AclPage() {
  const { message } = AntApp.useApp();
  const refreshToken = useAdminRefreshToken();
  const [filters, setFilters] = useState<AclFilters>({});
  const [reloadKey, setReloadKey] = useState(0);
  const [checkResult, setCheckResult] = useState<AclCheckView | null>(null);
  const hasFilters = Boolean(filters.resourceType || filters.resourceId || filters.subjectType || filters.subjectId);
  const reload = () => setReloadKey((key) => key + 1);

  async function revoke(entry: AclEntryView) {
    try {
      await aclApi.revoke(entry);
      message.success('ACL 条目已撤销');
      reload();
    } catch (e) {
      message.error(errorText(e, '撤销失败'));
    }
  }

  const aclColumns: ProColumns<AclEntryView>[] = [
    { title: 'ID', dataIndex: 'id', width: 70 },
    {
      title: '资源',
      dataIndex: 'resourceType',
      width: 220,
      render: (_, record) => (
        <Typography.Text code>
          {record.resourceType} #{record.resourceId}
        </Typography.Text>
      ),
    },
    {
      title: '主体',
      dataIndex: 'subjectType',
      width: 170,
      render: (_, record) => (
        <Space size={4}>
          <Tag>{record.subjectType}</Tag>
          <Typography.Text>{record.subjectId}</Typography.Text>
        </Space>
      ),
    },
    { title: '权限', dataIndex: 'permission', width: 100 },
    {
      title: '效果',
      dataIndex: 'effect',
      width: 90,
      render: (_, record) => <Tag color={record.effect === 'DENY' ? 'error' : 'success'}>{record.effect}</Tag>,
    },
    {
      title: '创建时间',
      dataIndex: 'createdAt',
      width: 170,
      render: (_, record) => formatTime(record.createdAt),
    },
    {
      title: '操作',
      valueType: 'option',
      width: 90,
      render: (_, record) => (
        <Popconfirm
          title={`确认撤销 ${record.subjectType} ${record.subjectId} 的 ${record.permission} 权限？`}
          onConfirm={() => void revoke(record)}
        >
          <Button size="small" danger type="link">
            撤销
          </Button>
        </Popconfirm>
      ),
    },
  ];

  return (
    <ListPanel
      title="权限治理"
      hint="通用 ACL：资源无条目默认允许；有条目时仅命中主体允许，DENY 优先，ADMIN 恒放行；ORG 主体覆盖组织单元成员及下级单元"
      extra={
        <>
          <Select
            style={{ width: 210 }}
            allowClear
            placeholder="资源类型"
            value={filters.resourceType}
            onChange={(value) => setFilters((f) => ({ ...f, resourceType: value }))}
            options={ACL_RESOURCE_TYPE_OPTIONS}
          />
          <Input
            style={{ width: 96 }}
            allowClear
            placeholder="资源 ID"
            value={filters.resourceId}
            onChange={(e) => setFilters((f) => ({ ...f, resourceId: e.target.value }))}
          />
          <Select
            style={{ width: 140 }}
            allowClear
            placeholder="主体类型"
            value={filters.subjectType}
            onChange={(value) => setFilters((f) => ({ ...f, subjectType: value }))}
            options={ACL_SUBJECT_TYPE_OPTIONS}
          />
          <Input
            style={{ width: 110 }}
            allowClear
            placeholder="主体 ID"
            value={filters.subjectId}
            onChange={(e) => setFilters((f) => ({ ...f, subjectId: e.target.value }))}
          />
          {hasFilters && <Button onClick={() => setFilters({})}>重置筛选</Button>}
          <ModalForm<AclCheckForm>
            title="权限判定"
            width={480}
            trigger={<Button>权限判定</Button>}
            initialValues={{ resourceType: 'agent', permission: 'USE' }}
            modalProps={{ destroyOnClose: true }}
            onOpenChange={(open) => {
              if (open) setCheckResult(null);
            }}
            submitter={{ searchConfig: { submitText: '判定' } }}
            onFinish={async (values) => {
              try {
                setCheckResult(await aclApi.check(values));
              } catch (e) {
                setCheckResult(null);
                message.error(errorText(e, '判定失败'));
              }
              return false;
            }}
          >
            <ProFormSelect
              name="resourceType"
              label="资源类型"
              options={ACL_RESOURCE_TYPE_OPTIONS}
              rules={[{ required: true, message: '请选择资源类型' }]}
            />
            <ProFormDigit
              name="resourceId"
              label="资源 ID"
              min={1}
              rules={[{ required: true, message: '请输入资源 ID' }]}
              fieldProps={{ precision: 0 }}
            />
            <ProFormDigit
              name="userId"
              label="用户 ID"
              min={1}
              rules={[{ required: true, message: '请输入用户 ID' }]}
              fieldProps={{ precision: 0 }}
            />
            <ProFormText name="permission" label="权限" placeholder="默认 USE" />
            {checkResult && (
              <Alert
                showIcon
                type={checkResult.allowed ? 'success' : 'warning'}
                message={`${checkResult.allowed ? '允许' : '拒绝'}：用户 ${checkResult.userId} 对 ${checkResult.resourceType}#${checkResult.resourceId} 的 ${checkResult.permission} 权限`}
              />
            )}
          </ModalForm>
          <ModalForm<AclEntryForm>
            title="授予 ACL 权限"
            width={520}
            trigger={
              <Button type="primary" icon={<PlusOutlined />}>
                授予权限
              </Button>
            }
            initialValues={{ resourceType: 'agent', subjectType: 'USER', permission: 'USE', effect: 'ALLOW' }}
            modalProps={{ destroyOnClose: true }}
            onFinish={async (values) => {
              try {
                await aclApi.grant(values);
                message.success('ACL 权限已授予');
                reload();
                return true;
              } catch (e) {
                message.error(errorText(e, '授予失败'));
                return false;
              }
            }}
          >
            <ProFormSelect
              name="resourceType"
              label="资源类型"
              options={ACL_RESOURCE_TYPE_OPTIONS}
              rules={[{ required: true, message: '请选择资源类型' }]}
            />
            <ProFormDigit
              name="resourceId"
              label="资源 ID"
              min={1}
              rules={[{ required: true, message: '请输入资源 ID' }]}
              fieldProps={{ precision: 0 }}
            />
            <ProFormSelect
              name="subjectType"
              label="主体类型"
              options={ACL_SUBJECT_TYPE_OPTIONS}
              rules={[{ required: true, message: '请选择主体类型' }]}
            />
            <ProFormText
              name="subjectId"
              label="主体 ID"
              placeholder="USER：成员 ID；ROLE：ADMIN / MEMBER；ORG：组织单元 ID"
              rules={[{ required: true, message: '请输入主体 ID' }]}
              fieldProps={{ maxLength: 64 }}
            />
            <ProFormText name="permission" label="权限" placeholder="默认 USE（留空即 USE）" />
            <ProFormSelect
              name="effect"
              label="效果"
              options={[
                { value: 'ALLOW', label: 'ALLOW（允许）' },
                { value: 'DENY', label: 'DENY（拒绝，优先于 ALLOW）' },
              ]}
              rules={[{ required: true, message: '请选择效果' }]}
            />
          </ModalForm>
        </>
      }
    >
      <PagedTable<AclEntryView>
        rowKey="id"
        columns={aclColumns}
        search={false}
        options={false}
        params={{ ...filters, refreshToken, reload: reloadKey }}
        request={(params) =>
          fetchPaged<AclEntryView>(
            '/api/v1/acl/entries',
            params,
            ['resourceType', 'resourceId', 'subjectType', 'subjectId'],
            (msg) => message.error(msg),
          )
        }
        scroll={{ x: 1000 }}
      />
    </ListPanel>
  );
}
